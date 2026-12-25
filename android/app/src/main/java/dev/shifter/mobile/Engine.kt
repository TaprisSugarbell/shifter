package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Cambio hecho en el móvil. Es la misma llamada que haría la web ({method, path, body}); se aplica al instante
 * en la base local con [Engine] y se envía a la PC en la siguiente sincronización.
 */
data class Op(
    val id: String,
    val ts: Long, // hora del servidor estimada (ms) en que se hizo
    val method: String,
    val path: String,
    val body: JSONObject?,
    val keys: List<Pair<String, String>> = emptyList(),
    val temp: Pair<String, Int>? = null, // tabla e id provisional si crea algo
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("ts", ts).put("method", method).put("path", path)
        .put("body", body ?: JSONObject.NULL)
        .put("keys", JSONArray(keys.map { JSONArray(listOf(it.first, it.second)) }))
        .apply { temp?.let { put("temp", JSONObject().put("table", it.first).put("id", it.second)) } }

    companion object {
        fun fromJson(o: JSONObject): Op {
            val k = o.optJSONArray("keys") ?: JSONArray()
            val t = o.optJSONObject("temp")
            return Op(
                id = o.getString("id"),
                ts = o.getLong("ts"),
                method = o.getString("method"),
                path = o.getString("path"),
                body = o.optJSONObject("body"),
                keys = (0 until k.length()).map { k.getJSONArray(it).let { a -> a.getString(0) to a.getString(1) } },
                temp = t?.let { it.getString("table") to it.getInt("id") },
            )
        }
    }
}

class RuleError(message: String) : Exception(message)

/**
 * Las reglas de routes.py, en el móvil, para poder pintar y editar sin conexión.
 * La PC las vuelve a aplicar al sincronizar: si allí algo no cuadra, gana lo que diga la PC.
 */
class Engine(state: ShifterState) {
    private val shifts = state.shifts.toMutableList()
    private val people = state.people.toMutableList()
    private val asg = state.assignments.toMutableList()
    private val settings = state.settings.toMutableMap()
    private val manual = state.manualChanges.toMutableSet()
    private val swaps = state.swaps.map { JSONObject(it.raw) }.toMutableList()
    private val balance = state.balance.toMutableList()
    private val base = state
    private var nextId = minOf(
        -1,
        (state.assignments.map { it.id } + state.people.map { it.id } + state.shifts.map { it.id } +
            state.swaps.map { it.id } + state.balance.map { it.id }).minOrNull() ?: 0,
    ) - 1

    private fun newId() = nextId--
    private fun shift(id: Int) = shifts.firstOrNull { it.id == id }
    private fun groupOf(a: Assignment) = shift(a.shiftId)?.group.orEmpty()
    private fun offOf(a: Assignment) = shift(a.shiftId)?.isOff ?: false
    private fun on(pid: Int, date: String) = asg.filter { it.personId == pid && it.date == date }
    private fun next(date: String) = LocalDate.parse(date).plusDays(1).toString()
    private fun prev(date: String) = LocalDate.parse(date).minusDays(1).toString()
    private fun insert(pid: Int, date: String, shiftId: Int, task: String = "", start: String? = null, end: String? = null): Assignment =
        Assignment(newId(), pid, date, shiftId, task, start, end, false).also { asg += it }
    private fun firstShift(group: String, off: Boolean? = null) =
        shifts.filter { it.group == group && (off == null || it.isOff == off) }.minByOrNull { it.id }

    fun result(): ShifterState = base.copy(
        shifts = shifts.toList(), people = people.toList(), assignments = asg.toList(),
        settings = settings.toMap(), manualChanges = manual.toSet(),
        swaps = swaps.map(ShifterState::swapFrom), balance = balance.toList(),
    )

    // --- reglas compartidas ---

    private fun nightDayConflict(pid: Int, date: String, group: String): String? {
        fun has(d: String, g: String) = on(pid, d).let { l -> l.any { groupOf(it) == g } && l.none { groupOf(it) == "incapacidad" } }
        return when (group) {
            "mañana" -> if (has(prev(date), "noche")) "No se puede colocar: el día anterior hubo Noche (sumaría 24h)" else null
            "noche" -> if (has(next(date), "mañana")) "No se puede colocar: al día siguiente hay Mañana (sumaría 24h)" else null
            else -> null
        }
    }

    /**
     * check_off_run_set: ¿poner un libre en date deja 5 libres seguidos?
     *
     * Cuenta solo la racha que toca ese día: antes se miraba una ventana de ±10 días y cualquier
     * racha suelta la daba por buena, así que con una vacación de tres semanas cerca no se podía
     * poner (ni rellenar) un libre que no pegaba con ella.
     */
    private fun offRun(pid: Int, date: String): Boolean {
        val d = LocalDate.parse(date)
        fun off(day: LocalDate): Boolean {
            // la vacación no es un libre: no cuenta para la racha (si no, no se podía poner un
            // Libre al lado de una vacación de tres semanas)
            val e = on(pid, day.toString()).filter { groupOf(it) !in setOf("notrabajado", "permiso", "promocion", "vacacion") }
            return e.isNotEmpty() && e.all { offOf(it) }
        }
        var run = 1
        var i = 1L
        while (i <= 10 && off(d.minusDays(i))) { run++; i++ }
        i = 1
        while (i <= 10 && off(d.plusDays(i))) { run++; i++ }
        return run >= 5
    }

    private fun descansoId(): Int = firstShift("descanso")?.id ?: newId().also {
        shifts += Shift(it, "Descanso", "D", 0xFF7B8794, null, null, true, "descanso", (shifts.maxOfOrNull { s -> s.sortOrder } ?: 0) + 1)
    }

    private fun descansoOnAsueto(pid: Int, date: String, did: Int) {
        if (on(pid, date).map { groupOf(it) }.toSet() == setOf("asueto")) insert(pid, date, did)
    }

    private fun ensureDescanso(pid: Int, date: String, did: Int) {
        val l = on(pid, date)
        if (l.any { !offOf(it) && groupOf(it) !in setOf("asueto", "incapacidad") }) return
        val off = l.firstOrNull { groupOf(it) in setOf("libre", "descanso") }
        if (off != null) { asg[asg.indexOf(off)] = off.copy(shiftId = did); return }
        if (l.isEmpty()) insert(pid, date, did)
    }

    /** Al quitar una Noche, quita el Descanso que se puso solo al día siguiente (si está solo). */
    private fun dropDescansoAfterNight(pid: Int, date: String) {
        if (on(pid, date).any { groupOf(it) == "noche" }) return
        val rows = on(pid, next(date))
        if (rows.isNotEmpty() && rows.all { groupOf(it) == "descanso" }) asg.removeAll(rows.toSet())
    }

    /**
     * El Descanso del día siguiente a una Noche es obligatorio: va aunque haga cinco días libres
     * seguidos. Ese límite es para los libres que se eligen, no para el descanso que impone la Noche
     * (y cuando el día ya tenía un Libre siempre se ha puesto, así que antes era desigual).
     */
    private fun descansoAfterNight(pid: Int, date: String, group: String) {
        if (group != "noche") return
        val n = next(date)
        val did = descansoId()
        descansoOnAsueto(pid, n, did)
        ensureDescanso(pid, n, did)
    }

