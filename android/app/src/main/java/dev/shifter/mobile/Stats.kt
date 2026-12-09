package dev.shifter.mobile

import java.time.YearMonth

data class MonthSummary(val worked: Int, val off: Int, val hours: Double, val nights: Int)

/** Minutos entre "HH:MM" inicio y fin; si el fin es menor cruza medianoche (Noche 15:00–07:00). */
fun durationMinutes(start: String?, end: String?): Int {
    fun mins(t: String?) = t?.split(":")?.takeIf { it.size == 2 }?.let { (h, m) ->
        (h.toIntOrNull() ?: return@let null) * 60 + (m.toIntOrNull() ?: return@let null)
    }
    val s = mins(start) ?: return 0
    val e = mins(end) ?: return 0
    return if (e > s) e - s else e + 24 * 60 - s
}

/** «CD/PR», «CD PR» o «CD, PR»: las asignaciones de un mismo día, una por una. */
fun taskParts(task: String): List<String> =
    task.uppercase().split(Regex("""[\s/,+]+""")).map { it.trim() }.filter { it.isNotEmpty() }

/** Como se escribe una asignación de varias letras en el calendario: «CD PR» → «CD/PR». */
fun taskLabel(task: String): String = taskParts(task).joinToString("/")

/**
 * Lo que se escribe en el bloque de un turno. El asueto guarda en su asignación si es nacional o
 * institucional: eso es solo del backend, nunca se muestra (en el calendario solo se ve la A).
 */
fun shownTask(group: String, task: String): String = if (group == "asueto") "" else taskLabel(task)

fun ShifterState.hoursOf(a: Assignment): Double {
    val s = shift(a.shiftId) ?: return 0.0
    if (s.isOff || s.group in setOf("asueto", "incapacidad", "permiso")) return 0.0
    return durationMinutes(a.customStart ?: s.start, a.customEnd ?: s.end) / 60.0
}

/** Grupos que mandan en el día: ese día no se trabaja, así que no suma horas. */
val AWAY_DAY_GROUPS = setOf("permiso", "incapacidad", "notrabajado", "promocion")

/** Turnos que no son trabajo de verdad: lo que se escriba en ellos no cuenta como asignación. */
val MARKER_GROUPS = setOf("asueto", "incapacidad", "permiso")

/**
 * Horas de una persona en un día. Un permiso, una incapacidad o un «no trabajado» mandan en el día:
 * el turno que cubren no se trabaja, así que ese día son 0 horas.
 */
fun ShifterState.dayHours(personId: Int, date: String): Double {
    val list = of(personId, date)
    if (list.any { shift(it.shiftId)?.group in AWAY_DAY_GROUPS }) return 0.0
    return list.sumOf { hoursOf(it) }
}

fun ShifterState.summary(personId: Int, month: YearMonth): MonthSummary {
    var worked = 0
    var off = 0
    var hours = 0.0
    var nights = 0
    for (day in 1..month.lengthOfMonth()) {
        val list = of(personId, month.atDay(day).toString())
        if (list.isEmpty()) continue
        // No trabajado / Permiso: el día no cuenta ni como trabajado ni como libre (igual que la web)
        if (list.any { shift(it.shiftId)?.group in setOf("notrabajado", "permiso", "promocion") }) continue
        // Asueto suelto, sin turno ese día: no hubo asignación, así que no cuenta ni como libre
        if (list.all { shift(it.shiftId)?.group == "asueto" }) continue
        // Incapacidad: manda en el día. El turno que cubre no se trabaja, así que no suma horas
        // ni día trabajado; cuenta como libre, igual que en la web y en el Resumen.
        if (list.any { shift(it.shiftId)?.group == "incapacidad" }) { off++; continue }
        val working = list.filter { a -> shift(a.shiftId)?.let { !it.isOff && it.group != "asueto" } == true }
        if (working.isNotEmpty()) worked++ else off++
        if (working.any { shift(it.shiftId)?.group == "noche" }) nights++
        hours += working.sumOf { hoursOf(it) }
    }
    return MonthSummary(worked, off, hours, nights)
}

/** Conteo de un valor en el mes, el año y en total (como las tablas de la web). */
data class Counts(val month: Int, val year: Int, val total: Int)

private fun countBy(list: List<Assignment>, month: YearMonth, key: (Assignment) -> String?): Map<String, Counts> =
    countEach(list, month) { a -> key(a)?.let { listOf(it) } ?: emptyList() }

/** Como countBy, pero un mismo día puede sumar a varias claves (un «CD/PR» cuenta en CD y en PR). */
private fun countEach(list: List<Assignment>, month: YearMonth, keys: (Assignment) -> List<String>): Map<String, Counts> {
    val m = "%04d-%02d".format(month.year, month.monthValue)
    val y = "%04d".format(month.year)
    val acc = HashMap<String, IntArray>()
    for (a in list) {
        for (k in keys(a).distinct()) {
            val c = acc.getOrPut(k) { IntArray(3) }
            if (a.date.startsWith(m)) c[0]++
            if (a.date.startsWith(y)) c[1]++
            c[2]++
        }
    }
    return acc.mapValues { (_, c) -> Counts(c[0], c[1], c[2]) }
}

/**
 * Lo de una persona que cuenta en las tablas: un permiso, una incapacidad o un «no trabajado» mandan
 * en el día, así que el turno y las asignaciones que tapan no se cuentan (el permiso sí, para poder
 * ver cuántos días fueron). Igual que en la web.
 */
private fun ShifterState.countable(personId: Int): List<Assignment> {
    val mine = assignments.filter { it.personId == personId }
    val away = mine.filter { shift(it.shiftId)?.group in AWAY_DAY_GROUPS }.map { it.date }.toSet()
    return mine.filter { it.date !in away || shift(it.shiftId)?.group in AWAY_DAY_GROUPS }
}

/** Turnos de una persona, por nombre de turno, en el orden de la barra. */
fun ShifterState.shiftCounts(personId: Int, month: YearMonth): List<Pair<Shift, Counts>> {
    val counts = countBy(countable(personId), month) { shift(it.shiftId)?.id?.toString() }
    return pickerShifts.mapNotNull { s -> counts[s.id.toString()]?.let { s to it } }
}

/**
 * Asignaciones de una persona. La letra escrita en un Libre o un Descanso es solo una nota (el día
 * de un cambio: dice de qué iba el turno que se dio), así que no cuenta, igual que en la web.
 */
fun ShifterState.taskCounts(personId: Int, month: YearMonth): List<Pair<String, Counts>> =
    countEach(countable(personId).filter { a -> shift(a.shiftId)?.let { !it.isOff && it.group !in MARKER_GROUPS } == true }, month) {
        // la CAP es una capacitación, no un puesto: no cuenta en las estadísticas
        taskParts(it.task).filter { c -> c != "CAP" }
    }.toList().sortedByDescending { it.second.total }

data class TeamRow(val person: Person, val summary: MonthSummary)

fun ShifterState.team(month: YearMonth): List<TeamRow> =
    people.map { TeamRow(it, summary(it.id, month)) }.sortedByDescending { it.summary.hours }
