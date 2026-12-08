package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/**
 * Interinatos (beta): los contratos temporales de cada quien, con su fecha de inicio y de fin.
 *
 * Se guardan en la opción «interinatos» (la misma que la web, en interinatos.js), así que viajan
 * con la sincronización. No tocan el calendario ni las cuentas de Finanzas: solo dicen de cuándo a
 * cuándo estuvo contratada la persona, a quién cubre, y qué días faltan por pintar.
 */
object Interinatos {

    /** Grupos que dejan libre a alguien: a esa persona se le puede estar cubriendo. */
    val AUSENCIAS = setOf("vacacion", "permiso", "incapacidad", "notrabajado")

    val TIPOS = listOf("interinato" to "Interinato", "contrato" to "Contrato", "nombramiento" to "Nombramiento")
    val MOTIVOS = listOf(
        "" to "Sin decir", "maternidad" to "Maternidad", "permiso" to "Permiso", "vacacion" to "Vacación",
        "incapacidad" to "Incapacidad", "plaza" to "Plaza vacante", "contrato" to "Contrato propio",
    )

    data class Interinato(
        val start: String,
        val end: String,
        val kind: String = "interinato",
        val reason: String = "",
        val coversId: Int? = null,
        val coversName: String = "",
        val note: String = "",
    )

    /** Lo que no cuadra en un interinato: días sin pintar, «No trabajado» dentro, periodos que se pisan. */
    sealed interface Issue {
        data class Falta(val index: Int, val days: List<String>) : Issue
        data class NoTrabajado(val index: Int, val days: List<String>) : Issue
        data class Pisa(val index: Int) : Issue
        data class Fuera(val days: List<String>) : Issue
    }

    /** Días que no son de contrato: el «No trabajado» lo dice, y el asueto lo tiene todo el equipo. */
    private val FUERA_DE_CONTRATO = setOf("notrabajado", "asueto")

    fun enabled(settings: Map<String, String>) = settings["interinatos_beta"] == "1"

    // --- guardado ---

    private fun raw(settings: Map<String, String>): JSONObject =
        runCatching { JSONObject(settings["interinatos"].orEmpty().ifEmpty { "{}" }) }.getOrElse { JSONObject() }