    /** Pone o quita el asueto a todo el equipo. kind: NAC (se repite cada año) o INST (solo ese año). */
    private fun asuetoGlobal(date: String, add: Boolean, kind: String = "INST") {
        val aid = firstShift("asueto")?.id ?: return
        val type = if (kind.uppercase() == "NAC") "NAC" else "INST"
        setNationalDay(date, add && type == "NAC")
        if (!add) {
            val ids = shifts.filter { it.group == "asueto" }.map { it.id }.toSet()
            asg.removeAll { it.date == date && it.shiftId in ids }
            return
        }
        people.forEach { p -> if (on(p.id, date).none { groupOf(it) == "asueto" }) insert(p.id, date, aid, type) }
    }

    /** Días «MM-DD» de asueto nacional, guardados en las opciones para repetirlos cada año. */
    private fun nationalDays() = ShifterState.parseNationalDays(settings["asuetos_nacionales"]).toMutableSet()

    private fun setNationalDay(date: String, add: Boolean) {
        val days = nationalDays()
        if (add) days += date.substring(5) else days -= date.substring(5)
        settings["asuetos_nacionales"] = JSONArray(days.sorted()).toString()
    }

    /**
     * Pone los asuetos nacionales que falten en ese año (o solo en ese mes, si se pide).
     * El nacional vale para todos los años: al abrir un año cualquiera, los suyos ya están puestos.
     */
    fun ensureNationalAsuetos(year: Int, month: Int? = null) {
        val aid = firstShift("asueto")?.id ?: return
        for (day in nationalDays()) {
            if (month != null && day.substring(0, 2).toIntOrNull() != month) continue
            val target = "%04d-%s".format(year, day)
            val date = runCatching { LocalDate.parse(target) }.getOrNull() ?: continue // 02-29 en año normal
            val ds = date.toString()
            if (asg.any { it.date == ds && groupOf(it) == "asueto" }) continue
            people.forEach { p -> insert(p.id, ds, aid, "NAC") }
        }
    }

    private fun taskGroup(task: String) = when (task.uppercase()) {
        in setOf("A", "B", "E", "F", "G", "H", "MT", "PR", "FG", "CE", "HD", "CD", "CAP") -> "mañana"
        "REL" -> "tarde"
        in setOf("I", "J", "K") -> "noche"
        else -> null
    }

    private val groupNames = mapOf("mañana" to "Día (Mañana)", "tarde" to "Tarde", "noche" to "Noche")
    /** F y G se guardan como FG en fines de semana y asuetos: ese día cubre las dos. */
    private fun weekendFg(task: String, date: String, pid: Int) =
        if (task in setOf("F", "G") &&
            (LocalDate.parse(date).dayOfWeek.value >= 6 || on(pid, date).any { groupOf(it) == "asueto" })
        ) "FG" else task

    // --- rutas ---

    /** Aplica la op; lanza RuleError con el mismo mensaje que daría la PC. */
    fun apply(method: String, path: String, b: JSONObject?) {
        val body = b ?: JSONObject()
        val parts = path.trim('/').split("/") // api, recurso, …
        val id = parts.getOrNull(2)?.toIntOrNull()
        when {
            path == "/api/asuetos/ensure" -> ensureNationalAsuetos(body.getInt("year"), body.optInt("month", 0).takeIf { it in 1..12 })
            path == "/api/assignments/set" -> set(
                body.getInt("person_id"), body.getString("date"),
                if (body.isNull("shift_id")) null else body.getInt("shift_id"), body.optString("kind", "INST"),
            )
            path == "/api/assignments/settask" -> setTask(body.getInt("person_id"), body.getString("date"), body.optString("task"))
            path == "/api/assignments/togglelead" -> toggleLead(body.getInt("person_id"), body.getString("date"), body.optString("group").ifEmpty { null })
            path == "/api/assignments/sequence" -> sequence(body.getInt("person_id"), body.getString("start_date"), body.getJSONArray("tokens"))
            path == "/api/assignments/task_sequence" -> taskSequence(body.getInt("person_id"), body.getString("start_date"), body.getJSONArray("tokens"))
            path == "/api/assignments/set_many" -> {
                val arr = body.optJSONArray("dates") ?: JSONArray()
                setMany(body.getInt("person_id"), (0 until arr.length()).map { arr.getString(it) }, body.getInt("shift_id"))
            }
            path == "/api/assignments/clear" -> clearMonth(body.getInt("person_id"), YearMonth.of(body.getInt("year"), body.getInt("month")))
            path == "/api/assignments/fill" -> fillMonth(body.getInt("person_id"), YearMonth.of(body.getInt("year"), body.getInt("month")))
            path == "/api/assignments" && method == "POST" -> createAssignment(body)
            parts.getOrNull(1) == "assignments" && id != null && method == "PUT" -> updateAssignment(id, body)
            parts.getOrNull(1) == "assignments" && id != null && method == "DELETE" -> {
                val row = asg.firstOrNull { it.id == id }
                asg.removeAll { it.id == id }
                if (row != null && groupOf(row) == "noche") dropDescansoAfterNight(row.personId, row.date)
            }
            path == "/api/manual-changes/toggle" -> (body.getInt("person_id") to body.getString("date")).let { if (!manual.remove(it)) manual += it }
            path == "/api/settings" -> body.keys().forEach { k ->
                if (k in ALLOWED_SETTINGS || Regex("^(pay_day|meeting_day)_\\d{4}-\\d{2}$").matches(k)) settings[k] = body.get(k).toString()
            }
            path == "/api/people" && method == "POST" -> createPerson(body)
            path == "/api/people/reorder" -> body.optJSONArray("ids")?.let { a ->
                for (i in 0 until a.length()) { val pid = a.getInt(i); people.replaceAll { p -> if (p.id == pid && p.pinned) p.copy(pinOrder = i + 1) else p } }
            }
            parts.getOrNull(1) == "people" && id != null && parts.getOrNull(3) == "pin" -> {
                val p = people.firstOrNull { it.id == id } ?: throw RuleError("Persona no encontrada")
                val nxt = (people.filter { it.pinned }.maxOfOrNull { it.pinOrder } ?: 0) + 1
                people[people.indexOf(p)] = if (p.pinned) p.copy(pinned = false, pinOrder = 0) else p.copy(pinned = true, pinOrder = nxt)
            }
            parts.getOrNull(1) == "people" && id != null && method == "PUT" -> updatePerson(id, body)
            parts.getOrNull(1) == "people" && id != null && method == "DELETE" -> {
                people.removeAll { it.id == id }; asg.removeAll { it.personId == id }; manual.removeAll { it.first == id }
            }
            path == "/api/shifts" && method == "POST" -> {
                val name = body.optString("name").trim().ifEmpty { throw RuleError("El nombre es obligatorio") }
                shifts += shiftFrom(newId(), body, name, (shifts.maxOfOrNull { it.sortOrder } ?: 0) + 1, "")
            }
            parts.getOrNull(1) == "shifts" && id != null && method == "PUT" -> {
                // solo el nombre: el resto del turno y sus asignaciones no cambian
                val s = shift(id) ?: throw RuleError("Turno no encontrado")
                val name = body.optString("name").trim().ifEmpty { throw RuleError("El nombre es obligatorio") }
                shifts[shifts.indexOf(s)] = s.copy(name = name)
            }
            parts.getOrNull(1) == "shifts" && id != null && method == "DELETE" ->
                throw RuleError("Los turnos no se pueden borrar: solo se puede cambiar su nombre")
            // cambios propios y saldo también sin conexión (la PC los vuelve a aplicar al sincronizar)
            path == "/api/swaps" && method == "POST" -> if (body.optBoolean("no_receiver")) createOwnAdjust(body) else createReceiverSwap(body)
            parts.getOrNull(1) == "swaps" && id != null && parts.getOrNull(3) == "approve" -> {
                val sw = swaps.firstOrNull { it.optInt("id") == id && it.optString("status") == "pendiente" }
                    ?: throw RuleError("Cambio no encontrado o ya procesado")
                if (sw.optInt("person_a") == sw.optInt("person_b")) throw RuleError("Este cambio no tiene receptor y no se aprueba manualmente")
                applySwapExchange(sw, exception = body.optBoolean("exception") || body.optInt("exception") == 1, lenient = false)
            }
            parts.getOrNull(1) == "swaps" && id != null && method == "DELETE" -> deleteSwap(id)
            parts.getOrNull(1) == "swaps" && id != null && parts.getOrNull(3) == "reject" -> {
                val sw = swaps.firstOrNull { it.optInt("id") == id && it.optString("status") == "pendiente" }
                    ?: throw RuleError("Cambio no encontrado o ya procesado")
                sw.put("status", "rechazado")
            }
            path == "/api/balance" && method == "POST" -> createBalance(body)
            parts.getOrNull(1) == "balance" && id != null && method == "DELETE" -> {
                val b = balance.firstOrNull { it.id == id } ?: throw RuleError("Anotación no encontrada")
                if (b.swapId != null) throw RuleError("Esta anotación viene de un cambio: borra el cambio en Cambios")
                balance.remove(b)
            }
            else -> throw RuleError("Esta acción necesita conexión con la PC")
        }
    }

