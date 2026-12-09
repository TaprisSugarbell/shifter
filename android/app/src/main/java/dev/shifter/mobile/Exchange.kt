package dev.shifter.mobile

import java.time.LocalDate

/**
 * Validación de cambios de turno con otra persona, igual que web/exchange.py (shiftExchangeService), para
 * proponer, buscar y aprobar cambios sin la PC. Solo lee: el calendario lo cambia [Engine].
 */
data class XRow(
    val id: Int, val personId: Int, val date: String, val shiftId: Int,
    val customStart: String?, val customEnd: String?,
    val group: String, val isOff: Boolean, val start: String?, val end: String?,
    val name: String, val abbr: String, val color: Long,
) {
    val minutes: Int get() {
        val s = customStart ?: start; val e = customEnd ?: end
        if (s == null || e == null) return 0
        val sm = toMin(s); var em = toMin(e)
        if (em <= sm) em += 1440
        return em - sm
    }

    companion object {
        fun toMin(t: String) = t.split(":").let { (h, m) -> h.toInt() * 60 + m.toInt() }
    }
}

data class Candidate(
    val option: String?, val note: String?, val idsA: List<Int>, val idsB: List<Int>,
    val maxRun: Int, val hoursA: Int, val hoursB: Int, val warn24: Boolean,
)

/** Resultado de validate_exchange: error, o candidatos y el resuelto (null si es ambiguo). */
data class Validation(val error: String?, val candidates: List<Candidate> = emptyList(), val resolved: Candidate? = null) {
    val ok get() = error == null
}

class Exchange(private val asg: List<Assignment>, private val shiftOf: (Int) -> Shift?, private val names: Map<Int, String>) {
    private val work = SWAPPABLE
    private val away = AWAY_LABELS
    private val groupAbbr = mapOf("mañana" to "M", "tarde" to "T", "noche" to "N")

    fun row(a: Assignment): XRow? {
        val s = shiftOf(a.shiftId) ?: return null
        return XRow(a.id, a.personId, a.date, a.shiftId, a.customStart, a.customEnd, s.group, s.isOff, s.start, s.end, s.name, s.abbr, s.color)
    }

    /** fetch_swap_rows: devuelve las filas o el mensaje de error de la PC. */
    fun fetch(ids: List<Int>, personId: Int, lenient: Boolean = false): Pair<List<XRow>?, String?> {
        val rows = ids.mapNotNull { id -> asg.firstOrNull { it.id == id }?.let(::row) }
        if (rows.size != ids.size) return null to "Alguna asignación ya no existe"
        for (r in rows) {
            if (r.personId != personId) return null to "La asignación no pertenece a esa persona"
            if (lenient) continue
            if (r.isOff) return null to "Los cambios deben ser sobre turnos de trabajo (no libre/descanso)"
            if (r.group !in work) return null to "Los cambios deben ser sobre turnos de trabajo (M, T o N)"
        }
        return rows to null
    }

    private fun d(s: String) = LocalDate.parse(s)
    private fun next(s: String) = d(s).plusDays(1).toString()
    private fun personRows(pid: Int, from: LocalDate, to: LocalDate): List<Pair<Assignment, Shift>> {
        val f = from.toString(); val t = to.toString()
        return asg.filter { it.personId == pid && it.date >= f && it.date <= t }.mapNotNull { a -> shiftOf(a.shiftId)?.let { a to it } }
    }

    private data class Mod(val remove: Boolean, val date: String, val aid: Int? = null, val group: String = "", val isOff: Boolean = false)

    private fun swapMods(remove: List<XRow>, add: List<XRow>): List<Mod> {
        val receive = add.map { it.date }.toSet()
        val mods = remove.map { Mod(true, it.date, aid = it.id) }.toMutableList()
        mods += add.map { Mod(false, it.date, group = it.group, isOff = false) }
        for (r in remove) {
            if (r.date !in receive) mods += Mod(false, r.date, group = "libre", isOff = true)
            if (r.group == "noche") mods += Mod(false, next(r.date), group = "libre", isOff = true)
        }
        return mods
    }

    private fun sameSwap(a: List<XRow>, b: List<XRow>): Boolean {
        val pa = a.map { it.date to it.shiftId }.toSet(); val pb = b.map { it.date to it.shiftId }.toSet()
        return pa == pb && pa.isNotEmpty()
    }

