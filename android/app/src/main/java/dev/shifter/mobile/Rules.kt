package dev.shifter.mobile

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

// Mismas reglas que la web (payDayForMonth / meetingDayForMonth / matchScore en app.js).

private fun ShifterState.monthSetting(base: String, ym: YearMonth): Int? {
    val ov = settings["${base}_%04d-%02d".format(ym.year, ym.monthValue)]
    val raw = if (!ov.isNullOrEmpty()) ov else settings[base]
    return raw?.trim()?.toIntOrNull()
}

/** Día de pago efectivo: el configurado (22 por defecto); si cae en domingo se adelanta al viernes. */
fun ShifterState.payDay(ym: YearMonth): LocalDate? {
    val pd = monthSetting("pay_day", ym) ?: 22
    if (pd !in 1..31) return null
    val d = ym.atDay(minOf(pd, ym.lengthOfMonth()))
    return if (d.dayOfWeek == DayOfWeek.SUNDAY) d.minusDays(2) else d
}

/** Reunión: día fijo si se configuró (1–31); si no, el último viernes del mes. */
fun ShifterState.meetingDay(ym: YearMonth): LocalDate {
    val md = monthSetting("meeting_day", ym) ?: 0
    if (md in 1..31) return ym.atDay(minOf(md, ym.lengthOfMonth()))
    var d = ym.atEndOfMonth()
    while (d.dayOfWeek != DayOfWeek.FRIDAY) d = d.minusDays(1)
    return d
}

fun ShifterState.hasCustom(base: String, ym: YearMonth): Boolean =
    !settings["${base}_%04d-%02d".format(ym.year, ym.monthValue)].isNullOrEmpty()

enum class CompareMode { Shifts, Free }

private val FREE_GROUPS = setOf("libre", "asueto", "vacacion", "notrabajado", "promocion", "incapacidad", "descanso")
private val WORK_GROUPS = setOf("mañana", "tarde", "noche")

private fun ShifterState.interval(a: Assignment): IntRange? {
    val s = shift(a.shiftId) ?: return null
    if (s.group == "asueto") return null
    fun mins(t: String?) = t?.split(":")?.takeIf { it.size == 2 }?.let { (h, m) -> (h.toIntOrNull() ?: return null) * 60 + (m.toIntOrNull() ?: return null) }
    val st = mins(a.customStart ?: s.start) ?: return null
    var en = mins(a.customEnd ?: s.end) ?: return null
    if (en <= st) en += 1440
    return st..en
}

/**
 * Horas de la persona ese día, en minutos desde la medianoche: la noche de ayer entra con
 * números negativos (empieza en −540 = ayer 15:00 y sale hoy en 420 = 07:00).
 */
private fun ShifterState.matchIntervals(pid: Int, date: String): List<Pair<Int, Int>> {
    val out = mutableListOf<Pair<Int, Int>>()
    fun add(a: Assignment, shiftBack: Boolean) {
        if (shift(a.shiftId)?.group == "notrabajado") return
        val iv = interval(a) ?: return
        if (shiftBack) { if (iv.last > 1440) out += (iv.first - 1440) to (iv.last - 1440) } else out += iv.first to iv.last
    }
    of(pid, date).forEach { add(it, false) }
    val prev = runCatching { LocalDate.parse(date).minusDays(1).toString() }.getOrNull() ?: return out
    of(pid, prev).forEach { add(it, true) }
    return out
}

/**
 * 3 = coincide, 2 = parcial, 1 = no coincide, null = sin comparación.
 * Verde: entran a la misma hora. Amarillo: se cruzan, aunque sea solo el relevo (uno sale
 * cuando el otro entra, contando la noche que termina esta mañana). Rojo: ni se ven.
 */
fun ShifterState.matchScore(personId: Int, others: Collection<Int>, date: String, mode: CompareMode): Int? {
    val ids = others.filter { it != personId }
    if (ids.isEmpty()) return null
    fun list(pid: Int) = of(pid, date)
    // quien no trabaja ese día está tan libre como quien tiene Libre: para coincidir cuenta igual
    fun grupoLibre(a: Assignment) = shift(a.shiftId)?.group?.let { if (it == "notrabajado") "libre" else it }
    val aps = list(personId)
    var cell = 3
    for (id in ids) {
        val bps = list(id)
        if (aps.isEmpty() || bps.isEmpty()) { cell = minOf(cell, 1); continue }
        var best = 1
        if (mode == CompareMode.Free) {
            fun hasWork(l: List<Assignment>) = l.any { a -> shift(a.shiftId)?.let { !it.isOff && it.group in WORK_GROUPS } == true }
            if (!hasWork(aps) && !hasWork(bps)) {
                val ga = aps.mapNotNull { grupoLibre(it) }.filter { it in FREE_GROUPS }.toSet()
                val gb = bps.mapNotNull { grupoLibre(it) }.filter { it in FREE_GROUPS }.toSet()
                if (ga.isNotEmpty() && gb.isNotEmpty()) best = if (ga.any { it in gb }) 3 else 2
            }
        } else {
            val mine = matchIntervals(personId, date)
            for (ia in mine) for (ib in matchIntervals(id, date)) {
                when {
                    ia.first == ib.first -> best = 3
                    minOf(ia.second, ib.second) >= maxOf(ia.first, ib.first) -> best = maxOf(best, 2)
                }
            }
        }
        cell = minOf(cell, best)
    }
    return cell
}

/** Próxima fecha a contar (payTarget/meetTarget de la web): si la de este mes ya pasó, la del mes siguiente. */
data class Target(val date: LocalDate, val rolled: Boolean)

fun ShifterState.payTarget(ym: YearMonth, today: LocalDate = LocalDate.now()): Target? {
    val eff = payDay(ym) ?: return null
    if (!eff.isBefore(today)) return Target(eff, false)
    return payDay(ym.plusMonths(1))?.let { Target(it, true) } ?: Target(eff, false)
}

fun ShifterState.meetTarget(ym: YearMonth, today: LocalDate = LocalDate.now()): Target {
    val eff = meetingDay(ym)
    return if (!eff.isBefore(today)) Target(eff, false) else Target(meetingDay(ym.plusMonths(1)), true)
}

/** Turnos (Mañana/Tarde/Noche) de la persona desde hoy hasta [target] incluido (turnsUntilDate). */
fun ShifterState.turnsUntil(personId: Int, target: LocalDate, today: LocalDate = LocalDate.now()): Int {
    if (target.isBefore(today)) return 0
    val from = today.toString()
    val to = target.toString()
    return assignments.filter { it.personId == personId && it.date >= from && it.date <= to && shift(it.shiftId)?.group in setOf("mañana", "tarde", "noche") }
        .map { it.date }.toSet().size
}

/** Día de pago configurado para el mes (sin trasladar), para el campo editable. */
fun ShifterState.payDayConfigured(ym: YearMonth): Int {
    val ov = settings["pay_day_%04d-%02d".format(ym.year, ym.monthValue)]
    return (if (!ov.isNullOrEmpty()) ov else settings["pay_day"])?.toIntOrNull() ?: 22
}

fun ShifterState.meetingDayConfigured(ym: YearMonth): Int {
    val ov = settings["meeting_day_%04d-%02d".format(ym.year, ym.monthValue)]
    return (if (!ov.isNullOrEmpty()) ov else settings["meeting_day"])?.toIntOrNull() ?: 0
}