    private fun shiftFrom(id: Int, b: JSONObject, name: String, order: Int, group: String) = Shift(
        id = id, name = name, abbr = b.optString("abbr").trim().take(2).ifEmpty { name.take(1).uppercase() },
        color = ShifterState.parseColor(b.optString("color", "#888888"), 0xFF888888),
        start = b.optString("start_time").takeIf { !b.isNull("start_time") && it.isNotEmpty() },
        end = b.optString("end_time").takeIf { !b.isNull("end_time") && it.isNotEmpty() },
        isOff = b.optBoolean("is_off"), group = group, sortOrder = order,
    )

    private fun profileFrom(b: JSONObject, old: Map<String, String>) =
        ShifterState.PROFILE_FIELDS.associateWith { f -> if (b.has(f)) b.optString(f).trim().take(if (f == "notes") 1000 else 120) else old[f].orEmpty() }

    /** La paleta de la PC (routes.py PERSON_COLORS), para dar color a quien llega sin uno. */
    private val PERSON_COLORS = listOf(
        "#4da3ff", "#f472b6", "#34d399", "#fbbf24", "#a78bfa", "#f87171", "#2dd4bf", "#fb923c",
    )

    /** Sin color en la petición: el primero de la paleta que no tenga nadie (igual que la PC). */
    private fun colorLibre(): String {
        val usados = people.map { "#%06x".format(it.color and 0xFFFFFF) }.toSet()
        return PERSON_COLORS.firstOrNull { it !in usados } ?: PERSON_COLORS[usados.size % PERSON_COLORS.size]
    }

    private fun createPerson(b: JSONObject) {
        val name = b.optString("name").trim().ifEmpty { throw RuleError("El nombre es obligatorio") }
        val primary = b.optBoolean("is_primary")
        if (primary) people.replaceAll { it.copy(isPrimary = false) }
        val color = b.optString("color").trim().ifEmpty { colorLibre() }
        val p = Person(newId(), name, b.optString("nick").trim().take(24), b.optString("emoji").trim().take(8),
            ShifterState.parseColor(color, 0xFF4DA3FF), primary, false, 0, profileFrom(b, emptyMap()))
        people += p
        val aid = firstShift("asueto")?.id
        if (aid != null) asg.filter { groupOf(it) == "asueto" }.map { it.date }.distinct().forEach { insert(p.id, it, aid) }
    }

    private fun updatePerson(id: Int, b: JSONObject) {
        val name = b.optString("name").trim().ifEmpty { throw RuleError("El nombre es obligatorio") }
        val old = people.firstOrNull { it.id == id } ?: throw RuleError("Persona no encontrada")
        val primary = b.optBoolean("is_primary")
        if (primary) people.replaceAll { it.copy(isPrimary = false) }
        people[people.indexOfFirst { it.id == id }] = old.copy(
            name = name, nick = b.optString("nick").trim().take(24), emoji = b.optString("emoji").trim().take(8),
            color = b.optString("color").trim().let { if (it.isEmpty()) old.color else ShifterState.parseColor(it, old.color) },
            isPrimary = primary,
            profile = profileFrom(b, old.profile),
        )
    }

    private fun set(pid: Int, date: String, shiftId: Int?, kind: String = "INST") {
        if (shiftId == null) {
            val hadNight = on(pid, date).any { groupOf(it) == "noche" }
            asg.removeAll { it.personId == pid && it.date == date }
            if (hadNight) dropDescansoAfterNight(pid, date)
            return
        }
        val s = shift(shiftId) ?: throw RuleError("Turno no encontrado")
        val existing = on(pid, date)
        if (s.group in setOf("asueto", "incapacidad", "permiso")) {
            val marker = existing.firstOrNull { groupOf(it) == s.group }
            if (marker != null) {
                if (s.group == "asueto") asuetoGlobal(date, false) else asg.remove(marker)
                return
            }
            if (s.group == "asueto") asuetoGlobal(date, true, kind) else insert(pid, date, shiftId)
            return
        }
        val plain = existing.filter { groupOf(it) !in setOf("asueto", "incapacidad", "permiso") }
        plain.firstOrNull { it.shiftId == shiftId }?.let {
            asg.remove(it)
            if (s.group == "noche") dropDescansoAfterNight(pid, date)
            return
        }
        if (s.isOff) {
            if (s.group !in setOf("vacacion", "notrabajado", "permiso", "promocion") && offRun(pid, date)) throw RuleError("No puede haber 5 libres seguidos (incluye descanso)")
            val hadNight = existing.any { groupOf(it) == "noche" }
            asg.removeAll { it.personId == pid && it.date == date && groupOf(it) != "asueto" }
            insert(pid, date, shiftId)
            if (hadNight) dropDescansoAfterNight(pid, date)
            return
        }
        val others = plain.filter { !offOf(it) }
        if (others.size >= 2) throw RuleError("Máximo 2 turnos por día")
        if (others.isNotEmpty() && setOf(groupOf(others[0]), s.group).containsAll(setOf("tarde", "noche"))) throw RuleError("Tarde y Noche no se pueden combinar")
        nightDayConflict(pid, date, s.group)?.let { throw RuleError(it) }
        asg.removeAll { it.personId == pid && it.date == date && offOf(it) && groupOf(it) !in setOf("asueto", "incapacidad") }
        insert(pid, date, shiftId, if (s.group == "tarde") "REL" else "")
        descansoAfterNight(pid, date, s.group)
    }