    private fun dayUnits(pid: Int, from: LocalDate, to: LocalDate, mods: List<Mod>): Map<String, MutableList<Int?>> {
        val per = HashMap<String, MutableList<Int?>>()
        // un día de permiso o incapacidad no es un turno trabajado: ni él ni lo que cubre cuentan
        val fuera = personRows(pid, from, to).filter { (_, s) -> s.group in away }.map { (a, _) -> a.date }.toSet()
        for ((a, s) in personRows(pid, from, to)) {
            if (s.isOff || s.group == "asueto" || a.date in fuera) continue
            per.getOrPut(a.date) { mutableListOf() } += a.id
            if (s.group == "noche") per.getOrPut(next(a.date)) { mutableListOf() } += a.id
        }
        for (m in mods) {
            if (m.remove) { per.values.forEach { l -> l.indexOf(m.aid).takeIf { it >= 0 }?.let { l.removeAt(it) } } }
            else if (!m.isOff) {
                per.getOrPut(m.date) { mutableListOf() } += null
                if (m.group == "noche") per.getOrPut(next(m.date)) { mutableListOf() } += null
            }
        }
        return per
    }

    private fun runs(pid: Int, dates: List<String>, mods: List<Mod>): Pair<Boolean, Int> {
        val from = d(dates.min()).minusDays(35); val to = d(dates.max()).plusDays(35)
        val per = dayUnits(pid, from, to, mods)
        var run = 0; var best = 0; var violation = false
        var day = from
        while (!day.isAfter(to)) {
            val u = per[day.toString()]?.size ?: 0
            run = if (u > 0) run + u else 0
            // se pueden encadenar hasta MAX_RUN turnos (la noche vale 2); a partir de ahí, no
            if (run > MAX_RUN) violation = true
            best = maxOf(best, run)
            day = day.plusDays(1)
        }
        return violation to best
    }

    private fun offRunViolation(pid: Int, dates: List<String>, mods: List<Mod>): Boolean {
        val from = d(dates.min()).minusDays(10); val to = d(dates.max()).plusDays(10)
        val per = HashMap<String, MutableList<Pair<Int?, Boolean>>>()
        for ((a, s) in personRows(pid, from, to)) {
            if (s.group in setOf("notrabajado", "permiso")) continue
            per.getOrPut(a.date) { mutableListOf() } += a.id to s.isOff
        }
        for (m in mods) {
            if (m.remove) per.values.forEach { l -> l.indexOfFirst { it.first == m.aid }.takeIf { it >= 0 }?.let { l.removeAt(it) } }
            else per.getOrPut(m.date) { mutableListOf() } += null to m.isOff
        }
        var run = 0
        var day = from
        while (!day.isAfter(to)) {
            val e = per[day.toString()].orEmpty()
            run = if (e.isNotEmpty() && e.all { it.second }) run + 1 else 0
            if (run >= 5) return true
            day = day.plusDays(1)
        }
        return false
    }

    private fun hoursLabel(rows: List<XRow>) =
        "${rows.sumOf { it.minutes } / 60}h (${rows.map { groupAbbr[it.group] ?: it.abbr }.toSortedSet().joinToString(" + ")})"

    private fun isMtDay(rows: List<XRow>, date: String) = rows.filter { it.date == date }.map { it.group }.toSet() == setOf("mañana", "tarde")

    private data class Cand(val idsA: List<Int>, val idsB: List<Int>, val option: String?, val note: String?)

    private fun buildCandidates(a: List<XRow>, b: List<XRow>): List<Cand> {
        val ha = a.sumOf { it.minutes }; val hb = b.sumOf { it.minutes }
        if (ha == hb) return listOf(Cand(a.map { it.id }, b.map { it.id }, null, null))
        val out = mutableListOf<Cand>()
        for ((side, own, other, suffix) in listOf(Quad("a", a, b, "de tu MT"), Quad("b", b, a, "del MT de la otra persona"))) {
            for (dt in own.map { it.date }.toSortedSet()) {
                if (!isMtDay(own, dt)) continue
                for (part in listOf("mañana", "tarde")) {
                    val moved = own.filter { it.date == dt && it.group == part }
                    if (moved.sumOf { it.minutes } != other.sumOf { it.minutes }) continue
                    val (ia, ib) = if (side == "a") moved.map { it.id } to other.map { it.id } else other.map { it.id } to moved.map { it.id }
                    out += Cand(ia, ib, "$side-${part[0]}", "Se interpretó como cambio de la $part $suffix")
                }
            }
        }
        return out
    }

