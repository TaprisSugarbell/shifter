package dev.shifter.mobile

import java.time.LocalDate

/**
 * Días con un cambio aplicado de la persona (con otra persona o «Solo yo") → lo que tenía antes.
 * El calendario lo dibuja como la web: turno nuevo arriba y el de antes abajo.
 */
fun ShifterState.appliedBefore(personId: Int): Map<String, List<SwapItem>> {
    val out = HashMap<String, MutableList<SwapItem>>()
    val libre = shifts.filter { it.group == "libre" }.minByOrNull { it.id }
    val descanso = shifts.filter { it.group == "descanso" }.minByOrNull { it.id }
    for (sw in swaps) {
        if (sw.status != "aprobado") continue
        if (!sw.hasReceiver) {
            if (sw.personA != personId) continue
            sw.prev.forEach { out.getOrPut(it.date) { mutableListOf() } += it }
            continue
        }
        val (gave, got) = when (personId) {
            sw.personA -> sw.itemsA to sw.itemsB
            sw.personB -> sw.itemsB to sw.itemsA
            else -> continue
        }
        gave.forEach { out.getOrPut(it.date) { mutableListOf() } += it }
        // recibió un turno en un día que tenía libre
        if (libre != null) got.forEach { if (it.date !in out) out[it.date] = mutableListOf(SwapItem(it.date, libre.abbr, libre.color, libre.name)) }
        // el Descanso que impone una Noche: al dar la Noche, el día siguiente dejó de ser Descanso
        // (quedó Libre) y al recibirla pasó a serlo. Ese día también cambió, así que lleva su ⇄
        // y debajo lo que tenía antes, igual que en la web.
        val groupOfAbbr = { abbr: String -> shifts.firstOrNull { it.abbr == abbr }?.group.orEmpty() }
        fun nextDay(d: String) = LocalDate.parse(d).plusDays(1).toString()
        fun groupsOn(d: String) = of(personId, d).mapNotNull { shift(it.shiftId)?.group }
        if (descanso != null) gave.filter { groupOfAbbr(it.abbr) == "noche" }.forEach {
            val nxt = nextDay(it.date)
            val now = groupsOn(nxt)
            if (nxt !in out && "descanso" !in now && now.none { g -> g in SWAPPABLE }) {
                out[nxt] = mutableListOf(SwapItem(nxt, descanso.abbr, descanso.color, descanso.name))
            }
        }
        if (libre != null) got.filter { groupOfAbbr(it.abbr) == "noche" }.forEach {
            val nxt = nextDay(it.date)
            if (nxt !in out && "descanso" in groupsOn(nxt)) {
                out[nxt] = mutableListOf(SwapItem(nxt, libre.abbr, libre.color, libre.name))
            }
        }
    }
    // solo si cambió algo: si lo de antes es lo mismo que hay ahora, no se dibuja
    return out.filter { (date, before) ->
        val now = of(personId, date).mapNotNull { shift(it.shiftId)?.abbr }.toSet()
        before.map { it.abbr }.toSet() != now
    }
}

/** Saldo de horas acumulado y las anotaciones que siguen abiertas (desde la última vez que quedó en 0). */
data class BalanceInfo(val total: Int, val open: List<BalanceEntry>)

/** Saldo de la persona antes de [endExclusive] (null = todo), igual que balanceUpTo() de la web. */
fun ShifterState.balanceUpTo(personId: Int, endExclusive: String? = null): BalanceInfo {
    var total = 0
    var open = mutableListOf<BalanceEntry>()
    balance.filter { it.personId == personId && (endExclusive == null || it.date < endExclusive) }
        .sortedWith(compareBy({ it.date }, { it.id }))
        .forEach {
            total += it.minutes
            open += it
            if (total == 0) open = mutableListOf()
        }
    return BalanceInfo(total, open)
}

fun ShifterState.balanceOn(personId: Int, date: String): Int =
    balance.filter { it.personId == personId && it.date == date }.sumOf { it.minutes }

/** "+8 h", "−4.5 h" */
fun fmtSaldo(minutes: Int): String {
    val h = kotlin.math.abs(minutes) / 60.0
    val n = if (h % 1.0 == 0.0) "%.0f".format(h) else "%.1f".format(h)
    return (if (minutes > 0) "+" else if (minutes < 0) "−" else "") + "$n h"
}

/** "le deben 8 h", "debe 8 h", "al día" */
fun saldoPhrase(minutes: Int): String = when {
    minutes > 0 -> "le deben ${fmtSaldo(minutes).removePrefix("+")}"
    minutes < 0 -> "debe ${fmtSaldo(-minutes).removePrefix("+")}"
    else -> "al día"
}

private fun ShifterState.workMinutes(shiftId: Int): Int {
    val s = shift(shiftId) ?: return 0
    if (s.isOff || s.group in setOf("asueto", "incapacidad", "permiso", "notrabajado")) return 0
    return durationMinutes(s.start, s.end)
}

/**
 * Vista previa del saldo de un ajuste propio, como lo calcula la PC: horas que quedan − horas que había.
 * Una Noche deja el día siguiente en Descanso, así que también resta lo que hubiera ese día.
 */
fun ShifterState.ownAdjustDelta(personId: Int, dayShifts: Map<String, Int>): Int {
    fun workOn(date: String) = of(personId, date)
        .filter { shift(it.shiftId)?.group !in setOf("asueto", "incapacidad", "permiso") }
        .sumOf { workMinutes(it.shiftId) }
    var delta = 0
    for ((date, sid) in dayShifts) {
        delta += workMinutes(sid) - workOn(date)
        if (shift(sid)?.group == "noche") {
            val next = LocalDate.parse(date).plusDays(1).toString()
            if (next !in dayShifts) delta -= workOn(next)
        }
    }
    return delta
}