    /** ¿Ese día de esa persona entra en algún cambio (pendiente o aplicado)? */
    private fun inSwap(pid: Int, date: String): Boolean = swaps.any { sw ->
        if (sw.optInt("person_a") != pid && sw.optInt("person_b") != pid) return@any false
        fun hasDate(key: String): Boolean {
            val arr = sw.optJSONArray(key) ?: return false
            return (0 until arr.length()).any { arr.optJSONObject(it)?.optString("date") == date }
        }
        // sin mirar de quién es la fila: al aplicar el cambio el turno que se dio pasa a la otra
        // persona, así que el día de quien lo dio solo se reconoce por la fecha
        fun hasId(key: String): Boolean {
            val arr = sw.optJSONArray(key) ?: return false
            return (0 until arr.length()).any { i -> asg.any { it.id == arr.optInt(i) && it.date == date } }
        }
        hasDate("targets") || hasDate("prev") || hasId("ids_a") || hasId("ids_b")
    }

    private fun setTask(pid: Int, date: String, raw: String) {
        var task = raw.trim().uppercase()
        val group = taskGroup(task) ?: throw RuleError("Asignación desconocida")
        task = weekendFg(task, date, pid)
        val rows = on(pid, date)
        val work = rows.filter { !offOf(it) && groupOf(it) !in setOf("asueto", "incapacidad", "permiso") }
        if (work.isEmpty()) {
            // en un día de un cambio la asignación solo dice de qué iba: no devuelve el turno que se dio
            if (inSwap(pid, date)) {
                val host = rows.firstOrNull() ?: throw RuleError("Ese día no tiene turno: pon primero el turno y luego la asignación")
                asg[asg.indexOf(host)] = host.copy(task = if (host.task.trim().uppercase() == task) "" else task)
                return
            }
            // día vacío normal: la letra pinta el turno de su grupo, como siempre
            val sr = firstShift(group, off = false) ?: throw RuleError("No hay turno de ${groupNames[group]} configurado")
            nightDayConflict(pid, date, group)?.let { throw RuleError(it) }
            rows.filter { offOf(it) && groupOf(it) in setOf("libre", "descanso") }.forEach { asg.remove(it) }
            insert(pid, date, sr.id, task)
            descansoAfterNight(pid, date, group)
            return
        }
        val match = work.firstOrNull { groupOf(it) == group }
        if (match == null) {
            // en un día de un cambio la letra es solo una nota de qué iba el turno: se escribe en el
            // turno que quedó y no se añade otro (si no, una A sobre la Tarde dejaba el día «A/REL»)
            if (inSwap(pid, date)) {
                val host = work.last()
                asg[asg.indexOf(host)] = host.copy(task = if (host.task.trim().uppercase() == task) "" else task)
                return
            }
            // Asignación de otro turno (p. ej. REL en una Mañana): se añade ese turno y el día queda Mañana/Tarde
            if (work.size >= 2) throw RuleError("Máximo 2 turnos por día")
            if (setOf(groupOf(work[0]), group) == setOf("tarde", "noche")) throw RuleError("Tarde y Noche no se pueden combinar")
            nightDayConflict(pid, date, group)?.let { throw RuleError(it) }
            val sr = firstShift(group, off = false) ?: throw RuleError("No hay turno de ${groupNames[group]} configurado")
            insert(pid, date, sr.id, task)
            descansoAfterNight(pid, date, group)
            return
        }
        if (match.task.trim().uppercase() == task) {
            // es el turno que acompaña (se añadió después, p. ej. la Tarde del REL): se quita entero
            if (work.size > 1 && match != work[0]) {
                asg.remove(match)
                if (groupOf(match) == "noche") dropDescansoAfterNight(pid, date)
            } else {
                asg[asg.indexOf(match)] = match.copy(task = "")
            }
            return
        }
        asg[asg.indexOf(match)] = match.copy(task = task)
    }

    private fun toggleLead(pid: Int, date: String, group: String?) {
        val work = on(pid, date).filter { !offOf(it) && groupOf(it) !in setOf("asueto", "incapacidad", "permiso") }
        if (work.isEmpty()) throw RuleError("No hay turno de trabajo ese día")
        val t = if (group != null) work.firstOrNull { groupOf(it) == group } ?: throw RuleError("No hay turno de ${groupNames[group] ?: group} ese día")
        else if (work.size > 1) throw RuleError("Ese día tiene 2 turnos: selecciona una asignación (A/REL/I…) para indicar en cuál") else work[0]
        asg[asg.indexOf(t)] = t.copy(isLead = !t.isLead)
    }

    private fun createAssignment(b: JSONObject) {
        val pid = b.getInt("person_id"); val date = b.getString("date")
        if (people.none { it.id == pid }) throw RuleError("Persona no encontrada")
        val s = shift(b.getInt("shift_id")) ?: throw RuleError("Turno no encontrado")
        nightDayConflict(pid, date, s.group)?.let { throw RuleError(it) }
        // mismas reglas que al pintar (routes.create_assignment): sin repetir, máximo 2 turnos, sin Tarde + Noche
        val sameDay = on(pid, date)
        if (sameDay.any { it.shiftId == s.id }) throw RuleError("Ya tiene ese turno ese día")
        if (!s.isOff && s.group !in markers) {
            val work = sameDay.filter { !offOf(it) && groupOf(it) !in markers }
            if (work.size >= 2) throw RuleError("Máximo 2 turnos por día")
            if (work.isNotEmpty() && setOf(groupOf(work[0]), s.group) == setOf("tarde", "noche")) throw RuleError("Tarde y Noche no se pueden combinar")
        }
        val a = insert(pid, date, s.id, b.optString("task").trim(), b.optString("custom_start").takeIf { !b.isNull("custom_start") && it.isNotEmpty() },
            b.optString("custom_end").takeIf { !b.isNull("custom_end") && it.isNotEmpty() })
        if (s.group in setOf("mañana", "tarde", "noche")) asg.removeAll { it !== a && it.personId == pid && it.date == date && groupOf(it) == "descanso" }
        descansoAfterNight(pid, date, s.group)
    }

    private fun updateAssignment(id: Int, b: JSONObject) {
        val row = asg.firstOrNull { it.id == id } ?: throw RuleError("Asignación no encontrada")
        val sid = if (b.has("shift_id")) b.getInt("shift_id") else row.shiftId
        val s = shift(sid) ?: throw RuleError("Turno no encontrado")
        nightDayConflict(row.personId, row.date, s.group)?.let { throw RuleError(it) }
        fun opt(k: String, old: String?) = if (b.has(k)) b.optString(k).takeIf { !b.isNull(k) && it.isNotEmpty() } else old
        val updated = row.copy(
            shiftId = sid, task = weekendFg((if (b.has("task")) b.optString("task") else row.task).trim().uppercase(), row.date, row.personId),
            customStart = opt("custom_start", row.customStart), customEnd = opt("custom_end", row.customEnd), isLead = b.optBoolean("is_lead"),
        )
        asg[asg.indexOf(row)] = updated
        if (sid != row.shiftId) descansoAfterNight(row.personId, row.date, s.group)
    }

    /**
     * Pone ese turno en varios días de una vez: los huecos grandes de un mes (una vacación, un «no
     * trabajado»…). Va en una sola operación a propósito: día por día eran treinta copias del plan
     * entero y la app se quedaba sin memoria.
     */
    private fun setMany(pid: Int, dates: List<String>, shiftId: Int) {
        val s = shift(shiftId) ?: throw RuleError("Turno no encontrado")
        for (d in dates) {
            // el asueto, la incapacidad y el permiso se quedan y lo nuevo va encima; lo demás se
            // sustituye (y si se repite lo mismo, no se duplica)
            asg.removeAll { it.personId == pid && it.date == d && (groupOf(it) !in markers || groupOf(it) == s.group) }
            insert(pid, d, s.id, if (s.group == "tarde") "REL" else "")
            descansoAfterNight(pid, d, s.group)
        }
    }

