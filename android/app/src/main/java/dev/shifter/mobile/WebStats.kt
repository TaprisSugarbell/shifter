package dev.shifter.mobile

import java.time.LocalDate
import java.time.YearMonth

/** Periodos de las tablas de Estadísticas de la web. */
enum class Period { Month, Interval, Year, Total }

/** Combinaciones de asignaciones (COMBOS en app.js). */
val COMBOS = linkedMapOf(
    "FG+I" to listOf("FG", "I"),
    "K+H+E" to listOf("K", "H", "E"),
    "C+I" to listOf("C", "I"),
    "B+J" to listOf("B", "J"),
    "A+K" to listOf("A", "K"),
)

private val LETTER_DECOMPOSE = mapOf("CD" to listOf("C", "D"), "CE" to listOf("C", "E"), "HD" to listOf("H", "D"))
private val WORK = setOf("mañana", "tarde", "noche")
val DAY_KINDS = listOf("mañana", "tarde", "noche", "completo", "24h", "otros", "libre", "vacío")

/** Recuento del mes como monthCounts() de la web: worked = unidades (Noche cuenta 2), hours en minutos. */
data class WebMonthCounts(val kinds: Map<String, Int>, val worked: Int, val minutes: Int, val total: Int)

data class Asueto(val days: Int, val minutes: Int)

/**
 * Índice de estadísticas sobre todas las asignaciones (/api/stats), con las mismas reglas que la web:
 * classifyDay, taskCountsFor, comboCountsFor, turnoCountsPeriod, asuetoStats…
 */
class StatsIndex(val data: ShifterState, val month: YearMonth, val interval: Pair<LocalDate, LocalDate>) {
    private val byPerson: Map<Int, List<Assignment>> = data.assignments.groupBy { it.personId }
    private val monthStart = month.atDay(1).toString()
    private val monthEnd = month.plusMonths(1).atDay(1).toString()
    private val ivStart = interval.first.toString()
    private val ivEnd = interval.second.toString()

    private fun group(a: Assignment) = data.shift(a.shiftId)?.group.orEmpty()
    private fun isMarker(a: Assignment) = group(a) in setOf("asueto", "incapacidad", "permiso")
    private fun isOff(a: Assignment) = data.shift(a.shiftId)?.isOff ?: true
    private fun isTaskable(a: Assignment) = data.shift(a.shiftId) != null && !isOff(a) && !isMarker(a)
    private fun minutes(a: Assignment): Int {
        val s = data.shift(a.shiftId) ?: return 0
        if (s.group == "asueto") return 0
        return durationMinutes(a.customStart ?: s.start, a.customEnd ?: s.end)
    }

    fun classifyDay(list: List<Assignment>): String {
        val groups = mutableSetOf<String>()
        var work = false; var off = false; var marker = false; var incap = false; var nt = false; var other = false
        for (a in list) {
            if (data.shift(a.shiftId) == null) continue
            val g = group(a)
            when {
                g == "incapacidad" -> incap = true
                g == "notrabajado" -> nt = true
                isOff(a) -> off = true
                isMarker(a) -> marker = true
                else -> { work = true; if (g in WORK) groups += g else other = true }
            }
        }
        if (nt) return "nt"
        if (incap) return "libre"
        if (!work) return if (off || marker) "libre" else "vacío"
        if (groups.size == 1 && !other) return groups.first()
        val key = groups.sorted().joinToString("+")
        if (key == "mañana+noche" && !other) return "24h"
        if (key == "mañana+tarde" && !other) return "completo"
        return "otros"
    }

    private fun units(list: List<Assignment>): Int = list.sumOf { a ->
        val u: Int = if (isOff(a) || isMarker(a) || data.shift(a.shiftId) == null) 0 else if (group(a) == "noche") 2 else 1
        u
    }

    private fun inPeriod(date: String, p: Period) = when (p) {
        Period.Month -> date >= monthStart && date < monthEnd
        Period.Interval -> date >= ivStart && date < ivEnd
        Period.Year -> date.startsWith("%04d-".format(month.year))
        Period.Total -> true
    }

    // las tablas de «Todos» piden lo mismo muchas veces (cada letra, por persona y por periodo):
    // se guarda lo ya calculado para no recorrer otra vez todas las asignaciones
    private val daysCache = java.util.concurrent.ConcurrentHashMap<Pair<Int, Period>, Map<String, List<Assignment>>>()
    private val countCache = java.util.concurrent.ConcurrentHashMap<Triple<Int, String, Period>, Int>()
    private val kindsCache = java.util.concurrent.ConcurrentHashMap<Pair<Int, Period>, Map<String, Int>>()
    private val monthCache = java.util.concurrent.ConcurrentHashMap<Int, WebMonthCounts>()
    private val asuetoCache = java.util.concurrent.ConcurrentHashMap<Int, Asueto>()
    private val codesCache = java.util.concurrent.ConcurrentHashMap<Int, List<String>>()
    private val awayCache = java.util.concurrent.ConcurrentHashMap<Int, Set<String>>()

    private fun days(pid: Int, p: Period): Map<String, List<Assignment>> =
        daysCache.getOrPut(pid to p) { byPerson[pid].orEmpty().filter { inPeriod(it.date, p) }.groupBy { it.date } }