    private data class Quad(val side: String, val own: List<XRow>, val other: List<XRow>, val suffix: String)

    private fun window(rows: List<XRow>): Pair<LocalDate, LocalDate> =
        d(rows.minOf { it.date }).minusDays(2) to d(rows.maxOf { it.date }).plusDays(2)

    private fun dayState(pid: Int, from: LocalDate, to: LocalDate): HashMap<String, MutableSet<String>> {
        val st = HashMap<String, MutableSet<String>>()
        for ((a, s) in personRows(pid, from, to)) {
            if (s.group in work || s.group in setOf("libre", "descanso")) st.getOrPut(a.date) { mutableSetOf() } += s.group
        }
        return st
    }

    /** Días del tramo en los que esa persona está de permiso, incapacidad, vacación o no trabajado. */
    fun awayDays(pid: Int, from: LocalDate, to: LocalDate): Map<String, String> =
        personRows(pid, from, to).mapNotNull { (a, s) -> away[s.group]?.let { a.date to it } }.toMap()

    private fun recalcDerived(st: HashMap<String, MutableSet<String>>) {
        st.values.forEach { it.remove("descanso") }
        for (dt in st.keys.sorted()) {
            if ("noche" in st[dt]!!) {
                val nx = st.getOrPut(next(dt)) { mutableSetOf() }
                if ((nx intersect work).isEmpty()) nx += "descanso"
            }
        }
        st.values.forEach { if (it.isEmpty()) it += "libre" }
    }

    private fun overlapError(day: Set<String>, group: String, date: String): String? {
        val w = day intersect work
        if (group in day) return "Solapamiento: ya tiene ${groupAbbr[group] ?: group} el $date"
        if (group == "noche" && ("tarde" in day || w == setOf("mañana", "tarde"))) return "Solapamiento: Noche no se combina con Tarde el $date"
        if (group == "tarde" && ("noche" in day || w == setOf("mañana", "tarde"))) return "Solapamiento: Tarde no se combina con Noche o Mañana-Tarde el $date"
        if (group == "mañana" && w == setOf("mañana", "tarde")) return "Solapamiento: Mañana no se combina con Mañana-Tarde el $date"
        return null
    }

    /** apply_exchange_in_memory: estado {persona: {día: grupos}} tras el cambio, o el error "pid: mensaje". */
    private fun applyInMemory(pa: Int, pb: Int, a: List<XRow>, b: List<XRow>, lenient: Boolean): Pair<Map<Int, HashMap<String, MutableSet<String>>>, String?> {
        val (from, to) = window(a + b)
        val st = mapOf(pa to dayState(pa, from, to), pb to dayState(pb, from, to))
        fun nightFreed(rows: List<XRow>, date: String): Boolean {
            val prev = d(date).minusDays(1).toString()
            return rows.any { it.group == "noche" && it.date == prev }
        }
        val fuera = mapOf(pa to awayDays(pa, from, to), pb to awayDays(pb, from, to))
        fun add(pid: Int, dst: MutableSet<String>, group: String, date: String, giver: List<XRow>): String? {
            // ese día no está: un permiso o una incapacidad no se cubren con un cambio
            if (!lenient) fuera[pid]?.get(date)?.let { return "ese día está de $it ($date)" }
            if (!lenient && group in work && "descanso" in dst && !nightFreed(giver, date)) return "No se puede sustituir el Descanso del $date sin cambiar la noche"
            return overlapError(dst, group, date)
        }
        // ni se da ni se recibe un turno de un día de permiso: ese día esa persona no está
        if (!lenient) for ((pid, rows) in listOf(pa to a, pb to b)) for (r in rows) {
            fuera[pid]?.get(r.date)?.let { return st to "$pid: ese día está de $it (${r.date})" }
        }
        for (r in a) st[pa]!!.getOrPut(r.date) { mutableSetOf() }.remove(r.group)
        for (r in b) st[pb]!!.getOrPut(r.date) { mutableSetOf() }.remove(r.group)
        for (r in a) {
            val day = st[pb]!!.getOrPut(r.date) { mutableSetOf() }
            add(pb, day, r.group, r.date, b)?.let { return st to "$pb: $it" }
            day += r.group
        }
        for (r in b) {
            val day = st[pa]!!.getOrPut(r.date) { mutableSetOf() }
            add(pa, day, r.group, r.date, a)?.let { return st to "$pa: $it" }
            day += r.group
        }
        recalcDerived(st[pa]!!); recalcDerived(st[pb]!!)
        return st to null
    }

