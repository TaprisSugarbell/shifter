package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Lo que muestra el diálogo antes de abrir un plan. */
data class PlanOffer(
    val text: String,
    val personId: Int,
    val name: String,
    val days: Int,
    val from: String?,
    val to: String?,
    val swaps: Int,
    val exportedAt: String,
    /** Ya hay en el móvil alguien con ese nombre: añadir = actualizar su plan. */
    val updates: Boolean = false,
    /** El móvil solo tiene la base inicial sin tocar: abrirlo la sustituye sin perder nada. */
    val pristine: Boolean = false,
    /** true = al abrirlo el móvil se queda sin editar; false = lo desbloquea; null = plan antiguo, no toca nada. */
    val readOnly: Boolean? = null,
)

/**
 * Plan de una persona (.shifter): un JSON con la misma forma que la base de la PC, pero solo con lo suyo.
 * Lleva su nombre y color, los turnos, sus días, sus cambios (con el nombre de la otra persona), su saldo de horas
 * y las opciones del calendario. No lleva apodos, emojis, fichas, el token del bot ni los planes de los demás.
 */
object PlanFile {
    const val FORMAT = "shifter-plan"
    const val MAX_BYTES = 5 * 1024 * 1024
    private val SETTINGS = setOf(
        "first_day", "show_week_of_month", "show_week_hours", "highlight_weekends", "weekly_hours_target",
        "weekend_border_color", "weekend_letter_color", "pay_day", "meeting_day", "show_adjacent_days", "export_tasks",
        "asuetos_nacionales",
        "finance_enabled",
    )
    private val SPECIAL = Regex("^(pay_day|meeting_day)_\\d{4}-\\d{2}$")

    private fun hex(c: Long) = "#%06x".format(c and 0xFFFFFF)
    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun shiftJson(s: Shift) = JSONObject()
        .put("id", s.id).put("name", s.name).put("abbr", s.abbr).put("color", hex(s.color))
        .put("start_time", s.start ?: JSONObject.NULL).put("end_time", s.end ?: JSONObject.NULL)
        .put("is_off", if (s.isOff) 1 else 0).put("shift_group", s.group).put("sort_order", s.sortOrder)

    private fun assignmentJson(a: Assignment) = JSONObject()
        .put("id", a.id).put("person_id", a.personId).put("date", a.date).put("shift_id", a.shiftId).put("task", a.task)
        .put("custom_start", a.customStart ?: JSONObject.NULL).put("custom_end", a.customEnd ?: JSONObject.NULL)
        .put("is_lead", if (a.isLead) 1 else 0)

    private fun personJson(p: Person) = JSONObject()
        .put("id", p.id).put("name", p.name).put("nick", p.nick).put("emoji", p.emoji).put("color", hex(p.color))
        .put("is_primary", if (p.isPrimary) 1 else 0).put("pinned", if (p.pinned) 1 else 0).put("pin_order", p.pinOrder)
        .apply { p.profile.forEach { (k, v) -> put(k, v) } }

    private fun settingsJson(st: ShifterState, onlyPlan: Boolean) = JSONObject().apply {
        st.settings.forEach { (k, v) -> if (!onlyPlan || k in SETTINGS || SPECIAL.matches(k)) put(k, v) }
        remove("telegram_bot_token")
    }

    /**
     * Sin PC los cambios se guardan directamente en la base del móvil: se escriben los datos que cambia el motor
     * (personas, turnos, días, opciones) y se conservan tal cual los cambios de turno y el saldo.
     */
    fun merge(baseText: String?, st: ShifterState): String {
        val raw = baseText?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        raw.put("settings", settingsJson(st, onlyPlan = false))
        raw.put("shifts", JSONArray(st.shifts.map(::shiftJson)))
        raw.put("people", JSONArray(st.people.map(::personJson)))
        raw.put("assignments", JSONArray(st.assignments.map(::assignmentJson)))
        raw.put("manual_changes", JSONArray(st.manualChanges.map { (p, d) -> JSONObject().put("person_id", p).put("date", d) }))
        // cambios de turno y saldo: también se crean y borran en el móvil sin PC
        raw.put("swaps", JSONArray(st.swaps.map { JSONObject(it.raw) }))
        raw.put("balance", JSONArray(st.balance.map(ShifterState::balanceJson)))
        return raw.toString()
    }