    private fun sequence(pid: Int, start: String, tokens: JSONArray) {
        val d0 = LocalDate.parse(start)
        val last = YearMonth.from(d0).lengthOfMonth()
        val byAbbr = shifts.filter { it.abbr.isNotEmpty() }.associateBy { it.abbr.uppercase() }
        val did = descansoId()
        var cursor = d0.dayOfMonth
        var prevGroup: String? = null
        fun day(n: Int) = d0.withDayOfMonth(n).toString()
        fun clear(date: String) = asg.removeAll { it.personId == pid && it.date == date && groupOf(it) !in setOf("asueto", "incapacidad", "permiso") }
        fun place(date: String, sid: Int, group: String, off: Boolean) {
            clear(date)
            if (off && offRun(pid, date)) throw RuleError("$date: no puede haber 5 libres seguidos")
            nightDayConflict(pid, date, group)?.let { throw RuleError("$date: $it") }
            insert(pid, date, sid, if (group == "tarde") "REL" else "")
        }
        for (i in 0 until tokens.length()) {
            val token = tokens.getString(i).trim().uppercase()
            if (token.isEmpty()) continue
            if (cursor > last) break
            val s = byAbbr[token]
            if (prevGroup == "noche" && s?.group != "descanso") {
                place(day(cursor), did, "descanso", true)
                cursor++
            }
            if (cursor > last) break
            val target = day(cursor)
            if (s != null) {
                if (s.group == "asueto") { asuetoGlobal(target, true); cursor++; prevGroup = null; continue }
                place(target, s.id, s.group, s.isOff)
                prevGroup = s.group
            } else {
                clear(target)
                prevGroup = null
            }
            cursor++
        }
        if (prevGroup == "noche") descansoAfterNight(pid, d0.withDayOfMonth(cursor - 1).toString(), "noche")
    }

    private fun taskSequence(pid: Int, start: String, tokens: JSONArray) {
        val d0 = LocalDate.parse(start)
        val last = YearMonth.from(d0).lengthOfMonth()
        var di = 0
        for (i in 0 until tokens.length()) {
            val token = tokens.getString(i).trim().uppercase()
            if (token.isEmpty()) continue
            val group = taskGroup(token) ?: throw RuleError("Asignación desconocida: $token")
            var done = false
            while (d0.dayOfMonth + di <= last) {
                val target = d0.withDayOfMonth(d0.dayOfMonth + di).toString()
                di++
                val work = on(pid, target).filter { !offOf(it) && groupOf(it) !in setOf("asueto", "incapacidad", "permiso") }
                if (work.isEmpty()) continue
                val m = work.firstOrNull { groupOf(it) == group }
                    ?: throw RuleError("$token ($target): la asignación es de ${groupNames[group]}, pero ese día es ${work.map { groupNames[groupOf(it)] ?: "otro" }.toSet().joinToString(", ")}")
                asg[asg.indexOf(m)] = m.copy(task = weekendFg(token, target, pid))
                done = true
                break
            }
            if (!done) throw RuleError("$token: no hay más turnos que rellenar este mes")
        }
    }

    // --- cambios propios («Solo yo») y saldo: lo mismo que create_swap / delete_swap / balance de routes.py ---

    private val markers = setOf("asueto", "incapacidad", "permiso")

    /** Días en los que la persona no está en esta área: no son horas ni cuentan como contrato. */
    private val SIN_CONTRATO = setOf("notrabajado", "promocion")

    /** Minutos de trabajo de un turno con su horario normal (0 si es libre, descanso, asueto, NT…). */
    private fun workMinutes(shiftId: Int): Int {
        val s = shift(shiftId) ?: return 0
        if (s.isOff || s.group in markers || s.group in SIN_CONTRATO) return 0
        return durationMinutes(s.start, s.end)
    }

    private fun shiftItem(date: String, s: Shift) = JSONObject()
        .put("date", date).put("shift_id", s.id).put("shift_group", s.group).put("name", s.name)
        .put("abbr", s.abbr).put("color", "#%06x".format(s.color and 0xFFFFFF))