    private fun afterNightError(st: Map<String, Set<String>>, from: LocalDate, to: LocalDate, received: Set<Pair<String, String>>): String? {
        var day = from
        while (!day.isAfter(to)) {
            if ("noche" in st[day.toString()].orEmpty()) {
                val nx = day.plusDays(1).toString()
                val groups = st[nx].orEmpty()
                for ((g, label) in listOf("mañana" to "Mañana", "tarde" to "Tarde", "noche" to "Noche")) {
                    if (g in groups && (nx to g) !in received) return "Después de una Noche no puede haber $label: día $nx"
                }
            }
            day = day.plusDays(1)
        }
        return null
    }

    private fun name(pid: Int, fallback: String) = names[pid] ?: fallback

    private fun candidateError(pa: Int, pb: Int, a: List<XRow>, b: List<XRow>, lenient: Boolean): String? {
        if (sameSwap(a, b)) return "Ese cambio no cambia nada: es el mismo turno y horario que ya trabaja"
        val (st, err) = applyInMemory(pa, pb, a, b, lenient)
        if (err != null) {
            val (pid, msg) = err.split(": ", limit = 2)
            return "${names[pid.toInt()] ?: pid}: $msg"
        }
        val (from, to) = window(a + b)
        if (!lenient) {
            val recA = b.map { it.date to it.group }.toSet(); val recB = a.map { it.date to it.group }.toSet()
            for ((pid, rec) in listOf(pa to recA, pb to recB)) {
                afterNightError(st[pid]!!, from, to, rec)?.let { return "${name(pid, "La persona")}: $it" }
            }
        }
        val dates = (a + b).map { it.date }
        val modsA = swapMods(a, b); val modsB = swapMods(b, a)
        if (!lenient) {
            if (runs(pa, dates, modsA).first) return "${name(pa, "La persona que propone")} pasaría de $MAX_RUN turnos seguidos (la noche cuenta como 2)"
            if (runs(pb, dates, modsB).first) return "${name(pb, "La otra persona")} pasaría de $MAX_RUN turnos seguidos (la noche cuenta como 2)"
            if (offRunViolation(pa, dates, modsA)) return "${name(pa, "La persona que propone")} tendría 5 libres seguidos"
            if (offRunViolation(pb, dates, modsB)) return "${name(pb, "La otra persona")} tendría 5 libres seguidos"
        }
        return null
    }

    /** validate_exchange de la PC. */
    fun validate(pa: Int, pb: Int, a: List<XRow>, b: List<XRow>, forced: String? = null, lenient: Boolean = false): Validation {
        val months = (a + b).map { it.date.take(7) }.toSortedSet()
        if (months.size > 1) return Validation("No se puede cambiar con días de otro mes: ${months.joinToString(", ")}")
        val ha = a.sumOf { it.minutes }; val hb = b.sumOf { it.minutes }
        val cands = buildCandidates(a, b)
        if (cands.isEmpty()) return Validation("Horas no equivalentes: das ${hoursLabel(a)} y recibes ${hoursLabel(b)}. Agrega o quita M o T para compensar.")
        data class Res(val ok: Boolean, val option: String?, val note: String?, val error: String? = null, val cand: Candidate? = null)
        val results = mutableListOf<Res>()
        for (c in cands) {
            if (forced != null && c.option != forced) continue
            val ra = a.filter { it.id in c.idsA }; val rb = b.filter { it.id in c.idsB }
            val err = candidateError(pa, pb, ra, rb, lenient)
            if (err != null) { results += Res(false, c.option, c.note, err); continue }
            val dates = (ra + rb).map { it.date }
            val run = maxOf(runs(pa, dates, swapMods(ra, rb)).second, runs(pb, dates, swapMods(rb, ra)).second)
            val (sim, _) = applyInMemory(pa, pb, ra, rb, lenient)
            val warn = sim.values.any { st -> st.values.any { "noche" in it && "mañana" in it } }
            results += Res(true, c.option, c.note, cand = Candidate(c.option, c.note, c.idsA, c.idsB, run, ha, hb, warn))
        }
        val good = results.filter { it.ok }.map { it.cand!! }
        if (forced != null) {
            if (good.isEmpty()) return Validation(results.firstOrNull()?.error ?: "Opción no válida")
            return Validation(null, good, good[0])
        }
        if (good.isEmpty()) return Validation("Ninguna opción es válida. " + results.joinToString(" | ") { "Opción ${it.note ?: "única"}: ${it.error}" })
        val sorted = good.sortedBy { it.maxRun }
        return Validation(null, sorted, if (sorted.size == 1) sorted[0] else null)
    }
}

