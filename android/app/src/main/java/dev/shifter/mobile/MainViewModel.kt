package dev.shifter.mobile

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.UUID
import java.time.LocalDate
import java.time.YearMonth

enum class Conn { Syncing, Online, Offline }

/** Un cambio de la cola tal y como se lee en «Cambios por enviar». */
data class PendingOp(val id: String, val ts: Long, val what: String, val detail: String)

/** Tres días sin PC y el móvil se declara el original (lo eligió el usuario, 1.50). */
private const val MASTER_AFTER_MS = 3L * 24 * 60 * 60 * 1000

private val DIA_CORTO = listOf("lun", "mar", "mié", "jue", "vie", "sáb", "dom")

internal fun diaCorto(iso: String): String = runCatching {
    val d = LocalDate.parse(iso)
    "%s %d/%d".format(DIA_CORTO[d.dayOfWeek.value - 1], d.dayOfMonth, d.monthValue)
}.getOrDefault(iso)

internal fun opVerb(op: Op, st: ShifterState?): String {
    val b = op.body
    fun turno(id: Int?) = id?.let { st?.shift(it)?.name } ?: "turno"
    return when {
        op.path == "/api/assignments/set" ->
            if (b == null || b.isNull("shift_id")) "Deja el día vacío" else "Pone ${turno(b.optInt("shift_id"))}"
        op.path == "/api/assignments/set_many" -> "Pone ${turno(b?.optInt("shift_id"))} en varios días"
        op.path == "/api/assignments/settask" ->
            b?.optString("task").orEmpty().ifEmpty { null }?.let { "Pone la asignación $it" } ?: "Quita la asignación"
        op.path == "/api/assignments/togglelead" -> "Jefe de turno"
        op.path == "/api/assignments/fill" -> "Rellena el mes"
        op.path == "/api/assignments/clear" -> "Borra el mes"
        op.path == "/api/assignments/sequence" || op.path == "/api/assignments/task_sequence" -> "Secuencia de días"
        op.path == "/api/assignments" && op.method == "POST" -> "Pone ${turno(b?.optInt("shift_id"))}"
        op.path.startsWith("/api/assignments/") && op.method == "DELETE" -> "Quita el turno"
        op.path.startsWith("/api/assignments/") && op.method == "PUT" -> "Cambia el horario"
        op.path.startsWith("/api/swaps") -> "Cambio de turno"
        op.path.startsWith("/api/balance") -> "Saldo de horas"
        op.path.startsWith("/api/people") -> "Personas"
        op.path.startsWith("/api/shifts") -> "Turnos"
        op.path == "/api/settings" -> "Ajustes"
        op.path == "/api/asuetos/ensure" -> "Asuetos del año"
        else -> "Cambio"
    }
}

/** Herramienta de la barra de edición rápida: al tocar un día se aplica a la persona activa. */
sealed interface Tool {
    data object Clear : Tool
    data class ShiftTool(val shiftId: Int) : Tool
    data class TaskTool(val code: String) : Tool
    /** Beta: un bloque de turnos (N·D·L…) que se pinta desde el día que se toque. */
    data class PatternTool(val codes: List<String>) : Tool
    data object Lead : Tool
    /** Crear cambio: los toques eligen tus turnos (o los días, si es sin receptor). */
    data object Swap : Tool
}

data class SwapCombo(val ids: List<Int>, val items: List<SwapItem>, val hours: Double, val note: String, val option: String, val warn24: Boolean)
data class SwapSuggestion(val personId: Int, val combos: List<SwapCombo>)

/** Borrador de "Crear cambio" (panel de cambio de la web). */
data class SwapDraft(
    val mine: List<Assignment> = emptyList(),
    /** "Solo yo": día → turno que queda (p. ej. 2 → M y 3 → L para mover una Mañana). */
    val dayShifts: Map<String, Int> = emptyMap(),
    val noReceiver: Boolean = false,
    val past: Boolean = false,
    val personB: Int? = null,
    val theirs: List<Int> = emptyList(),
    val newShiftId: Int? = null, // "Solo yo": turno que se pone al tocar un día
    val reason: String = "", // justificación (sale en Cambios)
    val suggestions: List<SwapSuggestion>? = null,
    val searching: Boolean = false,
) {
    val days: List<String> get() = dayShifts.keys.toList()
}

data class UiState(
    val serverUrl: String = "",
    val month: YearMonth = YearMonth.now(),
    val data: ShifterState? = null,
    val conn: Conn = Conn.Syncing,
    val syncedAt: Long? = null,
    val personId: Int = -1,
    val pending: Int = 0,
    val message: String? = null,
    /** El aviso de arriba es un fallo: se enseña en rojo y el doble de tiempo. */
    val messageError: Boolean = false,
    /** Informe del último cierre inesperado (Más → «La app se cerró sola»), si hubo. */
    val crashReport: String? = null,
    val theme: String = "system",
    val statsV2: Boolean = false,
    val patternsBeta: Boolean = false,
    /** Un plan «solo lectura» dejó este móvil en modo receptor: se ve, no se edita. */
    val locked: Boolean = false,
    /** Ha sido receptor: sin pestaña de cambios, sin contratos y sin exportar, aunque vuelva a editar. */
    val receptor: Boolean = SOLO_RECEPTOR,
    /** Versión más nueva publicada en GitHub, si la hay. */
    val update: String? = null,
    /** % de la actualización que se está bajando, null si no hay ninguna en marcha. */
    val descarga: Int? = null,
    /** Compartir el calendario como se ve en la app (si no, con el diseño de la web). */
    val shareAppLook: Boolean = false,
    /** Equipo → Día: no enseñar la asignación que tiene cada persona ese día. */
    val hideDayTasks: Boolean = false,
    /** Cambiar de persona: no enseñar el turno que tiene hoy cada una. */
    val hideTodayShift: Boolean = false,
    /** Lista de planes entregados encendida (se enciende pulsando largo en la versión). */
    val entregasOn: Boolean = false,
    val entregas: List<Entrega> = emptyList(),
    /** Ajustes ocultos: este móvil comparte y exporta. Apagado de serie, también en la completa. */
    val shareUnlocked: Boolean = false,
    val widgetFromToday: Boolean = true,
    /** Día esperando a que se elija si el asueto es nacional o institucional. */
    val askAsueto: LocalDate? = null,
    val editing: Boolean = false,
    val tool: Tool? = null,
    val compareIds: Set<Int> = emptySet(),
    val compareMode: CompareMode = CompareMode.Shifts,
    val recents: List<Int> = emptyList(),
    val stats: ShifterState? = null,
    val swap: SwapDraft? = null,
    val interval: Pair<LocalDate, LocalDate>? = null,
    /** "Resaltar en calendario" del pago y la reunión ("pay", "meet"). */
    val highlight: Set<String> = emptySet(),
    val syncSeconds: Int = 60,
    val syncing: Boolean = false,
    /** Ya se leyó la base guardada en el móvil (evita enseñar la bienvenida un instante al abrir). */
    val ready: Boolean = false,
    /** Plan .shifter recibido, esperando que se confirme abrirlo. */
    val planOffer: PlanOffer? = null,
    /** Código de un mes leído de un QR, a la espera de confirmarse. */
    val monthOffer: MonthCode.Plan? = null,
    /** Código compacto (un año, el equipo) leído de un QR o de un archivo, a la espera de confirmarse. */
    val planCodeOffer: PlanCode.Plan? = null,
    val applying: Boolean = false,
) {
    /** Sin PC: los datos vienen de un plan compartido o se editan solo en este móvil. */
    val standalone: Boolean get() = serverUrl.isEmpty()
    val person: Person? get() = data?.person(personId) ?: data?.primary
    /** Se edita siempre sobre la base del móvil; solo los cambios de turno con otra persona e importar necesitan la PC. */
    val canEdit: Boolean get() = data != null && !SOLO_RECEPTOR && !locked
    val online: Boolean get() = conn == Conn.Online
    /** Cambios hechos en el móvil que aún no llegaron a la PC. */
    val busy: Boolean get() = pending > 0

    /**
     * La PC lleva tres días sin aparecer: este móvil pasa a ser el original. Lo único que cambia es
     * lo que se dice y de qué color; los cambios siguen en la cola y se envían cuando vuelva.
     */
    val phoneIsMaster: Boolean get() = !standalone && conn == Conn.Offline &&
        (syncedAt?.let { System.currentTimeMillis() - it > MASTER_AFTER_MS } ?: false)

    /** Días que lleva apagada la PC (para decirlo en el aviso). */
    val daysOffline: Int get() = syncedAt?.let { ((System.currentTimeMillis() - it) / 86_400_000L).toInt() } ?: 0
    val syncEvery: Int get() = syncSeconds
}

class MainViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val store = Store(app)
    private val _ui = MutableStateFlow(
        UiState(
            // el mes que se estaba viendo: si el sistema mata la app al pasar a otra (HyperOS lo hace
            // en cuanto se va al fondo), al volver se sigue en el mismo mes y no salta al de hoy
            month = saved.get<String>("month")?.let { runCatching { YearMonth.parse(it) }.getOrNull() } ?: YearMonth.now(),
            serverUrl = store.serverUrl,
            personId = store.personId,
            theme = store.theme,
            // en la receptora el Resumen nuevo es el de serie: allí no hay interruptor que tocar
            statsV2 = SOLO_RECEPTOR || store.statsV2,
            patternsBeta = store.patternsBeta && !SOLO_RECEPTOR,
            locked = store.lockedByPlan,
            receptor = SOLO_RECEPTOR || store.wasReceptor,
            update = store.updateLatest.takeIf { it.isNotEmpty() && Updates.isNewer(it, BuildConfig.VERSION_NAME) },
            shareAppLook = store.shareAppLook,
            hideDayTasks = store.hideDayTasks,
            hideTodayShift = store.hideTodayShift,
            entregasOn = store.entregasOn,
            // la APK de solo mirar no comparte nunca, pase lo que pase en los ajustes ocultos
            shareUnlocked = store.shareUnlocked && !SOLO_RECEPTOR,
            entregas = Entregas.alDia(Entregas.decode(store.entregas), java.time.LocalDate.now()),
            widgetFromToday = store.widgetFromToday,
            compareIds = store.compareIds,
            compareMode = if (store.compareFree) CompareMode.Free else CompareMode.Shifts,
            recents = store.recents,
            syncSeconds = store.syncEvery,
            interval = store.statsInterval?.let { (a, b) -> runCatching { LocalDate.parse(a) to LocalDate.parse(b) }.getOrNull() },
        ),
    )
    val ui: StateFlow<UiState> = _ui

    private val syncLock = Mutex()
    private val actLock = Mutex()

    // Base propia: la última copia de la PC + la cola de cambios hechos aquí y aún no enviados.
    private var base: ShifterState? = null
    /** JSON de la base tal como está guardado (cambios de turno y saldo se conservan de aquí). */
    private var baseText: String? = null
    private val outbox = mutableListOf<Op>()
    private var pushSoon: Job? = null
    private val saveLock = Mutex()

    init {
        viewModelScope.launch {
            val (b, ops) = withContext(Dispatchers.IO) {
                // sin PC y sin nada guardado: la app arranca con su propia base (como una web nueva), no hace falta archivo
                val text = store.loadBase() ?: if (store.serverUrl.isEmpty()) PlanFile.emptyBase().also { store.saveBase(it) } else null
                baseText = text
                val parsed = text?.let { runCatching { ShifterState.parse(it) }.getOrNull() }
                val q = store.loadOutbox()?.let { t -> runCatching { JSONArray(t).let { a -> (0 until a.length()).map { Op.fromJson(a.getJSONObject(it)) } } }.getOrNull() }.orEmpty()
                parsed to q
            }
            base = b
            outbox.clear(); outbox += ops
            rebuild()
            val fallo = withContext(Dispatchers.IO) { Crash.read(getApplication()) }
            if (fallo != null) {
                _ui.update { it.copy(crashReport = fallo) }
                toast("La app se cerró sola la última vez. El informe está en Más → «La app se cerró sola»")
            }
            _ui.update { it.copy(syncedAt = store.lastSync.takeIf { t -> t > 0 }, conn = if (b == null) Conn.Syncing else Conn.Offline, ready = true) }
            dailySnapshot()
            checkUpdate()
            // solo cuando no hay nada que enseñar: abrir la app no es motivo para hablar con la PC
            if (base == null) sync()
        }
    }

    // --- plan compartido (.shifter) y modo sin PC ---

    /** Llega un archivo (abrir con / compartir / elegir archivo): se valida y se pide confirmación. */
    fun offerPlan(text: String?) {
        // un archivo puede traer el plan cifrado de siempre o un código compacto (año, equipo)
        if (text != null && PlanCode.looksLike(text)) { offerPlanCode(text); return }
        if (text == null) return toast("No se pudo leer el archivo", error = true)
        try {
            val offer = PlanFile.read(text)
            val st = _ui.value.data
            _ui.update {
                it.copy(planOffer = offer.copy(
                    updates = st != null && PlanFile.sameName(st, offer.name) != null,
                    pristine = st == null || PlanFile.isPristine(st),
                ))
            }
        } catch (e: IllegalArgumentException) {
            toast(e.message ?: "No es un plan de Shifter", error = true)
        }
    }

    fun dismissPlan() = _ui.update { it.copy(planOffer = null) }

    // --- mes por QR ---

    /** Ofrece el mes de un código leído (QR o pegado). Devuelve false si el texto no es un código. */
    fun offerMonthCode(text: String?): Boolean {
        val plan = text?.let(MonthCode::decode) ?: run { toast("Ese código no es de un mes de Shifter", error = true); return false }
        _ui.update { it.copy(monthOffer = plan) }
        return true
    }

    fun dismissMonthCode() = _ui.update { it.copy(monthOffer = null) }

    // --- código compacto: un año, varios meses, el equipo entero ---

    /** Lee un código compacto (QR, archivo o pegado). Devuelve false si el texto no lo es. */
    fun offerPlanCode(text: String?): Boolean {
        val plan = text?.let(PlanCode::decode) ?: run { toast("Ese código no se pudo leer", error = true); return false }
        _ui.update { it.copy(planCodeOffer = plan) }
        return true
    }

    fun dismissPlanCode() = _ui.update { it.copy(planCodeOffer = null) }

    /** Lo que haría aplicar el código: a quién, cuántos días cambian y qué no se puede poner. */
    data class PlanCodePlanned(val byPerson: List<Pair<String, Int>>, val missing: List<String>, val unknownShifts: List<String>, val total: Int)

    fun planCodePreview(plan: PlanCode.Plan): PlanCodePlanned {
        val st = _ui.value.data ?: return PlanCodePlanned(emptyList(), plan.people.map { it.name }, emptyList(), 0)
        val missing = mutableListOf<String>()
        val unknown = sortedSetOf<String>()
        val rows = mutableListOf<Pair<String, Int>>()
        for (p in plan.people) {
            val person = st.people.firstOrNull { it.name.equals(p.name, ignoreCase = true) }
            if (person == null) { missing += p.name; continue }
            var n = 0
            p.days.forEachIndexed { i, abbrs ->
                val date = plan.from.plusDays(i.toLong()).toString()
                val want = abbrs.mapNotNull { a -> st.shifts.firstOrNull { it.abbr.equals(a, true) }?.id }
                if (want.size != abbrs.size) { unknown += abbrs.filter { a -> st.shifts.none { it.abbr.equals(a, true) } }; return@forEachIndexed }
                if (st.of(person.id, date).map { it.shiftId }.toSet() != want.toSet()) n++
            }
            rows += person.display to n
        }
        return PlanCodePlanned(rows, missing, unknown.toList(), rows.sumOf { it.second })
    }

    /**
     * Escribe el tramo del código. Calcula todos los cambios fuera del hilo de la pantalla y los
     * guarda de una vez: un año del equipo son miles de días y uno a uno colgaría la app.
     */
    fun applyPlanCode() {
        val plan = _ui.value.planCodeOffer ?: return
        val st0 = _ui.value.data ?: return toast("Primero sincroniza o abre un plan", error = true)
        _ui.update { it.copy(planCodeOffer = null, applying = true) }
        viewModelScope.launch {
            val ts = System.currentTimeMillis() + store.clockOffset
            val result = withContext(Dispatchers.Default) { buildPlanOps(st0, plan, ts) }
            val (after, ops, failed) = result
            if (ops.isEmpty()) {
                _ui.update { it.copy(applying = false) }
                return@launch toast(if (failed > 0) "No se pudo poner nada ($failed días)" else "Ya estaba todo igual")
            }
            if (_ui.value.standalone) {
                base = after
                saveLock.withLock {
                    withContext(Dispatchers.IO) {
                        val merged = PlanFile.merge(baseText, after)
                        baseText = merged
                        store.saveBase(merged)
                    }
                }
                _ui.update { it.copy(data = after, stats = after, applying = false) }
            } else {
                outbox += ops
                _ui.update { it.copy(data = after, stats = after, pending = outbox.size, applying = false) }
                saveOutbox()
                pushSoon?.cancel()
                pushSoon = viewModelScope.launch { delay(3_000); sync() }
            }
            showMonth(java.time.YearMonth.from(plan.from))
            WeekWidget.refreshAll(getApplication())
            toast(if (failed == 0) "${ops.size} días puestos" else "${ops.size} días puestos · $failed no se pudieron")
        }
    }

    /** Recorre el código día a día sobre una copia del plan y devuelve el resultado y sus operaciones. */
    private fun buildPlanOps(st0: ShifterState, plan: PlanCode.Plan, ts: Long): Triple<ShifterState, List<Op>, Int> {
        var st = st0
        val ops = mutableListOf<Op>()
        var failed = 0
        fun run(path: String, body: JSONObject): Boolean {
            val (after, keys) = try { Engine.run(st, "POST", path, body) } catch (e: Exception) { return false }
            st = after
            ops += Op(UUID.randomUUID().toString(), ts + ops.size, "POST", path, body, keys, null)
            return true
        }
        for (p in plan.people) {
            val person = st.people.firstOrNull { it.name.equals(p.name, ignoreCase = true) } ?: continue
            p.days.forEachIndexed { i, abbrs ->
                val date = plan.from.plusDays(i.toLong())
                val want = abbrs.mapNotNull { a -> st.shifts.firstOrNull { it.abbr.equals(a, true) }?.id }
                if (want.size != abbrs.size) { failed++; return@forEachIndexed }
                val have = st.of(person.id, date.toString()).map { it.shiftId }
                if (have.toSet() == want.toSet()) return@forEachIndexed
                var ok = true
                if (have.isNotEmpty()) ok = run("/api/assignments/set", dayBody(person.id, date).put("shift_id", JSONObject.NULL))
                for (id in want) ok = run("/api/assignments/set", dayBody(person.id, date).put("shift_id", id)) && ok
                if (!ok) failed++
            }
        }
        return Triple(st, ops, failed)
    }

    /**
     * Deja cada día con exactamente los turnos de sus letras (los que ya coincidan no se tocan).
     * Son cambios normales, así que con la PC puesta viajan a ella como cualquier otro.
     * Devuelve (días puestos, días que no se pudieron).
     */
    private fun applyDaysByAbbr(pid: Int, days: Map<LocalDate, List<String>>): Pair<Int, Int> {
        var changed = 0
        var failed = 0
        for ((date, abbrs) in days.entries.sortedBy { it.key }) {
            val st = _ui.value.data ?: break
            val want = abbrs.mapNotNull { a -> st.shifts.firstOrNull { it.abbr.equals(a, true) }?.id }
            if (want.size != abbrs.size) { failed++; continue } // un turno que este móvil no tiene
            val have = st.of(pid, date.toString()).map { it.shiftId }
            if (have.toSet() == want.toSet()) continue
            var ok = have.isEmpty() || local("/api/assignments/set", dayBody(pid, date).put("shift_id", JSONObject.NULL), quiet = true)
            for (id in want) ok = local("/api/assignments/set", dayBody(pid, date).put("shift_id", id), quiet = true) && ok
            if (ok) changed++ else failed++
        }
        return changed to failed
    }

    /** La persona de este móvil a la que se le aplicaría el código: la del mismo nombre o la elegida. */
    fun monthCodeTarget(plan: MonthCode.Plan): Person? {
        val data = _ui.value.data ?: return null
        return data.people.firstOrNull { it.name.equals(plan.name, ignoreCase = true) } ?: _ui.value.person
    }

    /** Escribe el mes del código tal cual: deja cada día con los turnos que trae y vacía el resto. */
    fun applyMonthCode() {
        val plan = _ui.value.monthOffer ?: return
        val pid = monthCodeTarget(plan)?.id ?: return toast("Elige primero a quién", error = true)
        _ui.update { it.copy(monthOffer = null) }
        val (changed, failed) = applyDaysByAbbr(pid, plan.days)
        showMonth(plan.month)
        toast(
            when {
                changed == 0 && failed == 0 -> "Ese mes ya estaba igual"
                failed == 0 -> "$changed días puestos en ${plan.name}"
                else -> "$changed días puestos · $failed no se pudieron"
            },
        )
    }

    /**
     * Añadir un plan con la PC puesta: sus días entran como cambios normales (los mismos que al
     * pintar a mano), así que llegan a la PC y ya no hace falta desconectarla para importar.
     * Solo toca los días que trae el plan; lo demás se queda como está.
     */
    private fun addPlanWithPc(offer: PlanOffer) {
        _ui.update { it.copy(planOffer = null) }
        applyLock(offer)
        viewModelScope.launch {
            val mine = _ui.value.data ?: return@launch toast("Primero sincroniza con la PC una vez", error = true)
            val target = mine.people.firstOrNull { it.name.trim().equals(offer.name.trim(), ignoreCase = true) }
                ?: return@launch toast(
                    "Aquí no hay nadie que se llame ${offer.name}: créala primero o desactiva la PC para abrir el plan entero",
                    error = true,
                )
            val st = withContext(Dispatchers.Default) {
                runCatching { ShifterState.parse(PlanFile.plain(offer.text)) }.getOrNull()
            } ?: return@launch toast("No se pudo abrir el plan", error = true)
            val days = st.assignments.filter { it.personId == offer.personId }
                .groupBy({ LocalDate.parse(it.date) }, { st.shift(it.shiftId)?.abbr.orEmpty() })
            // una cola de miles de cambios tardaría una eternidad en subir: para eso está «Sustituir»
            if (days.size > 400) return@launch toast(
                "El plan trae ${days.size} días: desactiva la PC (Ajustes avanzados) para abrirlo entero",
                error = true,
            )
            val (changed, failed) = applyDaysByAbbr(target.id, days)
            setPerson(target.id)
            st.assignments.firstOrNull { it.personId == offer.personId }?.let { showMonth(YearMonth.from(LocalDate.parse(it.date))) }
            toast(
                when {
                    changed == 0 && failed == 0 -> "Ese plan ya estaba igual"
                    failed == 0 -> "${offer.name}: $changed días puestos, camino de la PC"
                    else -> "${offer.name}: $changed días puestos · $failed con turnos que aquí no hay"
                },
                error = changed == 0 && failed > 0,
            )
        }
    }

    /**
     * Abre el plan. [replace] = false lo añade a lo que ya hay (o actualiza a la persona con ese nombre);
     * true sustituye todos los datos del móvil y deja la app sin PC.
     */
    /**
     * Un plan marcado «solo lectura» deja este móvil en modo receptor (sin lápiz); uno editable lo
     * suelta. Los planes de antes de la 1.50 no dicen nada y entonces no se toca el candado.
     */
    private fun applyLock(offer: PlanOffer) {
        val lock = offer.readOnly ?: return
        if (lock == store.lockedByPlan) return
        store.lockedByPlan = lock
        if (lock) store.wasReceptor = true // lo pidió así: aunque luego vuelva a editar, sigue sin cambios ni exportar
        _ui.update {
            it.copy(
                locked = lock, receptor = it.receptor || lock,
                editing = if (lock) false else it.editing, tool = if (lock) null else it.tool,
            )
        }
        toast(if (lock) "Este móvil pasa a solo recibir: se ve el plan, no se edita" else "Este móvil vuelve a poder editar")
    }

    fun acceptPlan(replace: Boolean) {
        val offer = _ui.value.planOffer ?: return
        if (!replace && !_ui.value.standalone) return addPlanWithPc(offer)
        applyLock(offer)
        viewModelScope.launch {
            val whole = replace || offer.pristine
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    if (whole) offer.text to offer.personId
                    else PlanFile.addPlan(baseText ?: PlanFile.emptyBase(), offer.text)
                }.getOrNull()
            } ?: return@launch toast("No se pudo abrir el plan", error = true)
            val (text, pid) = result
            val parsed = withContext(Dispatchers.Default) { ShifterState.parse(text) }
            saveLock.withLock {
                withContext(Dispatchers.IO) {
                    store.serverUrl = ""
                    store.baseEtag = null
                    store.saveBase(text)
                    store.saveOutbox("[]")
                }
            }
            pushSoon?.cancel()
            outbox.clear()
            base = parsed
            baseText = text
            _ui.update { it.copy(serverUrl = "", conn = Conn.Offline, planOffer = null, month = YearMonth.now()) }
            setPerson(pid)
            rebuild()
            toast(
                when {
                    whole -> "Plan de ${offer.name} abierto"
                    offer.updates -> "Plan de ${offer.name} actualizado"
                    else -> "${offer.name} añadido"
                },
            )
        }
    }

    /** Archivo .shifter con el plan de [personId], listo para compartir. Funciona sin PC. */
    suspend fun exportPlan(personId: Int, dir: java.io.File, readOnly: Boolean = false): java.io.File? {
        val st = _ui.value.data ?: return null
        val name = st.person(personId)?.name ?: return null
        return withContext(Dispatchers.IO) {
            val text = PlanFile.export(baseText, st, personId, readOnly)
            val safe = name.replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').ifEmpty { "plan" }
            java.io.File(dir.apply { mkdirs() }, "plan_${safe}_${LocalDate.now()}.shifter").apply { writeText(text) }
        }
    }

    // --- copias de seguridad sin PC (con PC las hace la web cada 24 h) ---

    /** Una vez al día pregunta a GitHub por la versión más nueva. Si falla la red, ni se nota. */
    private suspend fun checkUpdate() {
        if (System.currentTimeMillis() - store.updateChecked < Updates.EVERY_MS) return
        val nueva = Updates.newerThan(BuildConfig.VERSION_NAME)
        store.updateChecked = System.currentTimeMillis()
        store.updateLatest = nueva ?: ""
        _ui.update { it.copy(update = nueva) }
    }

    /**
     * Más → «Buscar versión nueva»: pregunta a GitHub en el momento, sin esperar a que pase el día.
     * Dice siempre cómo fue, que para eso lo toca uno.
     */
    fun buscarVersion() {
        viewModelScope.launch {
            val ultima = Updates.ultima()
            if (ultima == null) {
                toast("No se pudo preguntar a GitHub", error = true)
                return@launch
            }
            val nueva = ultima.takeIf { Updates.isNewer(it, BuildConfig.VERSION_NAME) }
            store.updateChecked = System.currentTimeMillis()
            store.updateLatest = nueva ?: ""
            _ui.update { it.copy(update = nueva) }
            // la de GitHub puede ser más vieja que la instalada: lo que importa es la que lleva este móvil
            toast(if (nueva != null) "Hay una versión nueva: $nueva" else "Estás al día: llevas la ${BuildConfig.VERSION_NAME}")
        }
    }

    /** Baja la versión nueva aquí mismo y abre el instalador; si algo falla, avisa y abre GitHub. */
    fun actualizar() {
        val v = _ui.value.update ?: return
        if (_ui.value.descarga != null) return // ya hay una bajando
        viewModelScope.launch {
            _ui.update { it.copy(descarga = 0) }
            val aviso = Updates.instalar(getApplication(), v, _ui.value.receptor) { p ->
                _ui.update { it.copy(descarga = p) }
            }
            _ui.update { it.copy(descarga = null) }
            if (aviso != null) toast(aviso, error = true)
        }
    }

    /** Copia del día de la base del móvil si la última automática tiene más de 24 h. */
    private suspend fun dailySnapshot() {
        if (!_ui.value.standalone) return
        val text = baseText ?: return
        withContext(Dispatchers.IO) {
            val last = store.snapshots().firstOrNull { it.name.count { c -> c == '_' } <= 2 }
            if (last == null || System.currentTimeMillis() - last.lastModified() > 24 * 3600_000L) store.saveSnapshot(text)
        }
    }

    fun snapshots(): List<java.io.File> = store.snapshots()

    fun snapshotNow() = viewModelScope.launch {
        val text = baseText ?: return@launch
        withContext(Dispatchers.IO) { store.saveSnapshot(text, "_manual") }
        toast("Copia guardada")
    }

    /** Vuelve a una copia; antes guarda una del estado actual para poder deshacerlo. */
    fun restoreSnapshot(file: java.io.File) = viewModelScope.launch {
        val text = withContext(Dispatchers.IO) { runCatching { file.readText() }.getOrNull() } ?: return@launch toast("No se pudo leer la copia", error = true)
        val parsed = withContext(Dispatchers.Default) { runCatching { ShifterState.parse(text) }.getOrNull() } ?: return@launch toast("La copia está dañada", error = true)
        saveLock.withLock {
            withContext(Dispatchers.IO) {
                baseText?.let { store.saveSnapshot(it, "_antes_de_restaurar") }
                store.saveBase(text)
            }
        }
        base = parsed
        baseText = text
        rebuild()
        toast("Copia restaurada")
    }

    /** Desactiva la sincronización: los datos se quedan en el móvil y se editan solo aquí. */
    fun disconnectPc() {
        if (outbox.isNotEmpty()) return toast("Hay ${outbox.size} cambios sin enviar: sincroniza antes de desconectar", error = true)
        store.serverUrl = ""
        store.baseEtag = null
        _ui.update { it.copy(serverUrl = "", conn = Conn.Offline, syncing = false) }
        if (base == null) viewModelScope.launch {
            // aún no había datos de la PC: la app sigue con su propia base
            val text = PlanFile.emptyBase()
            withContext(Dispatchers.IO) { store.saveBase(text) }
            baseText = text
            base = ShifterState.parse(text)
            rebuild()
        }
        toast("Sincronización con la PC desactivada")
    }

    /**
     * Estado visible = base de la PC + cambios locales pendientes, aplicados en orden.
     *
     * Rehacer la cola cuesta (cada cambio vuelve a pasar por las reglas con el plan entero), así que
     * se hace fuera del hilo de la pantalla: con muchos cambios sin enviar la app se quedaba colgada
     * al arrancar o al llegar una base nueva, y Android la cerraba por no responder.
     */
    private suspend fun rebuild() {
        val desde = base
        val cola = outbox.toList()
        val st = if (desde == null || cola.isEmpty()) desde else withContext(Dispatchers.Default) {
            var cur: ShifterState = desde
            for (op in cola) cur = runCatching { Engine.run(cur, op.method, op.path, op.body).first }.getOrElse { cur }
            cur
        }
        _ui.update { it.copy(data = st, stats = st, pending = outbox.size) }
        WeekWidget.refreshAll(getApplication())
    }

    private suspend fun saveOutbox() {
        val text = JSONArray(outbox.map { it.toJson() }).toString()
        withContext(Dispatchers.IO) { store.saveOutbox(text) }
    }

    /** Lo que espera a la PC, lo último primero, dicho en castellano. */
    fun pendingOps(): List<PendingOp> {
        val st = _ui.value.data
        return outbox.asReversed().map { op ->
            val celdas = op.keys.filter { it.first == "cell" }.map { it.second.split("|") }
            val quien = celdas.mapNotNull { it.getOrNull(0)?.toIntOrNull() }.distinct()
                .mapNotNull { id -> st?.people?.firstOrNull { it.id == id }?.display }.joinToString(", ")
            val dias = celdas.mapNotNull { it.getOrNull(1) }.distinct().sorted()
            val cuando = when (dias.size) {
                0 -> ""
                1 -> diaCorto(dias[0])
                else -> "${diaCorto(dias.first())} – ${diaCorto(dias.last())} · ${dias.size} días"
            }
            PendingOp(op.id, op.ts, opVerb(op, st), listOf(quien, cuando).filter { it.isNotEmpty() }.joinToString(" · "))
        }
    }

    /** Quitar uno de la cola: no se envía y el móvil vuelve a como estaba sin él. */
    fun dropPending(id: String) = viewModelScope.launch {
        if (!outbox.removeAll { it.id == id }) return@launch
        saveOutbox()
        rebuild()
        toast("Cambio descartado")
    }


    /** Sincroniza cada [UiState.syncSeconds] mientras la app está abierta (lo controla la Activity). */
    suspend fun syncLoop() {
        while (true) {
            // sin PC no hay nada que sincronizar: el reloj ni corre, se queda esperando a que se ponga una
            _ui.first { it.serverUrl.isNotEmpty() }
            // la espera va primero: abrir la app no es motivo para enviar nada a la PC
            delay(_ui.value.syncSeconds * 1000L)
            sync()
        }
    }

    fun refresh() = viewModelScope.launch { sync(force = true) }
    fun syncNow() = refresh()

    /** Para «deslizar para refrescar»: sincroniza (si hay PC) y vuelve; dura al menos 400 ms para que se vea. */
    suspend fun refreshNow() {
        val t0 = System.currentTimeMillis()
        sync(force = true)
        val dt = System.currentTimeMillis() - t0
        if (dt < 400) delay(400 - dt)
    }

    fun setSyncEvery(seconds: Int) {
        store.syncEvery = seconds
        _ui.update { it.copy(syncSeconds = seconds) }
    }

    /** 1) envía la cola  2) descarga la base si cambió. Sin PC no pasa nada: se sigue trabajando en local. */
    private suspend fun sync(force: Boolean = false) = syncLock.withLock {
        val url = _ui.value.serverUrl
        if (url.isEmpty()) return@withLock
        _ui.update { it.copy(syncing = true) }
        try {
            val api = Api(url)
            val sending = outbox.toList()
            if (sending.isNotEmpty()) {
                val res = JSONObject(api.post("/api/sync", JSONObject().put("ops", JSONArray(sending.map { it.toJson() }))))
                res.optLong("server_time").takeIf { it > 0 }?.let { store.clockOffset = it - System.currentTimeMillis() }
                val results = res.getJSONArray("results")
                val problems = (0 until results.length()).map { results.getJSONObject(it) }.filter { it.optString("status") != "ok" }
                val sentIds = sending.map { it.id }.toSet()
                outbox.removeAll { it.id in sentIds }
                saveOutbox()
                if (problems.isNotEmpty()) {
                    val first = problems.first().optString("error")
                    toast(if (problems.size == 1) "La PC no aplicó un cambio: $first" else "La PC no aplicó ${problems.size} cambios. Ej.: $first", error = true)
                }
            }
            when (val r = api.snapshot(if (force || base == null) null else store.baseEtag)) {
                is Api.SyncResult.NotModified -> r.serverTime?.let { store.clockOffset = it - System.currentTimeMillis() }
                is Api.SyncResult.Changed -> {
                    r.serverTime?.let { store.clockOffset = it - System.currentTimeMillis() }
                    val (clean, parsed) = withContext(Dispatchers.Default) {
                        val c = ShifterState.sanitize(r.body)
                        c to ShifterState.parse(c)
                    }
                    withContext(Dispatchers.IO) { store.saveBase(clean) }
                    store.baseEtag = r.etag
                    base = parsed
                    baseText = clean
                }
            }
            rebuild()
            store.lastSync = System.currentTimeMillis()
            lastSyncError = null
            _ui.update { it.copy(conn = Conn.Online, syncedAt = store.lastSync, syncing = false) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            // salir de la app corta la sincronización a medias: eso no es un error, se reanuda al volver
            throw e
        } catch (e: ApiException) {
            // sin conexión no se dice nada: ya se ve en la píldora de estado
            syncFailed(if (e.offline) null else e.message)
        } catch (e: JSONException) {
            android.util.Log.w("Shifter", "sync: la respuesta no es JSON de Shifter", e)
            syncFailed("La PC respondió algo que no es de Shifter: revisa la dirección en Más → Conexión con la PC")
        } catch (e: Exception) {
            android.util.Log.w("Shifter", "sync", e)
            syncFailed("No se pudo terminar la sincronización (${e.javaClass.simpleName}); se reintenta sola")
        }
    }

    /** Último fallo avisado: el mismo problema no vuelve a saltar cada minuto, solo cuando cambia. */
    private var lastSyncError: String? = null

    private fun syncFailed(msg: String?) {
        val nuevo = msg != null && msg != lastSyncError
        lastSyncError = msg
        _ui.update { it.copy(conn = Conn.Offline, syncing = false, message = if (nuevo) msg else it.message, messageError = nuevo || it.messageError) }
    }


    /**
     * Quita de la cola los cambios que ya no hacen falta: si al final el plan quedó como lo tiene la PC,
     * no se envía nada; y si unos pocos se anulan entre sí (quitar y volver a poner lo mismo, apagar y
     * encender una opción), se van los que sobran mientras el resultado siga siendo el mismo.
     */
    private fun trimOutbox(from: ShifterState, ops: List<Op>, target: String): List<Op> {
        if (ops.isEmpty() || ops.size > 150) return ops
        if (from.signature() == target) return emptyList()

        fun replay(list: List<Op>): String? {
            var st = from
            for (op in list) st = runCatching { Engine.run(st, op.method, op.path, op.body).first }.getOrElse { return null }
            return st.signature()
        }
        // un cambio que crea algo con id provisional no puede irse si otro posterior usa ese id
        fun safe(kept: List<Op>, dropped: List<Op>): Boolean {
            val ids = dropped.mapNotNull { it.temp?.second }
            if (ids.isEmpty()) return true
            val text = kept.joinToString(" ") { it.toJson().toString() }
            return ids.none { text.contains(it.toString()) }
        }
        // solo pueden anularse los cambios que tocan lo mismo (misma celda, persona, turno u opción):
        // así no se rehace la cola entera en cada toque, que con 20 o 30 cambios colgaba la app
        fun candidates(list: List<Op>): List<List<Int>> {
            val out = mutableListOf<List<Int>>()
            val shares = { i: Int, j: Int -> list[i].keys.any { it in list[j].keys } }
            for (i in list.indices) if (list.indices.any { it != i && shares(i, it) }) out += listOf(i)
            for (i in list.indices) for (j in i + 1 until list.size) if (shares(i, j)) out += listOf(i, j)
            return out
        }

        var cur = ops
        var changed = true
        while (changed && cur.isNotEmpty()) {
            changed = false
            val cands = candidates(cur)
            if (cands.size > 200) return cur // demasiado que comparar: la cola se envía tal cual
            for (idx in cands) {
                val dropped = idx.map { cur[it] }
                val kept = cur.filterIndexed { k, _ -> k !in idx }
                if (!safe(kept, dropped) || replay(kept) != target) continue
                cur = kept
                changed = true
                break
            }
        }
        return cur
    }

    /**
     * Limpia la cola fuera del hilo de la pantalla, justo antes de enviar: es una cuenta larga
     * (rehace la cola y compara el plan entero) y en el móvil colgaba la app al pintar.
     */
    private suspend fun trimOutboxSoon(after: ShifterState) {
        val from = base ?: return
        val snapshot = outbox.toList()
        if (snapshot.isEmpty()) return
        val kept = withContext(Dispatchers.Default) { trimOutbox(from, snapshot, after.signature()) }
        if (kept.size == snapshot.size || outbox.toList() != snapshot) return // llegaron más cambios: se deja igual
        outbox.clear(); outbox += kept
        _ui.update { it.copy(pending = outbox.size) }
        saveOutbox()
    }

    private var saveSoon: Job? = null
    private var widgetSoon: Job? = null

    /**
     * Sin PC, guardar rehace el plan entero (dos años de turnos son ~250 ms en el móvil). Pintar un
     * mes son treinta toques, así que se guarda una sola vez poco después del último; al salir de la
     * app [flushSave] lo adelanta para no perder nada.
     */
    private fun saveBaseSoon(after: ShifterState) {
        saveSoon?.cancel()
        saveSoon = viewModelScope.launch { delay(700); saveBaseNow(after) }
    }

    private suspend fun saveBaseNow(after: ShifterState) {
        saveLock.withLock {
            withContext(Dispatchers.IO) {
                val merged = PlanFile.merge(baseText, after)
                baseText = merged
                store.saveBase(merged)
            }
        }
        dailySnapshot()
        WeekWidget.refreshAll(getApplication())
    }

    /** Al irse la app al fondo: lo que estuviera esperando se guarda ya (HyperOS la mata enseguida). */
    fun flushSave() {
        val job = saveSoon?.takeIf { it.isActive } ?: return
        job.cancel()
        saveSoon = null
        val after = base ?: return
        viewModelScope.launch { saveBaseNow(after) }
    }

    /** El widget relee la base entera: con varios toques seguidos se refresca una vez al final. */
    private fun refreshWidgetSoon() {
        widgetSoon?.cancel()
        widgetSoon = viewModelScope.launch { delay(700); WeekWidget.refreshAll(getApplication()) }
    }

    /** Cambio hecho en el móvil: se aplica ya en la base local y se envía a la PC unos segundos después. */
    private fun local(path: String, body: JSONObject? = null, method: String = "POST", ok: String? = null, quiet: Boolean = false): Boolean {
        val st = _ui.value.data ?: run { if (!quiet) toast("Primero sincroniza con la PC una vez", error = true); return false }
        val (after, keys) = try {
            Engine.run(st, method, path, body)
        } catch (e: RuleError) {
            if (!quiet) toast(e.message ?: "No se puede", error = true)
            return false
        } catch (e: Exception) {
            if (!quiet) toast("No se pudo aplicar el cambio", error = true)
            return false
        }
        if (_ui.value.standalone) {
            // sin PC no hay a quién enviar: se guarda directamente en la base del móvil
            base = after
            _ui.update { it.copy(data = after, stats = after).withMsg(ok) }
            saveBaseSoon(after)
            return true
        }
        val table = path.trim('/').split("/").let { p -> if (method == "POST" && p.size == 2 && p[1] in setOf("people", "shifts", "assignments", "swaps", "balance")) p[1] else null }
        fun ids(s: ShifterState, t: String) = when (t) {
            "people" -> s.people.map { it.id }; "shifts" -> s.shifts.map { it.id }; "swaps" -> s.swaps.map { it.id }
            "balance" -> s.balance.map { it.id }; else -> s.assignments.map { it.id }
        }
        // id provisional de lo creado en el móvil: la PC lo traduce al id real (también cambios y saldo)
        val temp = table?.let { t -> val before = ids(st, t).toSet(); ids(after, t).firstOrNull { it < 0 && it !in before }?.let { t to it } }
        outbox += Op(UUID.randomUUID().toString(), System.currentTimeMillis() + store.clockOffset, method, path, body, keys, temp)
        _ui.update { it.copy(data = after, stats = after, pending = outbox.size).withMsg(ok) }
        viewModelScope.launch { saveOutbox() } // primero se guarda: si la app se cierra, el cambio no se pierde
        refreshWidgetSoon() // el widget lee la base y la cola guardadas
        pushSoon?.cancel()
        pushSoon = viewModelScope.launch {
            delay(3_000) // varios toques seguidos viajan juntos
            trimOutboxSoon(after) // lo que se anula (quitar y volver a poner lo mismo) no viaja a la PC
            sync()
        }
        return true
    }

    fun goMonth(delta: Int) = showMonth(_ui.value.month.plusMonths(delta.toLong()))
    fun goToday() = showMonth(YearMonth.now())

    fun showMonth(ym: YearMonth) {
        _ui.update { it.copy(month = ym) } // la base local tiene todos los meses: cambiar de mes no pide nada
        saved["month"] = ym.toString()
        // los asuetos nacionales de ese año se ponen al abrirlo; con PC la op viaja también a ella
        val data = _ui.value.data
        if (data != null && data.needsNationalAsuetos(ym.year)) {
            // el año entero, no solo este mes: así los nacionales están en todos los años
            local("/api/asuetos/ensure", JSONObject().put("year", ym.year))
        }
    }

    fun setPerson(id: Int) {
        store.personId = id
        val recents = (listOf(id) + _ui.value.recents.filter { it != id }).take(6)
        store.recents = recents
        val compare = _ui.value.compareIds - id
        store.compareIds = compare
        _ui.update { it.copy(personId = id, recents = recents, compareIds = compare) }
    }

    fun toggleCompare(id: Int) {
        val ids = _ui.value.compareIds.let { if (id in it) it - id else it + id }
        store.compareIds = ids
        _ui.update { it.copy(compareIds = ids) }
    }

    fun clearCompare() {
        store.compareIds = emptySet()
        _ui.update { it.copy(compareIds = emptySet()) }
    }

    fun setCompareMode(mode: CompareMode) {
        store.compareFree = mode == CompareMode.Free
        _ui.update { it.copy(compareMode = mode) }
    }

    fun setPatternsBeta(on: Boolean) {
        store.patternsBeta = on
        _ui.update { it.copy(patternsBeta = on, tool = if (it.tool is Tool.PatternTool) null else it.tool) }
    }

    fun setStatsV2(on: Boolean) {
        store.statsV2 = on
        _ui.update { it.copy(statsV2 = on) }
    }

    /**
     * Los bloques que ofrece «Pintar con patrones»: los que más repite el equipo entero, no solo la
     * persona que se está pintando, y siempre empezando por un turno de día o de noche. Se sacan
     * del historial que hay cargado, pero el móvil solo trae el mes y los de al lado: en un mes
     * vacío no habría ninguno, así que se guardan los últimos que sí salieron y se usan esos.
     */
    fun patterns(): List<Patterns.Pattern> {
        val data = _ui.value.data ?: return Patterns.decode(store.patternsAll).ifEmpty { Patterns.base() }
        val found = Patterns.suggest(data)
        if (found.isNotEmpty()) {
            store.patternsAll = Patterns.encode(found)
            return found
        }
        return Patterns.decode(store.patternsAll).ifEmpty { Patterns.base() }
    }

    /** Borra el informe del cierre inesperado (ya se miró). */
    fun clearCrash() {
        Crash.clear(getApplication())
        _ui.update { it.copy(crashReport = null) }
    }

    fun setShareAppLook(on: Boolean) {
        store.shareAppLook = on
        _ui.update { it.copy(shareAppLook = on) }
    }

    fun setHideDayTasks(on: Boolean) {
        store.hideDayTasks = on
        _ui.update { it.copy(hideDayTasks = on) }
    }

    fun setHideTodayShift(on: Boolean) {
        store.hideTodayShift = on
        _ui.update { it.copy(hideTodayShift = on) }
    }

    /** Guarda la lista de planes entregados tal cual queda (añadir, editar, borrar y marcar). */
    fun setEntregas(lista: List<Entrega>) {
        store.entregas = Entregas.encode(lista)
        _ui.update { it.copy(entregas = lista) }
    }

    /** Ajustes ocultos (mantener pulsada la versión): la lista de planes entregados. */
    fun setEntregasOn(on: Boolean) {
        store.entregasOn = on
        _ui.update { it.copy(entregasOn = on) }
    }

    /**
     * Ajustes ocultos: encender compartir y exportar, que vienen apagados. Solo en la app completa;
     * la de solo mirar no comparte aunque se toque esto.
     */
    fun setShareUnlocked(on: Boolean) {
        store.shareUnlocked = on
        _ui.update { it.copy(shareUnlocked = on && !SOLO_RECEPTOR) }
    }

    fun setWidgetFromToday(on: Boolean) {
        store.widgetFromToday = on
        _ui.update { it.copy(widgetFromToday = on) }
        WeekWidget.refreshAll(getApplication())
    }

    fun setTheme(theme: String) {
        store.theme = theme
        _ui.update { it.copy(theme = theme) }
    }

    fun setServer(input: String) {
        val url = Api.normalize(input)
        // la base y los cambios pendientes se conservan: normalmente es la misma PC con otra IP
        store.serverUrl = url
        store.baseEtag = null
        _ui.update { it.copy(serverUrl = url, conn = Conn.Syncing) }
        refresh()
    }

    /** Busca la PC sola en la red del móvil (el puerto, el de la dirección guardada o el de siempre). */
    suspend fun findServer(): String? {
        val port = _ui.value.serverUrl.substringAfterLast(':', "5050").toIntOrNull() ?: 5050
        return Api.findServer(port) ?: if (port != 5050) Api.findServer(5050) else null
    }

    suspend fun testServer(input: String): String? = try {
        Api(Api.normalize(input)).snapshot(null)
        null
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: ApiException) {
        e.message
    } catch (e: Exception) {
        "Dirección no válida"
    }

    fun consumeMessage() = _ui.update { it.copy(message = null, messageError = false) }
    fun toast(msg: String, error: Boolean = false) = _ui.update { it.copy(message = msg, messageError = error) }

    /** Aviso de que algo salió bien: solo si lo hay, y apaga el rojo del fallo anterior. */
    private fun UiState.withMsg(ok: String?) = if (ok == null) this else copy(message = ok, messageError = false)

    // --- estadísticas (todas las asignaciones: /api/stats) ---

    /** Las estadísticas se calculan en el móvil con la base local: no hay nada que descargar. */
    fun loadStats() = Unit

    /** Intervalo de las tablas "Todos" (fin exclusivo); null = trimestre actual. */
    fun setInterval(range: Pair<LocalDate, LocalDate>?) {
        store.statsInterval = range?.let { it.first.toString() to it.second.toString() }
        _ui.update { it.copy(interval = range) }
    }

    // --- edición rápida ---

    /** La barra abre en «Turnos» con la Mañana elegida (es lo que más se pinta), en el mismo paso. */
    fun setEditing(on: Boolean) = _ui.update {
        val manana = if (on) it.data?.pickerShifts?.firstOrNull { s -> s.group == "mañana" && !s.isOff } else null
        it.copy(editing = on, tool = manana?.let { s -> Tool.ShiftTool(s.id) }, swap = if (on) it.swap else null)
    }

    /** Poner herramienta (al cambiar de pestaña): se pone, no se alterna. */
    fun setTool(tool: Tool?) = _ui.update {
        it.copy(tool = tool, swap = if (tool == Tool.Swap) (it.swap ?: SwapDraft()) else null)
    }

    /** Elegir herramienta; tocar la misma la suelta. "Crear cambio" abre un borrador nuevo. */
    fun pickTool(tool: Tool?) = setTool(if (_ui.value.tool == tool) null else tool)

    /** Aplica la herramienta elegida al día tocado. Devuelve false si no hay herramienta (se abre la hoja del día). */
    fun applyTool(date: LocalDate): Boolean {
        val s = _ui.value
        val tool = s.tool ?: return false
        val pid = s.person?.id ?: return true
        when (tool) {
            Tool.Clear -> setShift(pid, date, null)
            is Tool.ShiftTool -> {
                val asueto = s.data?.shift(tool.shiftId)?.group == "asueto"
                val yaEs = s.data?.on(date.toString())?.any { s.data.shift(it.shiftId)?.group == "asueto" } == true
                // ponerlo pregunta el tipo; tocarlo otra vez lo quita sin preguntar
                if (asueto && !yaEs) _ui.update { it.copy(askAsueto = date) } else setShift(pid, date, tool.shiftId)
            }
            is Tool.TaskTool -> setTask(pid, date, tool.code)
            is Tool.PatternTool -> applySequence(date, tool.codes.joinToString(" "))
            Tool.Lead -> {
                val data = s.data
                val group = data?.of(pid, date.toString())?.mapNotNull { data.shift(it.shiftId) }
                    ?.firstOrNull { !it.isOff && it.group in setOf("mañana", "tarde", "noche") }?.group
                if (group == null) toast("Ese día no tiene turno de trabajo", error = true) else toggleLead(pid, date, group)
            }
            Tool.Swap -> swapPickDay(pid, date)
        }
        return true
    }

    // --- crear cambio ---

    private fun updateSwap(f: (SwapDraft) -> SwapDraft) = _ui.update { s -> s.copy(swap = s.swap?.let(f)) }

    private fun swapPickDay(pid: Int, date: LocalDate) {
        val s = _ui.value
        val sw = s.swap ?: return
        val key = date.toString()
        if (!sw.past && date.isBefore(LocalDate.now())) {
            toast("Ese día ya pasó: activa «Modo pasado» para registrar cambios ocurridos", error = true)
            return
        }
        if (sw.noReceiver) {
            val sid = sw.newShiftId ?: return toast("Elige primero el turno que queda (M, N, L…) y luego toca el día", error = true)
            // tocar con el mismo turno lo quita; con otro, lo cambia
            updateSwap { it.copy(dayShifts = if (it.dayShifts[key] == sid) it.dayShifts - key else it.dayShifts + (key to sid)) }
            return
        }
        val data = s.data ?: return
        data.awayLabel(pid, key)?.let { return toast("Ese día estás de $it: no se puede cambiar", error = true) }
        val work = data.of(pid, key).filter { a -> data.shift(a.shiftId)?.group in SWAPPABLE }
        if (work.isEmpty()) {
            toast("Ese día no tienes turno que cambiar", error = true)
            return
        }
        updateSwap { d ->
            val ids = work.map { it.id }.toSet()
            val mine = if (d.mine.any { it.id in ids }) d.mine.filterNot { it.id in ids } else d.mine + work
            d.copy(mine = mine, suggestions = null)
        }
    }

    fun swapSet(f: (SwapDraft) -> SwapDraft) = updateSwap(f)

    /** Buscar quién te cambia (con una persona o con cualquiera): se calcula en el móvil, con o sin PC. */
    fun swapSearch() {
        val s = _ui.value
        val sw = s.swap ?: return
        val pid = s.person?.id ?: return
        val data = s.data ?: return
        if (sw.mine.isEmpty()) {
            toast("Toca primero tus turnos en el calendario", error = true)
            return
        }
        updateSwap { it.copy(searching = true, suggestions = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                try {
                    data.swapSuggestions(pid, sw.mine.map { it.id }, sw.personB, allowPast = sw.past)
                } catch (e: RuleError) {
                    toast(e.message ?: "No se puede", error = true)
                    null
                }
            }
            updateSwap { it.copy(searching = false, suggestions = result ?: emptyList()) }
            if (result != null && result.isEmpty()) toast("Sin cambios viables según las reglas (ventana 15 días, rachas, 16 h)", error = true)
        }
    }

    /** Proponer el cambio: con una sugerencia elegida, o con los turnos de la otra persona marcados a mano. */
    fun swapPropose(personB: Int? = null, idsB: List<Int>? = null, option: String? = null, force: Boolean = false) {
        val s = _ui.value
        val sw = s.swap ?: return
        val pid = s.person?.id ?: return
        val body = JSONObject().put("person_a", pid).put("year", s.month.year).put("month", s.month.monthValue)
        val today = LocalDate.now().toString()
        body.put("reason", sw.reason.trim())
        if (sw.noReceiver) {
            if (sw.dayShifts.isEmpty()) return toast("Elige un turno y toca los días del cambio", error = true)
            body.put("no_receiver", true)
                .put("ids_a", JSONArray())
                .put("entries", JSONArray(sw.dayShifts.toSortedMap().map { (d, sid) -> JSONObject().put("date", d).put("shift_id", sid) }))
            if (sw.days.any { it < today }) body.put("allow_past", true)
        } else {
            val b = personB ?: sw.personB ?: return toast("Elige con quién cambias", error = true)
            val theirs = idsB ?: sw.theirs
            if (sw.mine.isEmpty() || theirs.isEmpty()) return toast("Elige tu turno y el de la otra persona", error = true)
            body.put("person_b", b).put("ids_a", JSONArray(sw.mine.map { it.id })).put("ids_b", JSONArray(theirs))
            if (option != null && option.isNotEmpty()) body.put("option", option)
            if (sw.past || sw.mine.any { it.date < today }) body.put("allow_past", true)
            if (force) body.put("force", true)
        }
        val okText = if (!sw.noReceiver) "Cambio propuesto" else {
            val delta = s.data?.ownAdjustDelta(pid, sw.dayShifts) ?: 0
            if (delta == 0) "Ajuste registrado (mismas horas)" else "Ajuste registrado · saldo ${fmtSaldo(delta)} (${saldoPhrase(delta)})"
        }
        // «Solo yo» se guarda en el móvil al momento (con o sin PC); con otra persona necesita la PC
        local("/api/swaps", body, ok = okText) // se registra en el móvil y la PC lo valida al sincronizar
        _ui.update { it.copy(swap = null, tool = null) }
    }

    // --- saldo de horas (se guarda en el móvil y se envía a la PC al sincronizar) ---

    /** Anota horas a mano: minutes > 0 se le deben a la persona, < 0 la persona debe (o se salda). */
    fun addBalance(personId: Int, date: LocalDate, minutes: Int, reason: String) =
        local("/api/balance", JSONObject().put("person_id", personId).put("date", date.toString()).put("minutes", minutes).put("reason", reason.trim()),
            ok = "Saldo anotado")

    /** Saldar cambiando días propios («Solo yo»): p. ej. un día de trabajo pasa a Libre. */
    fun ownAdjust(personId: Int, dayShifts: Map<String, Int>, reason: String) {
        if (dayShifts.isEmpty()) return toast("Elige al menos un día", error = true)
        val body = JSONObject().put("person_a", personId).put("no_receiver", true).put("ids_a", JSONArray())
            .put("entries", JSONArray(dayShifts.toSortedMap().map { (d, sid) -> JSONObject().put("date", d).put("shift_id", sid) }))
            .put("reason", reason.trim().ifEmpty { "Saldar horas" })
        if (dayShifts.keys.any { it < LocalDate.now().toString() }) body.put("allow_past", true)
        val delta = _ui.value.data?.ownAdjustDelta(personId, dayShifts) ?: 0
        local("/api/swaps", body, ok = "Saldado · ${fmtSaldo(delta)}")
    }

    fun deleteBalance(id: Int) = local("/api/balance/$id", method = "DELETE", ok = "Anotación borrada")

    // --- barra: mes completo y secuencias ---

    fun fillMonth() = _ui.value.person?.let { p ->
        local("/api/assignments/fill", JSONObject().put("person_id", p.id).put("year", _ui.value.month.year).put("month", _ui.value.month.monthValue), ok = "Mes rellenado")
    }

    /** Pinta ese turno en esos días (los huecos de un mes), uno a uno: el resto se queda como está. */
    fun paintDays(personId: Int, days: List<LocalDate>, shiftId: Int, ok: String? = null) {
        if (days.isEmpty()) return toast("No quedaban días que poner", error = true)
        local(
            "/api/assignments/set_many",
            JSONObject().put("person_id", personId).put("shift_id", shiftId)
                .put("dates", JSONArray(days.map { it.toString() })),
            ok = ok,
        )
    }

    fun clearMonth() = _ui.value.person?.let { p ->
        local("/api/assignments/clear", JSONObject().put("person_id", p.id).put("year", _ui.value.month.year).put("month", _ui.value.month.monthValue), ok = "Mes borrado")
    }

    /** Igual que la web: si la mayoría de códigos son asignaciones (A, B, REL…) usa task_sequence. */
    fun applySequence(start: LocalDate, text: String) {
        val p = _ui.value.person ?: return
        val data = _ui.value.data ?: return
        val tokens = text.split(Regex("[\\s,]+")).filter { it.isNotBlank() }.map { it.uppercase() }
        if (tokens.isEmpty()) return toast("Escribe la secuencia, p. ej. M M M L", error = true)
        val abbrs = data.shifts.map { it.abbr.uppercase() }.toSet()
        val codes = ShifterState.TASK_GROUPS.flatMap { it.third }.toSet()
        val taskHits = tokens.count { it in codes && it !in abbrs }
        val path = if (taskHits * 2 > tokens.size) "/api/assignments/task_sequence" else "/api/assignments/sequence"
        local(path, JSONObject().put("person_id", p.id).put("start_date", start.toString()).put("tokens", JSONArray(tokens)), ok = "Secuencia aplicada")
    }

    // --- asignaciones de cualquier persona (hoja del día) ---

    fun addAssignment(personId: Int, date: LocalDate, shiftId: Int, task: String, start: String?, end: String?) =
        local("/api/assignments", JSONObject().put("person_id", personId).put("date", date.toString()).put("shift_id", shiftId)
            .put("task", task).put("custom_start", start ?: JSONObject.NULL).put("custom_end", end ?: JSONObject.NULL))

    fun updateAssignment(id: Int, shiftId: Int, task: String, start: String?, end: String?, lead: Boolean) =
        local("/api/assignments/$id", JSONObject().put("shift_id", shiftId).put("task", task)
            .put("custom_start", start ?: JSONObject.NULL).put("custom_end", end ?: JSONObject.NULL).put("is_lead", lead), method = "PUT")

    fun deleteAssignment(id: Int) = local("/api/assignments/$id", method = "DELETE")

    // --- personas, turnos y opciones ---

    fun savePerson(id: Int?, fields: JSONObject) =
        if (id == null) local("/api/people", fields, ok = "Persona añadida") else local("/api/people/$id", fields, method = "PUT", ok = "Persona guardada")

    fun deletePerson(id: Int) = local("/api/people/$id", method = "DELETE", ok = "Persona eliminada")
    fun togglePin(id: Int) = local("/api/people/$id/pin", JSONObject())

    /** Nuevo orden de los fijados (ids de arriba abajo), como arrastrarlos en la web. */
    fun reorderPinned(ids: List<Int>) = local("/api/people/reorder", JSONObject().put("ids", JSONArray(ids)))

    fun saveShift(id: Int?, fields: JSONObject) =
        if (id == null) local("/api/shifts", fields, ok = "Turno añadido") else local("/api/shifts/$id", fields, method = "PUT", ok = "Turno guardado")

    fun deleteShift(id: Int) = local("/api/shifts/$id", method = "DELETE", ok = "Turno eliminado")

    fun saveSettings(values: Map<String, String>) =
        local("/api/settings", JSONObject(values as Map<*, *>), ok = "Opciones guardadas")

    fun deleteSwap(id: Int) = local("/api/swaps/$id", method = "DELETE", ok = "Cambio eliminado")
    fun approveSwapException(id: Int) = local("/api/swaps/$id/approve", JSONObject().put("exception", true), ok = "Cambio aprobado (excepción)")

    // --- importar / exportar ---

    suspend fun exportFile(kind: String, target: java.io.File): String? = try {
        Api(_ui.value.serverUrl).download("/api/export/$kind?name=${java.net.URLEncoder.encode(target.nameWithoutExtension, "UTF-8")}", target)
        null
    } catch (e: ApiException) {
        e.message
    }

    fun importFile(kind: String, name: String, bytes: ByteArray) {
        val url = _ui.value.serverUrl
        viewModelScope.launch {
            sync()
            if (!_ui.value.online || outbox.isNotEmpty()) return@launch toast("Importar necesita la PC encendida y todo sincronizado", error = true)
            val err = actLock.withLock {
                try {
                    Api(url).upload("/api/import/$kind", name, bytes)
                    null
                } catch (e: ApiException) {
                    e.message
                }
            }
            _ui.update { it.copy(message = err ?: "Datos importados", messageError = err != null) }
            sync(force = true)
        }
    }

    // --- acciones (en cola; el servidor aplica las reglas y devuelve error si no se puede) ---

    /** Acciones que necesitan la PC (cambios de turno con otra persona): primero se envía la cola local. */
    private fun act(path: String, body: JSONObject? = null, method: String = "POST", ok: String? = null) {
        val url = _ui.value.serverUrl
        if (url.isEmpty()) return toast("Esto se registra en la PC: actívala en Más → Conexión y apariencia → Ajustes avanzados", error = true)
        viewModelScope.launch {
            sync()
            if (!_ui.value.online || outbox.isNotEmpty()) return@launch toast("Esto necesita la PC encendida y todo sincronizado", error = true)
            val err = actLock.withLock {
                try {
                    Api(url).send(method, path, body)
                    null
                } catch (e: ApiException) {
                    if (e.offline) _ui.update { it.copy(conn = Conn.Offline) }
                    e.message
                }
            }
            _ui.update { it.copy(message = err ?: ok ?: it.message, messageError = err != null) }
            sync()
        }
    }

    private fun dayBody(personId: Int, date: LocalDate) = JSONObject()
        .put("person_id", personId)
        .put("date", date.toString())
        .put("year", date.year)
        .put("month", date.monthValue)

    /** Igual que la web: tocar el mismo turno otra vez lo quita. shiftId null borra el día. */
    fun setShift(personId: Int, date: LocalDate, shiftId: Int?, kind: String? = null) =
        local("/api/assignments/set", dayBody(personId, date).put("shift_id", shiftId ?: JSONObject.NULL).apply { kind?.let { put("kind", it) } })

    /** Respuesta a «¿nacional o institucional?»: null cancela. */
    fun pickAsuetoKind(kind: String?) {
        val date = _ui.value.askAsueto ?: return
        val pid = _ui.value.person?.id
        val shiftId = (_ui.value.tool as? Tool.ShiftTool)?.shiftId
        _ui.update { it.copy(askAsueto = null) }
        if (kind != null && pid != null && shiftId != null) setShift(pid, date, shiftId, kind)
    }

    fun setTask(personId: Int, date: LocalDate, task: String) =
        local("/api/assignments/settask", dayBody(personId, date).put("task", task))

    fun toggleLead(personId: Int, date: LocalDate, group: String) =
        local("/api/assignments/togglelead", dayBody(personId, date).put("group", group))

    fun toggleHighlight(key: String) = _ui.update { it.copy(highlight = if (key in it.highlight) it.highlight - key else it.highlight + key) }

    /** Guarda el día (número) del pago o la reunión para el mes, como savePayDay/saveMeetDay de la web. */
    fun saveSpecialDay(base: String, ym: YearMonth, day: String) {
        val key = "${base}_%04d-%02d".format(ym.year, ym.monthValue)
        local("/api/settings", JSONObject().put(key, day), ok = if (day.isEmpty()) "Vuelve al día por defecto" else "Guardado")
    }

    /** Mueve el pago o la reunión del mes de [date] a ese día; reset vuelve al valor por defecto. */
    fun setSpecialDay(base: String, ym: YearMonth, date: LocalDate?) {
        val key = "${base}_%04d-%02d".format(ym.year, ym.monthValue)
        val label = if (base == "pay_day") "Día de pago" else "Reunión"
        local(
            "/api/settings",
            JSONObject().put(key, date?.dayOfMonth?.toString() ?: ""),
            ok = if (date == null) "$label restablecido" else "$label movido al ${date.dayOfMonth}",
        )
    }

    fun approveSwap(id: Int) = local("/api/swaps/$id/approve", JSONObject(), ok = "Cambio aprobado")
    fun rejectSwap(id: Int) = local("/api/swaps/$id/reject", JSONObject(), ok = "Cambio rechazado")
}