    fun of(settings: Map<String, String>, personId: Int): List<Interinato> {
        val arr = raw(settings).optJSONArray(personId.toString()) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val start = o.optString("start")
            val end = o.optString("end")
            if (start.isEmpty() || end.isEmpty()) return@mapNotNull null
            Interinato(
                start = start, end = end,
                kind = o.optString("kind").ifEmpty { "interinato" },
                reason = o.optString("reason"),
                coversId = o.optInt("covers_id", 0).takeIf { it > 0 },
                coversName = o.optString("covers_name"),
                note = o.optString("note"),
            )
        }.sortedBy { it.start }
    }

    /** El valor nuevo de la opción «interinatos» con esa lista puesta a esa persona. */
    fun with(settings: Map<String, String>, personId: Int, list: List<Interinato>): String {
        val all = raw(settings)
        val clean = list.filter { it.start.isNotEmpty() && it.end.isNotEmpty() }.sortedBy { it.start }
        if (clean.isEmpty()) {
            all.remove(personId.toString())
        } else {
            all.put(personId.toString(), JSONArray(clean.map { i ->
                JSONObject().apply {
                    put("start", i.start)
                    put("end", i.end)
                    put("kind", i.kind)
                    if (i.reason.isNotEmpty()) put("reason", i.reason)
                    i.coversId?.let { put("covers_id", it) }
                    if (i.coversName.isNotEmpty()) put("covers_name", i.coversName)
                    if (i.note.isNotEmpty()) put("note", i.note)
                }
            }))
        }
        return all.toString()
    }

    // --- fechas ---

    /** El día siguiente a uno (para encadenar un interinato con el anterior). */
    fun dayAfter(iso: String): String =
        runCatching { LocalDate.parse(iso).plusDays(1).toString() }.getOrElse { iso }

    fun days(start: String, end: String): List<String> {
        val a = runCatching { LocalDate.parse(start) }.getOrNull() ?: return emptyList()
        val b = runCatching { LocalDate.parse(end) }.getOrNull() ?: return emptyList()
        if (b < a) return emptyList()
        return generateSequence(a) { it.plusDays(1) }.takeWhile { it <= b }.map { it.toString() }.toList()
    }

    /** «4 meses (122 días)» o «21 días»: lo que dura, para leerlo de un vistazo. */
    fun duration(start: String, end: String): String {
        val n = days(start, end).size
        if (n == 0) return ""
        if (n < 45) return "$n día${if (n == 1) "" else "s"}"
        val meses = Math.round(n / 30.44).toInt()
        return "$meses mes${if (meses == 1) "" else "es"} ($n días)"
    }

    private val MESES = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto",
        "septiembre", "octubre", "noviembre", "diciembre")

    fun fmtDate(iso: String): String {
        val d = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return iso
        return "${d.dayOfMonth} de ${MESES[d.monthValue - 1]} de ${d.year}"
    }

    // --- lo que se saca del calendario ---

    private fun groupsBy(data: ShifterState, personId: Int): Map<String, Set<String>> =
        data.assignments.filter { it.personId == personId }
            .groupBy { it.date }
            .mapValues { (_, l) -> l.mapNotNull { data.shift(it.shiftId)?.group }.toSet() }

    /**
     * Días que cuentan como de contrato: tienen turno, libre, descanso, vacación, permiso o
     * incapacidad. Un día «No trabajado» dice justo lo contrario, y un día que solo es asueto no
     * dice nada: el asueto se le pone a todo el equipo, esté o no contratada la persona.
     */
    fun paintedDates(data: ShifterState, personId: Int): List<String> =
        groupsBy(data, personId).filterValues { (it - FUERA_DE_CONTRATO).isNotEmpty() }.keys.sorted()

    /** Días en los que esa persona solo tiene asueto: ni dicen que hay contrato ni lo cortan. */
    fun neutralDates(data: ShifterState, personId: Int): Set<String> =
        groupsBy(data, personId).filterValues { it.isNotEmpty() && it.all { g -> g == "asueto" } }.keys

    /**
     * Rachas de días de contrato seguidos: cada una es un interinato que proponer. Un hueco sin
     * pintar o un «No trabajado» la corta; un permiso o una incapacidad no, y un día que solo es
     * asueto tampoco: ese lo tiene todo el equipo, así que la racha sigue por encima de él.
     */
    fun runs(data: ShifterState, personId: Int): List<Pair<String, String>> {
        val neutral = neutralDates(data, personId)
        val out = mutableListOf<MutableList<String>>()
        var prev: LocalDate? = null
        for (ds in paintedDates(data, personId)) {
            val d = runCatching { LocalDate.parse(ds) }.getOrNull() ?: continue
            val sigue = prev != null && generateSequence(prev.plusDays(1)) { it.plusDays(1) }
                .takeWhile { it < d }.all { it.toString() in neutral }
            if (sigue) out.last()[1] = ds else out += mutableListOf(ds, ds)
            prev = d
        }
        return out.map { it[0] to it[1] }
    }

    data class Candidate(val personId: Int, val days: Int, val groups: Set<String>)

    /** Personas ausentes dentro del periodo: a esas se les puede estar cubriendo. */
    fun coverCandidates(data: ShifterState, personId: Int, start: String, end: String): List<Candidate> =
        data.assignments
            .filter { it.personId != personId && it.date >= start && it.date <= end && data.shift(it.shiftId)?.group in AUSENCIAS }
            .groupBy { it.personId }
            .map { (pid, l) -> Candidate(pid, l.map { it.date }.distinct().size, l.mapNotNull { data.shift(it.shiftId)?.group }.toSet()) }
            .sortedByDescending { it.days }

    /** Avisos: días sin pintar dentro de un interinato, periodos que se pisan y días pintados fuera. */
    fun issues(data: ShifterState, personId: Int, list: List<Interinato>): List<Issue> {
        if (list.isEmpty()) return emptyList()
        val groups = groupsBy(data, personId)
        val painted = paintedDates(data, personId).toSet()
        val out = mutableListOf<Issue>()
        list.forEachIndexed { k, i ->
            val dentro = days(i.start, i.end).filter { it !in painted }
            // un día solo con asueto no es un hueco: ese día no se trabaja y lo tiene todo el equipo
            val falta = dentro.filter { groups[it].isNullOrEmpty() }
            val nt = dentro.filter { "notrabajado" in groups[it].orEmpty() }
            if (falta.isNotEmpty()) out += Issue.Falta(k, falta)
            if (nt.isNotEmpty()) out += Issue.NoTrabajado(k, nt)
            val prev = list.getOrNull(k - 1)
            if (prev != null && i.start <= prev.end) out += Issue.Pisa(k)
        }
        val fuera = painted.filter { d -> list.none { d >= it.start && d <= it.end } }.sorted()
        if (fuera.isNotEmpty()) out += Issue.Fuera(fuera)
        return out
    }

    /** «1/01 → 28/02, 11/03 → 31/03…»: muchos días sueltos se leen mejor por rachas. */
    fun rangeList(days: List<String>, bridge: Set<String> = emptySet()): String {
        if (days.size <= 3) return dayList(days)
        val rangos = mutableListOf<MutableList<String>>()
        var prev: LocalDate? = null
        for (ds in days.sorted()) {
            val d = runCatching { LocalDate.parse(ds) }.getOrNull() ?: continue
            val sigue = prev != null && generateSequence(prev.plusDays(1)) { it.plusDays(1) }
                .takeWhile { it < d }.all { it.toString() in bridge }
            if (sigue) rangos.last()[1] = ds else rangos += mutableListOf(ds, ds)
            prev = d
        }
        val corto = { d: String -> "${d.substring(8).trimStart('0')}/${d.substring(5, 7)}" }
        val txt = rangos.take(4).joinToString(", ") { (a, b) -> if (a == b) corto(a) else "${corto(a)} → ${corto(b)}" }
        return if (rangos.size > 4) "$txt… (${days.size} días en ${rangos.size} rachas)" else "$txt (${days.size} días)"
    }

    /** «03/01, 04/01… (12 días)»: los días que faltan, sin llenar la pantalla. */
    fun dayList(days: List<String>): String {
        val show = days.take(8).joinToString(", ") { "${it.substring(8)}/${it.substring(5, 7)}" }
        return if (days.size > 8) "$show… (${days.size} días)" else show
    }
}