/**
 * Sugerencias de cambio (swap_suggestions de la PC) calculadas en el móvil: quién puede darte turnos que
 * compensen los tuyos en ±SUGGEST_DAYS días, con las mismas reglas. Sin PC funciona igual.
 */
/** Cuántos días a cada lado del día elegido se miran al buscar cambios. */
const val SUGGEST_DAYS = 15L

/** Separación máxima entre los días de un mismo cambio. */
const val SWAP_SPAN_DAYS = 15L

/** Turnos seguidos como máximo en un cambio (la noche cuenta como 2). */
const val MAX_RUN = 6

/** Los únicos turnos que se pueden dar o recibir en un cambio: ni libre, ni asueto, ni permiso,
 *  ni incapacidad, ni vacación (esos días la persona no está, así que no hay turno que mover). */
val SWAPPABLE = setOf("mañana", "tarde", "noche")

/** Días en los que esa persona no está: no se pueden dar ni recibir turnos en ellos. */
val AWAY_LABELS = mapOf(
    "permiso" to "permiso", "incapacidad" to "incapacidad",
    "notrabajado" to "no trabajado", "vacacion" to "vacación", "promocion" to "promoción",
)

/**
 * Fechas en las que esa persona no está, entre [from] y [to]. El día entero queda fuera aunque debajo
 * tenga un turno: el permiso de Liz del 24 tapa su Mañana, así que ese turno no se puede cambiar.
 */
fun ShifterState.awayDates(pid: Int, from: String, to: String): Set<String> =
    assignments.filter { it.personId == pid && it.date >= from && it.date <= to && shift(it.shiftId)?.group in AWAY_LABELS }
        .map { it.date }.toSet()

/** Qué tiene esa persona ese día que le impide cambiar («permiso», «vacación»…), o null. */
fun ShifterState.awayLabel(pid: Int, date: String): String? =
    assignments.firstOrNull { it.personId == pid && it.date == date && shift(it.shiftId)?.group in AWAY_LABELS }
        ?.let { AWAY_LABELS[shift(it.shiftId)?.group] }