    private fun skipDay(list: List<Assignment>) = list.any { group(it) in setOf("notrabajado", "permiso", "promocion") }

    fun monthCounts(pid: Int): WebMonthCounts = monthCache.getOrPut(pid) { monthCountsOf(pid) }

    private fun monthCountsOf(pid: Int): WebMonthCounts {
        val kinds = DAY_KINDS.associateWith { 0 }.toMutableMap()
        var worked = 0; var mins = 0; var total = 0
        val byDate = days(pid, Period.Month)
        for (d in 1..month.lengthOfMonth()) {
            val list = byDate[month.atDay(d).toString()].orEmpty()
            if (skipDay(list)) continue
            if (list.any { group(it) == "incapacidad" }) { kinds["libre"] = kinds["libre"]!! + 1; continue }
            total += list.count { !isOff(it) && !isMarker(it) && data.shift(it.shiftId) != null }
            mins += list.sumOf { minutes(it) }
            val k = classifyDay(list)
            kinds[k] = (kinds[k] ?: 0) + 1
            worked += units(list)
        }
        return WebMonthCounts(kinds, worked, mins, total)
    }

    /** Días de asueto trabajados del mes y horas que valen (Noche 9 h, Descanso 7 h). */
    fun asueto(pid: Int): Asueto = asuetoCache.getOrPut(pid) { asuetoOf(pid) }

    private fun asuetoOf(pid: Int): Asueto {
        var days = 0; var mins = 0
        for ((_, list) in days(pid, Period.Month)) {
            if (list.any { group(it) == "incapacidad" }) continue
            if (list.none { group(it) == "asueto" }) continue
            val co = list.firstOrNull { group(it) in setOf("mañana", "tarde", "noche", "descanso") } ?: continue
            days++
            mins += when (group(co)) { "noche" -> 9 * 60; "descanso" -> 7 * 60; else -> minutes(co) }
        }
        return Asueto(days, mins)
    }

    /** Recuento de días por tipo (mañana, noche, 24h…) en el periodo, como turnoCountsPeriod(). */
    fun dayKinds(pid: Int, p: Period): Map<String, Int> = kindsCache.getOrPut(pid to p) { dayKindsOf(pid, p) }

    private fun dayKindsOf(pid: Int, p: Period): Map<String, Int> {
        val counts = mutableMapOf("mañana" to 0, "tarde" to 0, "noche" to 0, "completo" to 0, "24h" to 0, "libre" to 0, "asueto" to 0)
        for ((_, list) in days(pid, p)) {
            if (skipDay(list)) continue
            if (list.any { group(it) == "incapacidad" }) { counts["libre"] = counts["libre"]!! + 1; continue }
            val k = classifyDay(list)
            if (k in counts) counts[k] = counts[k]!! + 1
            if (list.any { group(it) == "asueto" }) counts["asueto"] = counts["asueto"]!! + 1
        }
        return counts
    }

    fun codesOf(a: Assignment): List<String> = codesCache.getOrPut(a.id) {
        val k = a.task.trim()
        if (k.isEmpty()) emptyList() else taskParts(k).flatMap { c -> LETTER_DECOMPOSE[c] ?: listOf(c) }
    }

    private fun merged(c: String) = if (c == "F" || c == "G") "FG" else c

    val taskKeys: List<String> by lazy {
        // la CAP es una capacitación, no un puesto: no sale en las estadísticas
        data.assignments.filter(::isTaskable).flatMap { codesOf(it).map(::merged) }
            .filter { it != "CAP" }.distinct().sorted()
    }

    /** Días en los que la persona no está (permiso, incapacidad, no trabajado): no cuentan. */
    private fun awayDates(pid: Int): Set<String> = awayCache.getOrPut(pid) {
        byPerson[pid].orEmpty().filter { group(it) in setOf("incapacidad", "notrabajado", "permiso", "promocion") }.map { it.date }.toSet()
    }

    fun taskCount(pid: Int, key: String, p: Period): Int = countCache.getOrPut(Triple(pid, key, p)) {
        val excluded = awayDates(pid)
        byPerson[pid].orEmpty().count {
            inPeriod(it.date, p) && isTaskable(it) && it.date !in excluded && codesOf(it).any { c -> merged(c) == key }
        }
    }

    fun comboCount(pid: Int, members: List<String>, p: Period) = members.sumOf { taskCount(pid, it, p) }

    /** "Nombre (n)", "Varios [k] (n)" o "—", como topCell() de la web. */
    fun top(count: (Int) -> Int): String {
        val counts = data.people.map { it to count(it.id) }.filter { it.second > 0 }
        if (counts.isEmpty()) return "—"
        val max = counts.maxOf { it.second }
        val ties = counts.filter { it.second == max }
        return if (ties.size > 1) "Varios [${ties.size}] ($max)" else "${ties[0].first.display} ($max)"
    }

    companion object {
        /** Trimestre actual: intervalo por defecto de la web (fin exclusivo). */
        fun currentQuarter(today: LocalDate = LocalDate.now()): Pair<LocalDate, LocalDate> {
            val start = LocalDate.of(today.year, (today.monthValue - 1) / 3 * 3 + 1, 1)
            return start to start.plusMonths(3)
        }
    }
}

/** Igual que fmtHours() de la web: horas redondeadas. */
fun fmtMinutes(mins: Int): String = "${Math.round(mins / 60.0)}h"
