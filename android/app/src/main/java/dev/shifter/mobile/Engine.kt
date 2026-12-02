package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth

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
    private val base = state
    private var nextId = minOf(-1, (state.assignments.map { it.id } + state.people.map { it.id } + state.shifts.map { it.id }).minOrNull() ?: 0) - 1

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

    /** check_off_run_set: ¿poner un libre en date crea 5 libres seguidos (±10 días)? */
    private fun offRun(pid: Int, date: String): Boolean {
        val d = LocalDate.parse(date)
        var run = 0
        for (i in -10..10) {
            val day = d.plusDays(i.toLong()).toString()
            val off = if (day == date) true else {
                val e = on(pid, day).filter { groupOf(it) !in setOf("notrabajado", "permiso") }
                e.isNotEmpty() && e.all { offOf(it) }
            }
            run = if (off) run + 1 else 0
            if (run >= 5) return true
        }
        return false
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

    private fun descansoAfterNight(pid: Int, date: String, group: String) {
        if (group != "noche") return
        val n = next(date)
        if (on(pid, n).isEmpty() && offRun(pid, n)) return
        val did = descansoId()
        descansoOnAsueto(pid, n, did)
        ensureDescanso(pid, n, did)
    }

    private fun asuetoGlobal(date: String, add: Boolean) {
        val aid = firstShift("asueto")?.id ?: return
        if (!add) { asg.removeAll { it.date == date && it.shiftId in shifts.filter { s -> s.group == "asueto" }.map { s -> s.id } }; return }
        people.forEach { p -> if (on(p.id, date).none { groupOf(it) == "asueto" }) insert(p.id, date, aid) }
    }

    private fun taskGroup(task: String) = when (task.uppercase()) {
        in setOf("A", "B", "E", "F", "G", "H", "MT", "PR", "FG", "CE", "HD", "CD", "CAP") -> "mañana"
        "REL" -> "tarde"
        in setOf("I", "J", "K") -> "noche"
        else -> null
    }

    private val groupNames = mapOf("mañana" to "Día (Mañana)", "tarde" to "Tarde", "noche" to "Noche")
    private fun weekendFg(task: String, date: String) =
        if (task in setOf("F", "G") && LocalDate.parse(date).dayOfWeek.value >= 6) "FG" else task

    // --- rutas ---

    /** Aplica la op; lanza RuleError con el mismo mensaje que daría la PC. */
    fun apply(method: String, path: String, b: JSONObject?) {
        val body = b ?: JSONObject()
        val parts = path.trim('/').split("/") // api, recurso, …
        val id = parts.getOrNull(2)?.toIntOrNull()
        when {
            path == "/api/assignments/set" -> set(body.getInt("person_id"), body.getString("date"), if (body.isNull("shift_id")) null else body.getInt("shift_id"))
            path == "/api/assignments/settask" -> setTask(body.getInt("person_id"), body.getString("date"), body.optString("task"))
            path == "/api/assignments/togglelead" -> toggleLead(body.getInt("person_id"), body.getString("date"), body.optString("group").ifEmpty { null })
            path == "/api/assignments/sequence" -> sequence(body.getInt("person_id"), body.getString("start_date"), body.getJSONArray("tokens"))
            path == "/api/assignments/task_sequence" -> taskSequence(body.getInt("person_id"), body.getString("start_date"), body.getJSONArray("tokens"))
            path == "/api/assignments/clear" -> clearMonth(body.getInt("person_id"), YearMonth.of(body.getInt("year"), body.getInt("month")))
            path == "/api/assignments/fill" -> fillMonth(body.getInt("person_id"), YearMonth.of(body.getInt("year"), body.getInt("month")))
            path == "/api/assignments" && method == "POST" -> createAssignment(body)
            parts.getOrNull(1) == "assignments" && id != null && method == "PUT" -> updateAssignment(id, body)
            parts.getOrNull(1) == "assignments" && id != null && method == "DELETE" -> asg.removeAll { it.id == id }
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

    private fun createPerson(b: JSONObject) {
        val name = b.optString("name").trim().ifEmpty { throw RuleError("El nombre es obligatorio") }
        val primary = b.optBoolean("is_primary")
        if (primary) people.replaceAll { it.copy(isPrimary = false) }
        val p = Person(newId(), name, b.optString("nick").trim().take(24), b.optString("emoji").trim().take(8),
            ShifterState.parseColor(b.optString("color", "#4da3ff"), 0xFF4DA3FF), primary, false, 0, profileFrom(b, emptyMap()))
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
            color = ShifterState.parseColor(b.optString("color", "#4da3ff"), 0xFF4DA3FF), isPrimary = primary,
            profile = profileFrom(b, old.profile),
        )
    }

    private fun set(pid: Int, date: String, shiftId: Int?) {
        if (shiftId == null) { asg.removeAll { it.personId == pid && it.date == date }; return }
        val s = shift(shiftId) ?: throw RuleError("Turno no encontrado")
        val existing = on(pid, date)
        if (s.group in setOf("asueto", "incapacidad", "permiso")) {
            val marker = existing.firstOrNull { groupOf(it) == s.group }
            if (marker != null) {
                if (s.group == "asueto") asuetoGlobal(date, false) else asg.remove(marker)
                return
            }
            if (s.group == "asueto") asuetoGlobal(date, true) else insert(pid, date, shiftId)
            return
        }
        val plain = existing.filter { groupOf(it) !in setOf("asueto", "incapacidad", "permiso") }
        plain.firstOrNull { it.shiftId == shiftId }?.let { asg.remove(it); return }
        if (s.isOff) {
            if (s.group !in setOf("vacacion", "notrabajado", "permiso") && offRun(pid, date)) throw RuleError("No puede haber 5 libres seguidos (incluye descanso)")
            asg.removeAll { it.personId == pid && it.date == date && groupOf(it) != "asueto" }
            insert(pid, date, shiftId)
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

    private fun setTask(pid: Int, date: String, raw: String) {
        var task = raw.trim().uppercase()
        val group = taskGroup(task) ?: throw RuleError("Asignación desconocida")
        task = weekendFg(task, date)
        val rows = on(pid, date)
        val work = rows.filter { !offOf(it) && groupOf(it) !in setOf("asueto", "incapacidad", "permiso") }
        if (work.isEmpty()) {
            val sr = firstShift(group, off = false) ?: throw RuleError("No hay turno de ${groupNames[group]} configurado")
            nightDayConflict(pid, date, group)?.let { throw RuleError(it) }
            rows.filter { offOf(it) && groupOf(it) in setOf("libre", "descanso") }.forEach { asg.remove(it) }
            insert(pid, date, sr.id, task)
            descansoAfterNight(pid, date, group)
            return
        }
        val match = work.firstOrNull { groupOf(it) == group }
            ?: throw RuleError("La asignación $task es de ${groupNames[group]}, pero ese día es ${work.map { groupNames[groupOf(it)] ?: groupOf(it).ifEmpty { "otro" } }.toSet().joinToString(", ")}")
        asg[asg.indexOf(match)] = match.copy(task = if (match.task.trim().uppercase() == task) "" else task)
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
            shiftId = sid, task = weekendFg((if (b.has("task")) b.optString("task") else row.task).trim().uppercase(), row.date),
            customStart = opt("custom_start", row.customStart), customEnd = opt("custom_end", row.customEnd), isLead = b.optBoolean("is_lead"),
        )
        asg[asg.indexOf(row)] = updated
        if (sid != row.shiftId) descansoAfterNight(row.personId, row.date, s.group)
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
                asg[asg.indexOf(m)] = m.copy(task = weekendFg(token, target))
                done = true
                break
            }
            if (!done) throw RuleError("$token: no hay más turnos que rellenar este mes")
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
        // vacaciones: desde la primera del mes, cubren libres y días vacíos (hasta 20 días)
        firstShift("vacacion")?.let { vac ->
            val first = asg.filter { it.personId == pid && inMonth(it.date, ym) && it.shiftId == vac.id }.minOfOrNull { it.date } ?: return@let
            var day = LocalDate.parse(first)
            val max = minOf(day.plusDays(20), endEx.minusDays(1))
            while (!day.isAfter(max)) {
                val ds = day.toString()
                val off = on(pid, ds).firstOrNull { groupOf(it) == "libre" }
                if (off != null) asg[asg.indexOf(off)] = off.copy(shiftId = vac.id) else if (on(pid, ds).isEmpty()) insert(pid, ds, vac.id)
                day = day.plusDays(1)
            }
        }
        // no trabajado: se extiende sobre libres/vacíos hasta el siguiente No trabajado o fin de mes;
        // descansos, turnos y demás se respetan; el asueto se conserva y el NT va encima
        firstShift("notrabajado")?.let { nt ->
            asg.filter { it.personId == pid && inMonth(it.date, ym) && it.shiftId == nt.id }.map { it.date }.forEach { nd ->
                var day = LocalDate.parse(nd).plusDays(1)
                while (day.isBefore(endEx)) {
                    val ds = day.toString()
                    val other = on(pid, ds)
                    if (other.any { groupOf(it) == "notrabajado" }) break
                    if (other.any { groupOf(it) !in setOf("libre", "asueto") }) { day = day.plusDays(1); continue }
                    val libre = other.firstOrNull { groupOf(it) == "libre" }
                    if (libre != null) asg[asg.indexOf(libre)] = libre.copy(shiftId = nt.id) else insert(pid, ds, nt.id)
                    day = day.plusDays(1)
                }
            }
        }
    }

    companion object {
        val ALLOWED_SETTINGS = setOf(
            "theme", "first_day", "show_week_of_month", "show_week_hours", "highlight_weekends", "weekly_hours_target",
            "weekend_border_color", "weekend_letter_color", "pay_day", "meeting_day", "export_tasks", "show_adjacent_days",
            "mt_ask", "swap_overlay_letters", "swap_highlight_cells", "utc_clock", "utc_offset",
        )

        /** Aplica una op y calcula qué toca (para que la PC decida quién cambió algo más tarde). */
        fun run(state: ShifterState, method: String, path: String, body: JSONObject?): Pair<ShifterState, List<Pair<String, String>>> {
            val e = Engine(state)
            e.apply(method, path, body)
            val after = e.result()
            fun sig(s: ShifterState) = s.assignments.groupBy { "${it.personId}|${it.date}" }
                .mapValues { (_, l) -> l.map { "${it.shiftId}/${it.task}/${it.isLead}/${it.customStart}/${it.customEnd}" }.sorted() }
            val a = sig(state); val b = sig(after)
            val keys = (a.keys + b.keys).filter { a[it] != b[it] }.map { "cell" to it }.toMutableList()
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