    private fun JSONArray?.list(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun createOwnAdjust(b: JSONObject) {
        if (!b.optBoolean("no_receiver")) throw RuleError("Los cambios con otra persona necesitan la PC")
        val pid = b.optInt("person_a").takeIf { it != 0 } ?: throw RuleError("Datos incompletos para el cambio")
        var reason = b.optString("reason").trim().take(300)
        val entries = b.optJSONArray("entries").list().filter { it.optString("date").isNotEmpty() && it.optInt("shift_id") != 0 }
        if (entries.isEmpty()) throw RuleError("Datos incompletos para el cambio")
        val rows = entries.map { e ->
            val s = shift(e.optInt("shift_id")) ?: throw RuleError("Turno no encontrado")
            if (s.group in markers || s.group in SIN_CONTRATO) throw RuleError("No se puede usar ${s.name} en la excepción")
            e.optString("date") to s
        }
        val dates = rows.map { it.first }
        val isPast = dates.any { it < hoy() }
        if (isPast && !b.optBoolean("allow_past")) throw RuleError("No se pueden usar días pasados")
        if (java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(dates.min()), LocalDate.parse(dates.max())) > SWAP_SPAN_DAYS) {
            throw RuleError("Los turnos del cambio deben estar dentro de $SWAP_SPAN_DAYS días")
        }

        val prev = mutableListOf<JSONObject>()
        fun capture(day: String) = on(pid, day).filter { groupOf(it) !in markers }.forEach { a ->
            val s = shift(a.shiftId) ?: return@forEach
            val mins = if (s.isOff || s.group in SIN_CONTRATO) 0 else durationMinutes(a.customStart ?: s.start, a.customEnd ?: s.end)
            prev += shiftItem(day, s).put("minutes", mins) // horas reales (respeta un horario escrito a mano)
        }
        val targets = mutableListOf<JSONObject>()
        val newIds = mutableListOf<Int>()
        val affected = dates.toSet()
        for ((day, s) in rows) {
            capture(day)
            // la letra de ese día dice de qué iba el turno: se conserva al cambiarlo, no se pierde
            val antes = on(pid, day).filter { groupOf(it) !in markers }.map { it.task.trim() }.firstOrNull { it.isNotEmpty() }
            asg.removeAll { it.personId == pid && it.date == day && groupOf(it) !in markers }
            newIds += insert(pid, day, s.id, antes ?: if (s.group == "tarde") "REL" else "").id
            targets += shiftItem(day, s)
        }
        for ((day, s) in rows) {
            if (s.group != "noche") continue
            val nxt = next(day)
            if (nxt in affected) continue
            capture(nxt)
            val did = descansoId()
            asg.removeAll { it.personId == pid && it.date == nxt && groupOf(it) !in markers }
            newIds += insert(pid, nxt, did).id
            targets += shiftItem(nxt, shift(did)!!)
        }

        // ajustes propios anteriores sobre estos días: se funden en este (el saldo no cuenta dos veces)
        val newDates = targets.map { it.optString("date") }.toMutableSet()
        val reasons = mutableListOf<String>()
        for (old in swaps.filter { it.optInt("person_a") == pid && it.optInt("person_b") == pid }.sortedBy { it.optInt("id") }) {
            val oT = old.optJSONArray("targets").list()
            val oP = old.optJSONArray("prev").list()
            val oDates = (oT + oP).map { it.optString("date") }.filter { it.isNotEmpty() }.toSet()
            if ((oDates intersect newDates).isEmpty()) continue
            prev.removeAll { it.optString("date") in oDates }
            prev += oP
            val before = newDates.toSet()
            targets += oT.filter { it.optString("date") !in before }
            old.optJSONArray("ids_a").let { a -> if (a != null) for (i in 0 until a.length()) newIds += a.optInt(i) }
            newDates += oDates
            old.optString("reason").takeIf { it.isNotEmpty() }?.let { reasons += it }
            swaps.remove(old)
            balance.removeAll { it.swapId == old.optInt("id") }
        }
        if (reasons.isNotEmpty()) reason = (reasons + listOfNotNull(reason.ifEmpty { null })).joinToString("; ").take(300)

        // otros cambios de esta persona que tocan estos días se anulan (como en la PC)
        val myDates = dates.toSet()
        swaps.filter { (it.optInt("person_a") == pid || it.optInt("person_b") == pid) }.filter { sw ->
            val d = sw.optJSONObject("details")
            val ds = (d?.optJSONArray("a").list() + d?.optJSONArray("b").list() + sw.optJSONArray("targets").list()).map { it.optString("date") }
            ds.any { it in myDates }
        }.forEach { sw -> swaps.remove(sw); balance.removeAll { it.swapId == sw.optInt("id") } }

        val minutes = targets.sumOf { workMinutes(it.optInt("shift_id")) } -
            prev.sumOf { if (it.has("minutes")) it.optInt("minutes") else workMinutes(it.optInt("shift_id")) }
        val swapId = newId()
        val note = (if (isPast) "Registro: cambio ocurrido en el pasado · " else "") + "Ajuste propio (sin otra persona)"
        val name = people.firstOrNull { it.id == pid }?.name.orEmpty()
        swaps += JSONObject()
            .put("id", swapId).put("person_a", pid).put("person_b", pid)
            .put("ids_a", JSONArray(newIds)).put("ids_b", JSONArray())
            .put("status", "aprobado").put("exception", 1).put("note", note).put("option", "")
            .put("created_at", java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
            .put("targets", JSONArray(targets)).put("prev", JSONArray(prev))
            .put("reason", reason).put("minutes", minutes).put("name_a", name).put("name_b", name)
            .put("details", JSONObject().put("a", JSONArray()).put("b", JSONArray()))
        if (minutes != 0) {
            fun short(d: String) = "${d.substring(8).toInt()}/${d.substring(5, 7).toInt()}"
            val before = prev.groupBy({ it.optString("date") }, { it.optString("abbr").ifEmpty { "?" } })
            val detail = targets.sortedBy { it.optString("date") }.joinToString(" · ") { t ->
                "${short(t.optString("date"))} ${before[t.optString("date")]?.joinToString("/") ?: "—"}→${t.optString("abbr").ifEmpty { "?" }}"
            }
            balance += BalanceEntry(newId(), pid, dates.min(), minutes, if (reason.isNotEmpty()) "$reason ($detail)" else detail, swapId)
        }
    }

    // --- cambios con otra persona (create_swap / apply_swap_exchange de routes.py) ---

    private fun exchange() = Exchange(asg.toList(), ::shift, people.associate { it.id to it.name })
    private fun ints(o: JSONObject?, k: String): List<Int> = o?.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
    private fun itemJson(r: XRow) = JSONObject()
        .put("id", r.id).put("date", r.date).put("shift_id", r.shiftId).put("shift_name", r.name).put("abbr", r.abbr)
        .put("color", "#%06x".format(r.color and 0xFFFFFF)).put("shift_group", r.group).put("is_off", if (r.isOff) 1 else 0)

    private fun createReceiverSwap(b: JSONObject) {
        val pa = b.optInt("person_a"); val pb = b.optInt("person_b")
        val idsA = ints(b, "ids_a"); val idsB = ints(b, "ids_b")
        val allowPast = b.optBoolean("allow_past"); val force = b.optBoolean("force")
        val option = if (b.has("option") && !b.isNull("option")) b.optString("option") else null
        if (pa == 0 || pb == 0 || pa == pb || idsA.isEmpty() || idsB.isEmpty()) throw RuleError("Datos incompletos para el cambio")
        if ((idsA.size > 2 || idsB.size > 2) && !force) throw RuleError("Máximo 2 turnos por lado")
        val x = exchange()
        val (rowsA, errA) = x.fetch(idsA, pa); if (errA != null) throw RuleError(errA)
        val (rowsB, errB) = x.fetch(idsB, pb); if (errB != null) throw RuleError(errB)
        val all = rowsA!! + rowsB!!
        val isPast = all.any { it.date < hoy() }
        if (isPast && !allowPast) throw RuleError("No se pueden usar días pasados")
        if (java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(all.minOf { it.date }), LocalDate.parse(all.maxOf { it.date })) > SWAP_SPAN_DAYS) {
            throw RuleError("Los turnos del cambio deben estar dentro de $SWAP_SPAN_DAYS días")
        }
        if ((rowsA.sumOf { it.minutes } > 16 * 60 || rowsB.sumOf { it.minutes } > 16 * 60) && !force) throw RuleError("Máximo 16h de turnos por lado")
        val v = x.validate(pa, pb, rowsA, rowsB, option, lenient = allowPast || force)
        if (!v.ok) throw RuleError(v.error!!)
        val chosen = v.resolved ?: v.candidates[0]
        val monthKey = YearMonth.now().toString()
        val count = swaps.count {
            it.optInt("person_a") == pa && it.optInt("person_a") != it.optInt("person_b") &&
                it.optString("status") in setOf("pendiente", "aprobado") && it.optString("created_at").take(7) == monthKey &&
                !it.optString("note").startsWith("Registro: cambio ocurrido en el pasado")
        }
        var exception = if (count >= 2 || force) 1 else 0
        var note = chosen.note.orEmpty()
        if (isPast) { note = "Registro: cambio ocurrido en el pasado" + if (note.isNotEmpty()) " · $note" else ""; exception = 0 }
        val sw = JSONObject()
            .put("id", newId()).put("person_a", pa).put("person_b", pb)
            .put("ids_a", JSONArray(chosen.idsA)).put("ids_b", JSONArray(chosen.idsB))
            .put("status", "pendiente").put("exception", exception).put("note", note).put("option", chosen.option.orEmpty())
            .put("created_at", java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
            .put("targets", JSONArray()).put("prev", JSONArray())
            .put("reason", b.optString("reason").trim().take(300)).put("minutes", 0)
            .put("name_a", people.firstOrNull { it.id == pa }?.name.orEmpty()).put("name_b", people.firstOrNull { it.id == pb }?.name.orEmpty())
            .put("details", JSONObject()
                .put("a", JSONArray(rowsA.filter { it.id in chosen.idsA }.sortedBy { it.date }.map(::itemJson)))
                .put("b", JSONArray(rowsB.filter { it.id in chosen.idsB }.sortedBy { it.date }.map(::itemJson))))
        swaps += sw
        if (isPast) applySwapExchange(sw, exception = false, lenient = true) // registro de un cambio que ya ocurrió
    }

    /** apply_swap_exchange: intercambia las asignaciones, deriva Descanso/Libre y aprueba. */
    private fun applySwapExchange(sw: JSONObject, exception: Boolean, lenient: Boolean) {
        val pa = sw.optInt("person_a"); val pb = sw.optInt("person_b")
        val idsA = ints(sw, "ids_a"); val idsB = ints(sw, "ids_b")
        val x = exchange()
        val (rowsA, errA) = x.fetch(idsA, pa); if (errA != null) throw RuleError(errA)
        val (rowsB, errB) = x.fetch(idsB, pb); if (errB != null) throw RuleError(errB)
        val v = x.validate(pa, pb, rowsA!!, rowsB!!, null, lenient)
        if (!v.ok) throw RuleError("El cambio ya no es válido: ${v.error}")
        val chosen = v.resolved ?: v.candidates[0]
        if (chosen.idsA.toSet() != idsA.toSet() || chosen.idsB.toSet() != idsB.toSet()) throw RuleError("El cambio ya no es válido: la resolución no coincide")
        asg.replaceAll { a -> when (a.id) { in idsA -> a.copy(personId = pb); in idsB -> a.copy(personId = pa); else -> a } }
        val libre = firstShift("libre")?.id
        val offIds = shifts.filter { it.group in setOf("libre", "descanso") }.map { it.id }.toSet()
        val receiveA = rowsB.map { it.date }.toSet(); val receiveB = rowsA.map { it.date }.toSet()
        receiveA.forEach { d -> asg.removeAll { it.personId == pa && it.date == d && it.shiftId in offIds } }
        receiveB.forEach { d -> asg.removeAll { it.personId == pb && it.date == d && it.shiftId in offIds } }
        fun hasWork(pid: Int, day: String) = on(pid, day).any { !offOf(it) && groupOf(it) !in setOf("asueto", "incapacidad") }
        fun giverFix(pid: Int, rows: List<XRow>, receive: Set<String>) {
            if (libre == null) return
            for (r in rows) {
                if (r.date !in receive && !hasWork(pid, r.date)) insert(pid, r.date, libre)
                if (r.group == "noche") {
                    val nx = next(r.date)
                    if (hasWork(pid, nx)) asg.removeAll { it.personId == pid && it.date == nx && groupOf(it) == "descanso" }
                    else asg.replaceAll { if (it.personId == pid && it.date == nx && groupOf(it) == "descanso") it.copy(shiftId = libre) else it }
                }
            }
        }
        giverFix(pa, rowsA, receiveA)
        giverFix(pb, rowsB, receiveB)
        val did = descansoId()
        fun receiverFix(pid: Int, rows: List<XRow>) = rows.filter { it.group == "noche" }.forEach { r ->
            val nx = next(r.date)
            asg.replaceAll { if (it.personId == pid && it.date == nx && groupOf(it) == "libre") it.copy(shiftId = did) else it }
            ensureDescanso(pid, nx, did)
        }
        receiverFix(pb, rowsA)
        receiverFix(pa, rowsB)
        sw.put("status", "aprobado")
        if (exception) sw.put("exception", 1)
    }

    private fun deleteSwap(id: Int) {
        val sw = swaps.firstOrNull { it.optInt("id") == id } ?: return
        val a = sw.optInt("person_a"); val b = sw.optInt("person_b")
        if (a == b) undoOwnAdjust(sw) else if (sw.optString("status") == "aprobado") undoReceiverSwap(sw)
        swaps.remove(sw)
        balance.removeAll { it.swapId == id }
    }

    /** Los días del ajuste vuelven a lo de antes, salvo los que se cambiaron a mano después. */
    private fun undoOwnAdjust(sw: JSONObject) {
        val pid = sw.optInt("person_a")
        val targets = sw.optJSONArray("targets").list()
        val prev = sw.optJSONArray("prev").list()
        for (day in targets.map { it.optString("date") }.filter { it.isNotEmpty() }.toSet()) {
            val now = on(pid, day).filter { groupOf(it) !in markers }.map { it.shiftId }.toSet()
            if (now != targets.filter { it.optString("date") == day }.map { it.optInt("shift_id") }.toSet()) continue
            asg.removeAll { it.personId == pid && it.date == day && groupOf(it) !in markers }
            prev.filter { it.optString("date") == day }.forEach { p ->
                val s = shift(p.optInt("shift_id")) ?: return@forEach
                insert(pid, day, s.id, if (s.group == "tarde") "REL" else "")
            }
        }
    }

    /** undo_swap_changes de la PC: los turnos vuelven a sus dueños y se re-derivan Descanso/Libre. */
    private fun undoReceiverSwap(sw: JSONObject) {
        val pa = sw.optInt("person_a"); val pb = sw.optInt("person_b")
        fun ids(k: String) = sw.optJSONArray(k).let { a -> if (a == null) emptyList() else (0 until a.length()).map { a.optInt(it) } }
        val idsA = ids("ids_a"); val idsB = ids("ids_b")
        val libre = firstShift("libre")?.id
        val did = descansoId()
        fun hasWork(pid: Int, day: String) = on(pid, day).any { !offOf(it) && groupOf(it) !in setOf("asueto", "incapacidad") }
        val rows = asg.filter { it.id in idsA || it.id in idsB }
        for (r in rows) {
            val owner = if (r.id in idsA) pa else pb
            asg[asg.indexOf(r)] = r.copy(personId = owner)
        }
        for (r in asg.filter { it.id in idsA || it.id in idsB }) {
            if (libre != null && hasWork(r.personId, r.date)) asg.removeAll { it.personId == r.personId && it.date == r.date && groupOf(it) == "libre" }
        }
        for (r in asg.filter { it.id in idsA || it.id in idsB }) {
            if (groupOf(r) != "noche") continue
            val owner = r.personId
            val receiver = if (owner == pa) pb else pa
            val nxt = next(r.date)
            ensureDescanso(owner, nxt, did)
            val off = on(receiver, nxt).firstOrNull { groupOf(it) == "descanso" } ?: continue
            if (libre != null && !hasWork(receiver, nxt)) asg[asg.indexOf(off)] = off.copy(shiftId = libre) else asg.remove(off)
        }
    }

    private fun createBalance(b: JSONObject) {
        val pid = b.optInt("person_id")
        val day = b.optString("date")
        val minutes = b.optDouble("minutes", 0.0).let { if (it.isNaN()) 0 else Math.round(it).toInt() }
        val reason = b.optString("reason").trim().take(300)
        if (pid == 0 || !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(day) || minutes == 0) throw RuleError("Indica persona, fecha y horas (distintas de 0)")
        if (people.none { it.id == pid }) throw RuleError("Persona no encontrada")
        balance += BalanceEntry(newId(), pid, day, minutes, reason, null)
    }

    private val workGroups = setOf("mañana", "tarde", "noche")

    /** Extiende No trabajado / Permiso día a día; se detiene en otra marca igual o en un turno de trabajo. */
    private fun extendMarkerRun(pid: Int, ym: YearMonth, endEx: LocalDate, group: String) {
        val marker = firstShift(group) ?: return
        val marks = asg.filter { it.personId == pid && inMonth(it.date, ym) && it.shiftId == marker.id }
            .map { it.date }.distinct().sorted()
        val closing = mutableSetOf<String>()
        for (mark in marks) {
            if (mark in closing) continue // esta marca cerró la racha anterior: no empieza otra
            var day = LocalDate.parse(mark).plusDays(1)
            while (day.isBefore(endEx)) {
                val ds = day.toString()
                val other = on(pid, ds)
                if (other.any { groupOf(it) == group }) { closing += ds; break }
                if (other.any { groupOf(it) in workGroups }) break
                if (other.any { groupOf(it) !in setOf("libre", "asueto") }) { day = day.plusDays(1); continue }
                val libre = other.firstOrNull { groupOf(it) == "libre" }
                if (libre != null) asg[asg.indexOf(libre)] = libre.copy(shiftId = marker.id) else insert(pid, ds, marker.id)
                day = day.plusDays(1)
            }
        }
    }

    private fun inMonth(date: String, ym: YearMonth) = date.startsWith(ym.toString())

    private fun clearMonth(pid: Int, ym: YearMonth) =
        asg.removeAll { it.personId == pid && inMonth(it.date, ym) && groupOf(it) != "asueto" }

    private fun fillMonth(pid: Int, ym: YearMonth) {
        if (people.none { it.id == pid }) throw RuleError("Persona no encontrada")
        val libre = firstShift("libre") ?: throw RuleError("No existe un turno Libre")
        val did = descansoId()
        val endEx = ym.plusMonths(1).atDay(1)
        // permisos: se extienden a los días vacíos siguientes hasta un turno de trabajo u otro permiso
        firstShift("permiso")?.let { perm ->
            val pDates = asg.filter { it.personId == pid && inMonth(it.date, ym) && it.shiftId == perm.id }.map { it.date }.toSet()
            val workDates = asg.filter { it.personId == pid && inMonth(it.date, ym) && groupOf(it) in setOf("mañana", "tarde", "noche") }.map { it.date }.toSet()
            for (pd in pDates.sorted()) {
                var day = LocalDate.parse(pd).plusDays(1)
                val max = minOf(LocalDate.parse(pd).plusDays(20), endEx.minusDays(1))
                while (!day.isAfter(max)) {
                    val ds = day.toString()
                    if (ds in pDates || ds in workDates) break
                    if (on(pid, ds).isEmpty()) insert(pid, ds, perm.id)
                    day = day.plusDays(1)
                }
            }
        }
        for (d in 1..ym.lengthOfMonth()) {
            val date = ym.atDay(d).toString()
            if (on(pid, date).isEmpty() && !offRun(pid, date)) insert(pid, date, libre.id)
        }
        fun fillDescanso(date: String) {
            val l = on(pid, date).firstOrNull { it.shiftId == libre.id }
            if (l != null) { asg[asg.indexOf(l)] = l.copy(shiftId = did); return }
            descansoOnAsueto(pid, date, did)
        }
        asg.filter { it.personId == pid && inMonth(it.date, ym) && groupOf(it) == "noche" }.map { it.date }.forEach { nd ->
            val n = next(nd)
            if (inMonth(n, ym)) fillDescanso(n)
        }
        val lastDay = ym.atEndOfMonth().toString()
        if (on(pid, lastDay).any { groupOf(it) == "noche" }) fillDescanso(next(lastDay))
        if (on(pid, prev(ym.atDay(1).toString())).any { groupOf(it) == "noche" }) fillDescanso(ym.atDay(1).toString())
        // vacaciones: desde la primera del mes, cubren libres, días vacíos y asuetos (hasta 20 días)
        firstShift("vacacion")?.let { vac ->
            val first = asg.filter { it.personId == pid && inMonth(it.date, ym) && it.shiftId == vac.id }.minOfOrNull { it.date } ?: return@let
            var day = LocalDate.parse(first)
            val max = minOf(day.plusDays(20), endEx.minusDays(1))
            while (!day.isAfter(max)) {
                val ds = day.toString()
                val rows = on(pid, ds)
                val off = rows.firstOrNull { groupOf(it) == "libre" }
                // el asueto se conserva y la vacación va encima: si no, ese día quedaba sin rellenar
                if (off != null) asg[asg.indexOf(off)] = off.copy(shiftId = vac.id)
                else if (rows.all { groupOf(it) == "asueto" }) insert(pid, ds, vac.id)
                day = day.plusDays(1)
            }
        }
        // No trabajado y Permiso: se extienden igual sobre libres, vacíos y asuetos, desde cada marca hasta
        // la siguiente del mismo tipo (esa cierra la racha y no abre otra) o hasta un turno de Mañana/Tarde/Noche
        for (group in listOf("notrabajado", "permiso", "promocion")) extendMarkerRun(pid, ym, endEx, group)
    }

    companion object {
        val ALLOWED_SETTINGS = setOf(
            "theme", "first_day", "show_week_of_month", "show_week_hours", "highlight_weekends", "weekly_hours_target",
            "weekend_border_color", "weekend_letter_color", "pay_day", "meeting_day", "export_tasks", "show_adjacent_days",
            "mt_ask", "swap_overlay_letters", "swap_highlight_cells", "utc_clock", "utc_offset", "stats_v2", "finance_enabled", "finance",
            "asuetos_nacionales", "interinatos_beta", "interinatos", "interinos_internos",
        )

        /**
         * Qué día es hoy para la regla de los días pasados. Solo el test de paridad lo cambia, para
         * repetir los pasos con el día en que se grabaron; la app siempre usa el de verdad.
         */
        internal var hoyDePrueba: String? = null

        internal fun hoy(): String = hoyDePrueba ?: LocalDate.now().toString()

        /** Una asignación sin su id: dos iguales son el mismo turno aunque la fila sea otra. */
        private data class Celda(
            val personId: Int, val date: String, val shiftId: Int,
            val task: String, val isLead: Boolean, val start: String?, val end: String?,
        ) {
            constructor(a: Assignment) : this(a.personId, a.date, a.shiftId, a.task, a.isLead, a.customStart, a.customEnd)
        }

        /** Aplica una op y calcula qué toca (para que la PC decida quién cambió algo más tarde). */
        fun run(state: ShifterState, method: String, path: String, body: JSONObject?): Pair<ShifterState, List<Pair<String, String>>> {
            val e = Engine(state)
            e.apply(method, path, body)
            val after = e.result()
            // Qué celdas cambiaron. Las filas que el motor no toca son el MISMO objeto en los dos
            // planes, así que se descartan por identidad y solo se comparan por valor las pocas que
            // quedan: recorrer los dos planes enteros armando textos era la mitad de cada toque.
            val previas = Collections.newSetFromMap(IdentityHashMap<Assignment, Boolean>())
            previas += state.assignments
            val puestas = after.assignments.filterNot { previas.remove(it) } // lo que no estaba antes
            fun sig(l: List<Assignment>) = l.groupingBy { Celda(it) }.eachCount()
            val a = sig(previas.toList()); val b = sig(puestas) // previas = lo que ya no está
            // (la celda sale repetida si cambió más de un turno suyo; al final van todas por distinct())
            val keys = (a.keys + b.keys).filter { a[it] != b[it] }
                .mapTo(mutableListOf()) { "cell" to "${it.personId}|${it.date}" }
            (state.manualChanges + after.manualChanges).filter { (it in state.manualChanges) != (it in after.manualChanges) }
                .forEach { keys += "cell" to "${it.first}|${it.second}" }
            val parts = path.trim('/').split("/")
            when (parts.getOrNull(1)) {
                "people" -> parts.getOrNull(2)?.toIntOrNull()?.let { keys += "people" to "$it" }
                    ?: (after.people.map { it.id } - state.people.map { it.id }.toSet()).forEach { keys += "people" to "$it" }
                "shifts" -> parts.getOrNull(2)?.toIntOrNull()?.let { keys += "shifts" to "$it" }
                "settings" -> body?.keys()?.forEach { keys += "settings" to it }
            }
            return after to keys.distinct()
        }
    }
}