    /**
     * Plan de [personId] con lo que hay ahora en el móvil (incluidos los cambios aún no enviados).
     * Con [readOnly] el móvil que lo abra se queda en modo receptor (sin lápiz) hasta que reciba
     * otro plan editable: así se bloquea a distancia un móvil al que ya se le pasó una versión editable.
     */
    fun export(baseText: String?, st: ShifterState, personId: Int, readOnly: Boolean = false): String {
        val p = st.person(personId) ?: throw IllegalArgumentException("Persona no encontrada")
        val raw = baseText?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        val names = st.people.associate { it.id to it.name }
        // lo que hay ahora en el móvil (incluye cambios y saldo hechos sin conexión)
        val swaps = st.swaps.map { JSONObject(it.raw) }
            .filter { personId == it.optInt("person_a") || personId == it.optInt("person_b") }
            .map { sw ->
                val other = if (sw.optInt("person_a") == personId) sw.optInt("person_b") else sw.optInt("person_a")
                JSONObject(sw.toString()).apply {
                    if (other != personId) names[other]?.let { put("other_name", it) }
                    else put("other_name", "")
                }
            }
        val plan = JSONObject()
            .put("format", FORMAT)
            .put("version", 1)
            .put("exported_at", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")))
            .put("person_id", personId)
            .put("read_only", readOnly)
            .put("settings", settingsJson(st, onlyPlan = true).apply { planFinance(st, personId)?.let { put("finance", it) } })
            .put("shifts", JSONArray(st.shifts.map(::shiftJson)))
            .put("people", JSONArray(listOf(JSONObject().put("id", p.id).put("name", p.name).put("color", hex(p.color)).put("is_primary", 1))))
            .put("assignments", JSONArray(st.assignments.filter { it.personId == personId }.map(::assignmentJson) + missingAsuetos(st, personId)))
            .put("swaps", JSONArray(swaps))
            .put("manual_changes", JSONArray(st.manualChanges.filter { it.first == personId }.map { (q, d) -> JSONObject().put("person_id", q).put("date", d) }))
            .put("balance", JSONArray(st.balance.filter { it.personId == personId }.map(ShifterState::balanceJson)))
        // cifrado (como el de la web): la app lo abre, pero no se lee con un editor ni en la vista previa de un chat
        return PlanCrypto.encrypt(plan.toString())
    }

    /**
     * Día de pago, día de reunión y sus excepciones de cada mes, más los asuetos nacionales: son del equipo,
     * así que al añadir el plan de otra persona vienen con él.
     */
    private fun mergeCalendarSettings(base: JSONObject, plan: JSONObject) {
        val ps = plan.optJSONObject("settings") ?: return
        val bs = base.optJSONObject("settings") ?: JSONObject().also { base.put("settings", it) }
        for (k in ps.keys()) {
            when {
                SPECIAL.matches(k) -> bs.put(k, ps.optString(k)) // excepción de un mes concreto
                k == "pay_day" || k == "meeting_day" -> if (!bs.has(k)) bs.put(k, ps.optString(k))
                k == "asuetos_nacionales" -> {
                    val days = (ShifterState.parseNationalDays(bs.optString(k)) + ShifterState.parseNationalDays(ps.optString(k))).distinct().sorted()
                    if (days.isNotEmpty()) bs.put(k, JSONArray(days).toString())
                }
            }
        }
    }

    /** Tarifas de Finanzas con solo la base y los aumentos de esa persona. */
    private fun planFinance(st: ShifterState, personId: Int): String? {
        val fin = Finance.raw(st.settings)
        if (fin.length() == 0) return null
        val mine = fin.optJSONObject("people")?.optJSONObject(personId.toString())
        fin.put("people", JSONObject().apply { if (mine != null) put(personId.toString(), mine) })
        return fin.toString()
    }

    /** Lleva a la base del móvil la base y los aumentos del plan (con el id que tiene la persona en el móvil). */
    private fun mergeFinance(base: JSONObject, plan: JSONObject, planPid: Int, pid: Int) {
        val ps = plan.optJSONObject("settings") ?: return
        val pf = runCatching { JSONObject(ps.optString("finance").ifBlank { "{}" }) }.getOrNull() ?: return
        val bs = base.optJSONObject("settings") ?: JSONObject().also { base.put("settings", it) }
        val bf = runCatching { JSONObject(bs.optString("finance").ifBlank { "{}" }) }.getOrNull() ?: JSONObject()
        if (pf.length() == 0) return
        // tarifas: si el móvil aún no tiene, las del plan
        if (Finance.DEFAULTS.keys.none { bf.has(it) }) Finance.DEFAULTS.keys.forEach { k -> if (pf.has(k)) bf.put(k, pf.get(k)) }
        val people = bf.optJSONObject("people") ?: JSONObject().also { bf.put("people", it) }
        pf.optJSONObject("people")?.optJSONObject(planPid.toString())?.let { people.put(pid.toString(), it) }
        bs.put("finance", bf.toString())
        if (ps.optString("finance_enabled") == "1" && !bs.has("finance_enabled")) bs.put("finance_enabled", "1")
    }

    /** Los asuetos son de todo el equipo: van todos aunque a la persona le falte alguno. */
    private fun missingAsuetos(st: ShifterState, personId: Int): List<JSONObject> {
        val asueto = st.shifts.filter { it.group == "asueto" }.minByOrNull { it.id } ?: return emptyList()
        val ids = st.shifts.filter { it.group == "asueto" }.map { it.id }.toSet()
        val mine = st.assignments.filter { it.personId == personId && it.shiftId in ids }.map { it.date }.toSet()
        return st.assignments.filter { it.shiftId in ids }.map { it.date }.toSortedSet().minus(mine).mapIndexed { i, d ->
            assignmentJson(Assignment(-(i + 1), personId, d, asueto.id, "", null, null, false))
        }
    }

    /** Base para usar la app sin PC desde el principio: los turnos de siempre y una persona «Yo». */
    fun emptyBase(): String {
        fun s(id: Int, name: String, abbr: String, color: String, start: String?, end: String?, off: Int, group: String) = JSONObject()
            .put("id", id).put("name", name).put("abbr", abbr).put("color", color)
            .put("start_time", start ?: JSONObject.NULL).put("end_time", end ?: JSONObject.NULL)
            .put("is_off", off).put("shift_group", group).put("sort_order", id)
        return JSONObject()
            .put("settings", JSONObject().put("first_day", "monday").put("show_week_of_month", "1").put("show_week_hours", "1")
                .put("highlight_weekends", "1").put("weekly_hours_target", "40").put("pay_day", "22").put("meeting_day", "0")
                .put("show_adjacent_days", "1").put("swap_overlay_letters", "1").put("swap_highlight_cells", "1"))
            .put("shifts", JSONArray(listOf(
                s(1, "Mañana", "M", "#a0649c", "07:00", "15:00", 0, "mañana"),
                s(2, "Tarde", "T", "#7473b0", "15:00", "23:00", 0, "tarde"),
                s(3, "Noche", "N", "#efab6b", "15:00", "07:00", 0, "noche"),
                s(4, "Libre", "L", "#67ad85", null, null, 1, "libre"),
                s(5, "Descanso", "D", "#184677", null, null, 1, "descanso"),
                s(6, "Asueto", "A", "#00e1ff", null, null, 1, "asueto"),
                s(7, "Incapacidad", "I", "#94a3b8", null, null, 0, "incapacidad"),
                s(8, "Vacación", "V", "#10b981", null, null, 1, "vacacion"),
                s(9, "No trabajado", "NT", "#64748b", null, null, 1, "notrabajado"),
                s(10, "Permiso", "P", "#f59e0b", null, null, 0, "permiso"),
                s(11, "Promoción", "PM", "#c084fc", null, null, 1, "promocion"),
            )))
            .put("people", JSONArray(listOf(JSONObject().put("id", 1).put("name", "Yo").put("color", "#4da3ff").put("is_primary", 1))))
            .put("assignments", JSONArray()).put("swaps", JSONArray()).put("manual_changes", JSONArray()).put("balance", JSONArray())
            .toString()
    }

    /** ¿La base es la inicial sin tocar (solo «Yo», sin días)? Entonces abrir un plan simplemente la sustituye. */
    fun isPristine(st: ShifterState) = st.people.size <= 1 && st.assignments.isEmpty() && st.swaps.isEmpty() && st.balance.isEmpty()

    /** Persona del móvil con el mismo nombre que la del plan (para actualizar su plan en vez de duplicarla). */
    fun sameName(st: ShifterState, name: String) = st.people.firstOrNull { it.name.trim().equals(name.trim(), ignoreCase = true) }

    /**
     * Añade el plan a la base del móvil sin tocar a los demás. Si ya hay alguien con ese nombre se actualiza su plan
     * (sus días, cambios y saldo se sustituyen por los del archivo). Los turnos se emparejan por tipo y letra; los
     * asuetos del plan se ponen a todo el equipo, como en la web. Devuelve la base nueva y el id de la persona.
     */
    fun addPlan(baseText: String, planText: String): Pair<String, Int> {
        val base = JSONObject(baseText)
        val plan = JSONObject(plain(planText))
        fun arr(o: JSONObject, k: String) = o.optJSONArray(k) ?: JSONArray().also { o.put(k, it) }
        val all = listOf("people", "shifts", "assignments", "swaps", "balance").flatMap { arr(base, it).objects() }
        var next = minOf(0, all.minOfOrNull { it.optInt("id") } ?: 0) - 1
        fun newId() = next--

        val planPid = plan.optInt("person_id")
        val pp = arr(plan, "people").objects().first { it.optInt("id") == planPid }
        val people = arr(base, "people")
        val existing = people.objects().firstOrNull { it.optString("name").trim().equals(pp.optString("name").trim(), ignoreCase = true) }
        val pid = existing?.optInt("id") ?: newId().also {
            people.put(JSONObject().put("id", it).put("name", pp.optString("name")).put("color", pp.optString("color", "#4da3ff"))
                .put("is_primary", 0).put("nick", "").put("emoji", "").put("pinned", 0).put("pin_order", 0))
        }

        // turnos: mismo tipo y letra; si no, mismo tipo especial (libre, asueto…); si no, mismo nombre; si no, se añade
        val shifts = arr(base, "shifts")
        val local = shifts.objects()
        val special = setOf("libre", "descanso", "asueto", "incapacidad", "vacacion", "notrabajado", "permiso", "promocion")
        val shiftMap = HashMap<Int, Int>()
        for (s in arr(plan, "shifts").objects()) {
            val g = s.optString("shift_group"); val abbr = s.optString("abbr")
            val match = local.firstOrNull { it.optString("shift_group") == g && it.optString("abbr").equals(abbr, true) }
                ?: local.firstOrNull { g in special && it.optString("shift_group") == g }
                ?: local.firstOrNull { it.optString("name").equals(s.optString("name"), true) }
            shiftMap[s.optInt("id")] = match?.optInt("id") ?: newId().also {
                shifts.put(JSONObject(s.toString()).put("id", it).put("sort_order", (local.maxOfOrNull { l -> l.optInt("sort_order") } ?: 0) + 1))
            }
        }
        val groupOf = arr(base, "shifts").objects().associate { it.optInt("id") to it.optString("shift_group") }

        // El plan manda en los días que trae y solo en esos: lo anterior y lo posterior a esa franja
        // se queda. Antes se borraba el historial entero de esa persona, así que recibir un plan de
        // un mes (o uno viejo) se llevaba por delante todo lo demás.
        val fechas = arr(plan, "assignments").objects().map { it.optString("date") }.filter { it.isNotEmpty() }
        val desde = fechas.minOrNull()
        val hasta = fechas.maxOrNull()
        fun dentro(d: String) = desde != null && hasta != null && d >= desde && d <= hasta
        fun keep(k: String, pred: (JSONObject) -> Boolean) = base.put(k, JSONArray(arr(base, k).objects().filter(pred)))
        if (existing != null) {
            keep("assignments") { it.optInt("person_id") != pid || !dentro(it.optString("date")) }
            keep("manual_changes") { it.optInt("person_id") != pid || !dentro(it.optString("date")) }
            // cambios y saldo: el plan trae todos los de esa persona, así que se sustituyen enteros.
            // Si no trae ninguno se dejan los que haya: recibir un plan nunca borra nada.
            if (arr(plan, "swaps").objects().isNotEmpty()) keep("swaps") { it.optInt("person_a") != pid && it.optInt("person_b") != pid }
            if (arr(plan, "balance").objects().isNotEmpty()) keep("balance") { it.optInt("person_id") != pid }
        }

        val asg = arr(base, "assignments")
        val asuetoDates = sortedSetOf<String>()
        for (a in arr(plan, "assignments").objects()) {
            val sid = shiftMap[a.optInt("shift_id")] ?: continue
            asg.put(JSONObject(a.toString()).put("id", newId()).put("person_id", pid).put("shift_id", sid))
            if (groupOf[sid] == "asueto") asuetoDates += a.optString("date")
        }
        // asuetos del plan para todo el equipo (como un asueto puesto en la web)
        val asuetoId = arr(base, "shifts").objects().filter { it.optString("shift_group") == "asueto" }.minOfOrNull { it.optInt("id") }
        if (asuetoId != null) {
            val has = asg.objects().filter { groupOf[it.optInt("shift_id")] == "asueto" }.map { it.optInt("person_id") to it.optString("date") }.toSet()
            for (p in people.objects()) for (d in asuetoDates) if ((p.optInt("id") to d) !in has) {
                asg.put(JSONObject().put("id", newId()).put("person_id", p.optInt("id")).put("date", d).put("shift_id", asuetoId)
                    .put("task", "").put("custom_start", JSONObject.NULL).put("custom_end", JSONObject.NULL).put("is_lead", 0))
            }
        }

        // cambios y saldo: la otra persona del cambio no está en el móvil; queda su nombre (other_name)
        val swapMap = HashMap<Int, Int>()
        val swaps = arr(base, "swaps")
        for (sw in arr(plan, "swaps").objects()) {
            val id = newId().also { swapMap[sw.optInt("id")] = it }
            fun who(x: Int) = if (x == planPid) pid else -1_000_000 - kotlin.math.abs(x)
            swaps.put(JSONObject(sw.toString()).put("id", id).put("person_a", who(sw.optInt("person_a"))).put("person_b", who(sw.optInt("person_b"))))
        }
        val bal = arr(base, "balance")
        for (b in arr(plan, "balance").objects()) {
            val o = JSONObject(b.toString()).put("id", newId()).put("person_id", pid)
            o.put("swap_id", if (b.isNull("swap_id")) JSONObject.NULL else swapMap[b.optInt("swap_id")] ?: JSONObject.NULL)
            bal.put(o)
        }
        val mc = arr(base, "manual_changes")
        for (m in arr(plan, "manual_changes").objects()) mc.put(JSONObject().put("person_id", pid).put("date", m.optString("date")))
        mergeCalendarSettings(base, plan)
        mergeFinance(base, plan, planPid, pid)
        return base.toString() to pid
    }

    /** JSON del plan, descifrado si viene cifrado (los de versiones anteriores van en claro). */
    fun plain(text: String): String {
        val o = runCatching { JSONObject(text) }.getOrNull() ?: return text
        return if (PlanCrypto.isEncrypted(o)) PlanCrypto.decrypt(o) else text
    }

    /** Comprueba que el archivo es un plan válido; lanza IllegalArgumentException con el motivo si no. */
    fun read(text: String): PlanOffer {
        if (text.length > MAX_BYTES) throw IllegalArgumentException("El archivo es demasiado grande")
        val outer = runCatching { JSONObject(text) }.getOrNull() ?: throw IllegalArgumentException("No es un plan de Shifter")
        // los planes nuevos van cifrados; los de versiones anteriores, en claro
        val o = if (PlanCrypto.isEncrypted(outer)) {
            runCatching { JSONObject(PlanCrypto.decrypt(outer)) }.getOrElse { throw IllegalArgumentException(it.message ?: "El plan está dañado") }
        } else outer
        if (o.optString("format") != FORMAT) throw IllegalArgumentException("No es un plan de Shifter (.shifter)")
        if (o.optInt("version", 0) !in 1..1) throw IllegalArgumentException("Plan de una versión más nueva: actualiza la app")
        o.optJSONObject("settings")?.remove("telegram_bot_token")
        val pid = o.optInt("person_id", -1)
        val st = runCatching { ShifterState.parse(o) }.getOrNull() ?: throw IllegalArgumentException("El plan está dañado")
        val p = st.person(pid) ?: throw IllegalArgumentException("El plan no tiene persona")
        if (st.shifts.isEmpty()) throw IllegalArgumentException("El plan no tiene turnos")
        val dates = st.assignments.filter { it.personId == pid }.map { it.date }.sorted()
        return PlanOffer(
            text = o.toString(), personId = pid, name = p.name, days = dates.distinct().size,
            from = dates.firstOrNull(), to = dates.lastOrNull(), swaps = st.swaps.size,
            exportedAt = o.optString("exported_at"),
            readOnly = if (o.has("read_only")) o.optBoolean("read_only") else null,
        )
    }
}