fun ShifterState.swapSuggestions(
    personA: Int, idsA: List<Int>, personB: Int? = null, targetDate: String? = null, allowPast: Boolean = false,
    now: java.time.LocalDateTime = java.time.LocalDateTime.now(),
): List<SwapSuggestion> {
    val x = Exchange(assignments, ::shift, people.associate { it.id to it.name })
    val (rowsA, err) = x.fetch(idsA, personA)
    if (err != null) throw RuleError(err)
    val mine = rowsA!!
    val myGroups = mine.map { it.group }.sorted()
    val anchor = LocalDate.parse(mine.minOf { it.date })
    val today = now.toLocalDate()
    // se buscan candidatos hasta SUGGEST_DAYS días antes y después del día elegido
    val from = if (allowPast) anchor.minusDays(SUGGEST_DAYS) else maxOf(anchor.minusDays(SUGGEST_DAYS), today)
    val to = anchor.plusDays(SUGGEST_DAYS)
    // días que ya están en un cambio (no se vuelven a ofrecer)
    val busy = HashMap<Int, MutableSet<String>>()
    for (sw in swaps) {
        val raw = org.json.JSONObject(sw.raw)
        fun dates(k: String) = raw.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("date")?.ifEmpty { null } } }.orEmpty()
        val extra = dates("targets") + dates("prev")
        if (extra.isNotEmpty()) busy.getOrPut(sw.personA) { mutableSetOf() } += extra
        fun ids(k: String) = raw.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optInt(it) } }.orEmpty()
        for ((pid, list) in listOf(sw.personA to ids("ids_a"), sw.personB to ids("ids_b"))) {
            list.mapNotNull { id -> assignments.firstOrNull { it.id == id }?.date }.forEach { busy.getOrPut(pid) { mutableSetOf() } += it }
        }
    }
    fun tooLate(r: XRow): Boolean {
        if (allowPast || r.start == null) return false
        val (h, m) = r.start.split(":").map { it.toInt() }
        val start = LocalDate.parse(r.date).atTime(h, m)
        if (now.isBefore(start.minusHours(1))) return false
        var end: java.time.LocalDateTime? = null
        if (r.end != null) {
            val (eh, em) = r.end.split(":").map { it.toInt() }
            end = start.withHour(eh).withMinute(em)
            if (eh <= h && (eh != h || em <= m)) end = end.plusDays(1)
        }
        if (end != null && !now.isBefore(end)) return false
        return true
    }
    val result = mutableListOf<Pair<SwapSuggestion, Int>>()
    for (pb in people.filter { it.id != personA }.sortedBy { it.id }.filter { personB == null || it.id == personB }) {
        // los días en los que esa persona está de permiso o incapacidad no se ofrecen
        val fuera = (if (targetDate != null) x.awayDays(pb.id, LocalDate.parse(targetDate), LocalDate.parse(targetDate)) else x.awayDays(pb.id, from, to)).keys
        val rows = assignments.filter { a ->
            a.personId == pb.id && a.date !in fuera && shift(a.shiftId)?.let { s ->
                s.group in SWAPPABLE &&
                    if (targetDate != null) a.date == targetDate
                    else a.date >= from.toString() && a.date <= to.toString()
            } == true
        }.sortedWith(compareBy({ it.date }, { it.id })).mapNotNull(x::row)
        val combos = rows.map { listOf(it) } + rows.indices.flatMap { i -> (i + 1 until rows.size).map { j -> listOf(rows[i], rows[j]) } }
        val seen = mutableSetOf<List<Int>>(); val seenResults = mutableSetOf<Triple<List<Int>, List<Int>, String?>>()
        data class V(val combo: SwapCombo, val warn: Boolean, val direct: Int, val n: Int)
        val valid = mutableListOf<V>()
        for (combo in combos) {
            val key = combo.map { it.id }.sorted()
            if (!seen.add(key)) continue
            if (combo.any { it.date in busy[pb.id].orEmpty() }) continue
            if (combo.any(::tooLate)) continue
            val hours = combo.sumOf { it.minutes }
            if (hours <= 0 || hours > 16 * 60) continue
            val v = x.validate(personA, pb.id, mine, combo, null, lenient = allowPast)
            if (!v.ok) continue
            val chosen = v.resolved ?: v.candidates[0]
            if (!seenResults.add(Triple(chosen.idsA.sorted(), chosen.idsB.sorted(), chosen.option))) continue
            val chosenRows = combo.filter { it.id in chosen.idsB }
            val groups = chosenRows.map { it.group }.sorted()
            val direct = if (groups == myGroups) 0 else if (groups.size == myGroups.size) 1 else 2
            valid += V(
                SwapCombo(chosen.idsB, chosenRows.map { SwapItem(it.date, it.abbr, it.color, it.name) }, chosenRows.sumOf { it.minutes } / 60.0,
                    chosen.note.orEmpty(), chosen.option.orEmpty(), chosen.warn24),
                chosen.warn24, direct, chosen.idsB.size,
            )
        }
        val sorted = valid.sortedWith(compareBy({ if (it.warn) 1 else 0 }, { it.direct }, { it.n })).take(6)
        if (sorted.isNotEmpty()) result += SwapSuggestion(pb.id, sorted.map { it.combo }) to sorted.minOf { it.direct }
    }
    return result.sortedBy { it.second }.map { it.first }
}
