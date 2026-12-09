package dev.shifter.mobile

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

/**
 * Estadísticas extra de un rango de fechas [start, endExcl) (un mes o un año): días por día de la semana,
 * fines de semana, noches, rachas, asuetos trabajados, horas, cambios de turno y saldo.
 * Días con No trabajado o Permiso no cuentan (igual que el resto de estadísticas).
 */
class RangeStats(val data: ShifterState, val start: LocalDate, val endExcl: LocalDate) {
    private val s = start.toString()
    private val e = endExcl.toString()
    private val byPerson: Map<Int, Map<String, List<Assignment>>> =
        data.assignments.filter { it.date >= s && it.date < e }.groupBy { it.personId }.mapValues { (_, l) -> l.groupBy { it.date } }

    private fun g(a: Assignment) = data.shift(a.shiftId)?.group.orEmpty()
    /** Un asueto suelto, sin ningún turno ese día, no es un día de esa persona: no cuenta en nada. */
    private fun soloAsueto(l: List<Assignment>) = l.isNotEmpty() && l.all { g(it) == "asueto" }
    private fun skip(l: List<Assignment>) = soloAsueto(l) || l.any { g(it) in setOf("notrabajado", "permiso", "promocion") }
    private fun works(l: List<Assignment>) = !skip(l) && l.none { g(it) == "incapacidad" } &&
        l.any { data.shift(it.shiftId)?.let { s -> !s.isOff && s.group in setOf("mañana", "tarde", "noche") } == true }
    private fun off(l: List<Assignment>) = l.isNotEmpty() && !skip(l) && !works(l)

    private fun days(pid: Int) = byPerson[pid].orEmpty()
    private fun eachDay(): Sequence<LocalDate> = generateSequence(start) { it.plusDays(1) }.takeWhile { it < endExcl }

    /** Días trabajados por día de la semana (lunes = 0). */
    fun weekdays(pid: Int): IntArray {
        val out = IntArray(7)
        days(pid).forEach { (d, l) -> if (works(l)) out[LocalDate.parse(d).dayOfWeek.value - 1]++ }
        return out
    }

    fun worked(pid: Int) = days(pid).count { (_, l) -> works(l) }
    fun offDays(pid: Int) = days(pid).count { (_, l) -> off(l) }
    fun nights(pid: Int) = nightDays(pid).size
    fun weekendDays(pid: Int) = weekendDayList(pid).size

    /** Qué días fueron: para poder verlos, no solo contarlos. */
    fun nightDays(pid: Int): List<String> =
        days(pid).filterValues { works(it) && it.any { a -> g(a) == "noche" } }.keys.sorted()

    fun weekendDayList(pid: Int): List<String> =
        days(pid).filter { (d, l) -> works(l) && LocalDate.parse(d).dayOfWeek in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }
            .keys.sorted()
    fun asuetosWorked(pid: Int) = days(pid).count { (_, l) -> works(l) && l.any { g(it) == "asueto" } }
    fun notWorked(pid: Int) = days(pid).count { (_, l) -> l.any { g(it) == "notrabajado" } }

    /** Minutos trabajados (horario real, también el escrito a mano). */
    fun minutes(pid: Int) = days(pid).values.filter { !skip(it) && it.none { a -> g(a) == "incapacidad" } }.sumOf { l ->
        l.sumOf { a ->
            val sh = data.shift(a.shiftId)
            if (sh == null || sh.isOff || sh.group in setOf("asueto", "incapacidad", "permiso")) 0
            else durationMinutes(a.customStart ?: sh.start, a.customEnd ?: sh.end)
        }
    }

    /** Racha más larga de días seguidos trabajando ([work]) o libres. */
    fun longestRun(pid: Int, work: Boolean): Int {
        val d = days(pid)
        var best = 0; var run = 0
        for (day in eachDay()) {
            val l = d[day.toString()].orEmpty()
            val hit = if (work) works(l) else off(l)
            run = if (hit) run + 1 else 0
            best = maxOf(best, run)
        }
        return best
    }

    /**
     * Cambios de turno de la persona con algún día en el rango. Un ajuste propio (persona A = B)
     * no es un cambio: eso lo mueve la jefa, no se cambió con nadie.
     */
    fun swaps(pid: Int) = data.swaps.count { sw ->
        sw.personA != sw.personB && (sw.personA == pid || sw.personB == pid) && sw.status != "rechazado" &&
            (sw.itemsA + sw.itemsB + sw.prev).any { it.date >= s && it.date < e }
    }

    /** Saldo de horas anotado en el rango (+ se le deben, − debe). */
    fun saldo(pid: Int) = data.balance.filter { it.personId == pid && it.date >= s && it.date < e }.sumOf { it.minutes }

    /** Horas por semana del calendario (filas S1, S2…), solo días del rango. */
    fun weeklyMinutes(pid: Int, firstDay: DayOfWeek): List<Pair<String, Int>> {
        val out = mutableListOf<Pair<String, Int>>()
        var cur = start
        var n = 1
        while (cur < endExcl) {
            var end = cur
            while (end.plusDays(1) < endExcl && end.plusDays(1).dayOfWeek != firstDay) end = end.plusDays(1)
            val week = RangeStats(data, cur, end.plusDays(1)).minutes(pid)
            out += "S$n (${cur.dayOfMonth}–${end.dayOfMonth})" to week
            cur = end.plusDays(1); n++
        }
        return out
    }

    companion object {
        fun month(data: ShifterState, ym: YearMonth) = RangeStats(data, ym.atDay(1), ym.plusMonths(1).atDay(1))
        fun year(data: ShifterState, year: Int) = RangeStats(data, LocalDate.of(year, 1, 1), LocalDate.of(year + 1, 1, 1))
    }
}
