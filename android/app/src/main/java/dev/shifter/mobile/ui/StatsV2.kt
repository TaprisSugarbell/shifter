package dev.shifter.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shifter.mobile.AWAY_DAY_GROUPS
import dev.shifter.mobile.COMBOS
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.RangeStats
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.UiState
import dev.shifter.mobile.fmtMinutes
import dev.shifter.mobile.fmtSaldo
import dev.shifter.mobile.taskParts
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Estadísticas nuevas (experimental, Ajustes avanzados → «Nuevas estadísticas»).
 * Todo se calcula en el móvil con los datos que hay (con o sin PC):
 * indicadores frente a la media del equipo, mapa de días, reparto por día de la semana y por asignación,
 * equidad del equipo (horas, noches, fines de semana) y cobertura por turno.
 */
@Composable
fun StatsV2Screen(ui: UiState, vm: MainViewModel) {
    val data = ui.data
    val person = ui.person
    var period by rememberSaveable { mutableStateOf(0) } // 0 mes, 1 trimestre, 2 año, 3 todo el plan
    var pickPerson by rememberSaveable { mutableStateOf(false) }
    var top by remember { mutableStateOf<TopInfo?>(null) }
    var verPersona by remember { mutableStateOf<Int?>(null) }
    RefreshBox(vm) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (person != null) PersonButton(person, { pickPerson = true }, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                Text("BETA", Modifier.padding(start = 8.dp).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.tertiaryContainer)
                    .padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            Spacer(Modifier.height(4.dp))
            MonthBar(ui, vm)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                listOf("Mes", "Trimestre", "Año", "Total").forEachIndexed { i, l ->
                    SegmentedButton(selected = period == i, onClick = { period = i }, shape = SegmentedButtonDefaults.itemShape(i, 4)) { Text(l) }
                }
            }
            if (data == null || person == null) {
                Text("Cargando…", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            val anos = remember(data) { data.assignments.mapNotNull { it.date.take(4).toIntOrNull() }.distinct().sorted() }
            val (start, end) = periodRange(ui.month, period, anos)
            val m = remember(data, start, end) { V2Metrics(data, start, end) }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(periodLabel(ui.month, period, anos), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                Kpis(m, person.id) { k ->
                    top = TopInfo(
                        "Top · ${k.label}",
                        m.top(k).map { (id, v) -> Triple(id, k.fmt(v), v) },
                        dias = when (k.label) {
                            "Noches" -> m.rs.nightDays(person.id)
                            "Fines de semana" -> m.rs.weekendDayList(person.id)
                            else -> emptyList()
                        },
                        nota = if (k.label == "Cambios") "Los ajustes propios no cuentan: eso lo mueve la jefa, no es un cambio con nadie." else "",
                    )
                }
                V2Title("Mapa de días")
                if (period == 3) {
                    // un bloque por año: el mapa de días de varios años seguidos no se entiende
                    anos.forEach { a ->
                        Text("$a", Modifier.padding(top = 6.dp, bottom = 2.dp), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Heatmap(data, person.id, LocalDate.of(a, 1, 1), LocalDate.of(a + 1, 1, 1), true)
                    }
                } else {
                    Heatmap(data, person.id, start, end, period == 2)
                }
                V2Title("Por día de la semana")
                WeekdayBars(m, person.id)
                val turnos = remember(m, person.id) { m.shiftRows(person.id) }
                if (turnos.isNotEmpty()) {
                    V2Title("Turnos (tú vs media del equipo)")
                    CompareBars(turnos, labelWidth = 86.dp) { name ->
                        top = TopInfo(
                            "Top · $name",
                            m.shiftTop(name).map { (id, v) -> Triple(id, "${v.roundToInt()}", v) },
                            nota = "Cuántos días lo lleva cada quien en el periodo. Un permiso, una incapacidad o un «no trabajado» mandan en el día.",
                        )
                    }
                }
                val tasks = remember(m, person.id) { m.tasks(person.id) }
                if (tasks.isNotEmpty()) {
                    V2Title("Asignaciones (tú vs media del equipo)")
                    CompareBars(tasks) { code ->
                        top = TopInfo(
                            "Top · $code",
                            m.taskTop(code).map { (id, v) -> Triple(id, "${v.roundToInt()}", v) },
                            nota = "Cuántas veces la lleva cada quien en el periodo. La F y la G van juntas y la CAP no cuenta.",
                        )
                    }
                }
                val combos = remember(m, person.id) { m.comboRows(person.id) }
                if (combos.isNotEmpty()) {
                    V2Title("Combinaciones (tú vs media del equipo)")
                    CompareBars(combos, labelWidth = 86.dp) { name ->
                        top = TopInfo(
                            "Top · $name",
                            m.comboTop(name).map { (id, v) -> Triple(id, "${v.roundToInt()}", v) },
                            nota = "La suma de sus letras: la CD cuenta como C y D, la CE como C y E y la HD como H y D.",
                        )
                    }
                }
                V2Title("Quién recibe a quién")
                Handovers(data, person.id, start, end) { top = it }
                V2Title("Equidad del equipo")
                Fairness(m, person.id) { verPersona = it }
                V2Title("Cobertura por turno")
                Coverage(m)
                V2Title("Próximos 14 días")
                Upcoming(data, person.id)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (pickPerson && data != null && person != null) {
        PersonSheet(data, person.id, ui.recents, multi = false, selected = emptySet(),
            onPick = { vm.setPerson(it); pickPerson = false }, onClear = {}, onDismiss = { pickPerson = false })
    }
    val d = data
    top?.let { if (d != null) TopDialog(d, it, person?.id ?: 0) { top = null } else { top = null } }
    // tocar a alguien enseña su ficha: no cambia el plan que se está mirando
    verPersona?.let { id ->
        val persona = d?.people?.firstOrNull { it.id == id }
        if (d == null || persona == null) verPersona = null
        else PersonDialog(persona, vm, nuevoColor = colorLibre(d.people), onDismiss = { verPersona = null })
    }
}

private fun periodRange(month: YearMonth, period: Int, anos: List<Int>): Pair<LocalDate, LocalDate> = when (period) {
    // todo el plan: del primer año anotado al último; sin nada anotado, el año que se mira
    3 -> LocalDate.of(anos.firstOrNull() ?: month.year, 1, 1) to LocalDate.of((anos.lastOrNull() ?: month.year) + 1, 1, 1)
    1 -> {
        val q = (month.monthValue - 1) / 3
        val s = YearMonth.of(month.year, q * 3 + 1)
        s.atDay(1) to s.plusMonths(3).atDay(1)
    }
    2 -> LocalDate.of(month.year, 1, 1) to LocalDate.of(month.year + 1, 1, 1)
    else -> month.atDay(1) to month.plusMonths(1).atDay(1)
}

private fun periodLabel(month: YearMonth, period: Int, anos: List<Int>) = when (period) {
    1 -> "Trimestre ${(month.monthValue - 1) / 3 + 1} de ${month.year}"
    2 -> "Año ${month.year}"
    3 -> if (anos.size > 1) "Todo el plan · ${anos.first()} → ${anos.last()}" else "Todo el plan"
    else -> "${monthName(month.month)} ${month.year}"
}

private val WORK = setOf("mañana", "tarde", "noche")

// Turnos que no son trabajo de verdad: lo que lleven escrito no cuenta como asignación.
private val MARKER = dev.shifter.mobile.MARKER_GROUPS

// Días que no cuentan para la equidad: nadie elige estar de vacaciones ese mes, sin contrato,
// con un imprevisto o enfermo. Se compara a cada quien solo por los días en que estuvo disponible.
private val AWAY = setOf("vacacion", "notrabajado", "permiso", "incapacidad", "promocion")

/** 3 → "3"; 3.67 → "3.7" (las medias del equipo con un decimal). */
private fun num(v: Double): String = if (v % 1.0 == 0.0) "${v.toInt()}" else "%.1f".format(java.util.Locale.US, v)

/** Cálculos del periodo para todo el equipo. */
/** La CD es C y D, la CE es C y E, la HD es H y D: lo mismo que en las tablas de Estadísticas. */
private val DESCOMPONE = mapOf("CD" to listOf("C", "D"), "CE" to listOf("C", "E"), "HD" to listOf("H", "D"))

private class V2Metrics(val data: ShifterState, val start: LocalDate, val end: LocalDate) {
    val rs = RangeStats(data, start, end)
    val people = data.people
    /** Personas con algo en el periodo (las vacías no bajan la media). */
    val active = people.filter { p -> rs.worked(p.id) > 0 }

    data class Kpi(val label: String, val value: (Int) -> Double, val fmt: (Double) -> String, val higherIsMore: Boolean = true)

    val kpis = listOf(
        Kpi("Horas", { rs.minutes(it).toDouble() }, { fmtMinutes(it.roundToInt()) }),
        Kpi("Días trabajados", { rs.worked(it).toDouble() }, ::num),
        Kpi("Noches", { rs.nights(it).toDouble() }, ::num),
        Kpi("Fines de semana", { rs.weekendDays(it).toDouble() }, ::num),
        Kpi("Racha máxima", { rs.longestRun(it, true).toDouble() }, { "${num(it)} d" }),
        Kpi("Cambios", { rs.swaps(it).toDouble() }, ::num),
    )

    // cada indicador se calcula una sola vez para todo el equipo: la media, el puesto, el máximo y
    // el top salen del mismo mapa
    private val valores = HashMap<String, Map<Int, Double>>()

    fun values(k: Kpi): Map<Int, Double> = valores.getOrPut(k.label) { active.associate { it.id to k.value(it.id) } }

    fun avg(k: Kpi): Double = values(k).values.let { if (it.isEmpty()) 0.0 else it.sum() / it.size }

    fun max(k: Kpi): Double = values(k).values.maxOrNull() ?: 0.0

    /** Puesto (1 = el que más) entre las personas activas. */
    fun rank(k: Kpi, pid: Int): Int =
        values(k).values.sortedDescending().indexOf(k.value(pid)).let { if (it < 0) 0 else it + 1 }

    /** El top del equipo en ese indicador, de más a menos. */
    fun top(k: Kpi): List<Pair<Int, Double>> = values(k).entries.sortedByDescending { it.value }.map { it.key to it.value }

    private val totalDays = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt().coerceAtLeast(0)

    /** Días fuera del periodo: vacación, no trabajado, permiso o incapacidad. */
    private val awayByPerson: Map<Int, Int> by lazy {
        inRange.groupBy { it.personId }.mapValues { (_, l) ->
            l.groupBy { it.date }.count { (_, rows) -> rows.any { data.shift(it.shiftId)?.group in AWAY } }
        }
    }

    fun away(pid: Int): Int = awayByPerson[pid] ?: 0

    /** Días en que esa persona estuvo disponible. */
    fun avail(pid: Int): Int = (totalDays - away(pid)).coerceAtLeast(0)

    /** 100 = todos igual; baja cuanto más desigual (coeficiente de variación). */
    fun fairness(v: (Int) -> Double): Int {
        val xs = active.map { v(it.id) }
        if (xs.size < 2) return 100
        val mean = xs.average()
        if (mean == 0.0) return 100
        val sd = sqrt(xs.sumOf { (it - mean) * (it - mean) } / xs.size)
        return (100 * (1 - sd / mean)).roundToInt().coerceIn(0, 100)
    }

    private val inRange = data.assignments.filter { it.date >= start.toString() && it.date < end.toString() }

    /**
     * Los códigos de una asignación tal como se cuentan aquí: la F y la G van juntas (son la misma
     * área) y la CAP no cuenta, que es una capacitación, no un puesto.
     */
    private fun codigos(task: String): List<String> =
        taskParts(task).map { if (it == "F" || it == "G") "FG" else it }.filter { it != "CAP" }.distinct()

    /** Asignación → cuántas lleva cada quien (una sola pasada por todo el periodo). */
    val taskCounts: Map<String, Map<Int, Int>> by lazy {
        // solo cuentan las de un turno de trabajo: en el asueto la «asignación» es si es nacional
        // o institucional (cosa del backend) y en un permiso o una incapacidad ese día no se trabaja
        inRange.filter { a -> data.shift(a.shiftId)?.let { !it.isOff && it.group !in MARKER } == true }
            // un día con dos asignaciones («CD/PR») suma en cada una, no crea una fila propia
            .flatMap { a -> codigos(a.task).map { it to a.personId } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, l) -> l.groupingBy { it }.eachCount() }
    }

    /** Asignación → (tuyas, media del equipo). Salen todas: las raras quedan abajo, pero salen. */
    fun tasks(pid: Int): List<Triple<String, Double, Double>> {
        val n = active.size.coerceAtLeast(1)
        return taskCounts.map { (t, m) -> Triple(t, (m[pid] ?: 0).toDouble(), m.values.sum().toDouble() / n) }
            .sortedByDescending { it.second + it.third }
    }

    /** Quién lleva más de esa asignación. */
    fun taskTop(code: String): List<Pair<Int, Double>> =
        taskCounts[code].orEmpty().entries.sortedByDescending { it.value }.map { it.key to it.value.toDouble() }

    /**
     * Turno → cuántos días lleva cada quien. Un permiso, una incapacidad o un «no trabajado» mandan
     * en el día: el turno que tapan no cuenta (ellos sí, para ver cuántos días fueron).
     */
    val shiftCounts: Map<String, Map<Int, Int>> by lazy {
        val fuera = HashMap<Int, MutableSet<String>>()
        for (a in inRange) if (data.shift(a.shiftId)?.group in AWAY_DAY_GROUPS) fuera.getOrPut(a.personId) { mutableSetOf() } += a.date
        // el asueto suelto, sin ningún turno ese día, no cuenta: no hubo asignación
        val solos = inRange.groupBy { it.personId to it.date }
            .filterValues { rows -> rows.all { data.shift(it.shiftId)?.group == "asueto" } }.keys
        inRange.mapNotNull { a ->
            val s = data.shift(a.shiftId) ?: return@mapNotNull null
            if (s.group == "asueto" && (a.personId to a.date) in solos) return@mapNotNull null
            if (s.group !in AWAY_DAY_GROUPS && a.date in fuera[a.personId].orEmpty()) null else s.name to a.personId
        }.groupBy({ it.first }, { it.second }).mapValues { (_, l) -> l.groupingBy { it }.eachCount() }
    }

    private val ordenTurnos = data.pickerShifts.map { it.name }

    /** Turno → (los tuyos, la media del equipo), en el orden de la barra de turnos. */
    fun shiftRows(pid: Int): List<Triple<String, Double, Double>> {
        val n = active.size.coerceAtLeast(1)
        return shiftCounts.entries
            .sortedBy { e -> ordenTurnos.indexOf(e.key).let { if (it < 0) 99 else it } }
            .map { (name, m) -> Triple(name, (m[pid] ?: 0).toDouble(), m.values.sum().toDouble() / n) }
            .filter { it.second > 0 || it.third > 0 }
    }

    /** Quién lleva más días de ese turno. */
    fun shiftTop(name: String): List<Pair<Int, Double>> =
        shiftCounts[name].orEmpty().entries.sortedByDescending { it.value }.map { it.key to it.value.toDouble() }

    /** Letra → cuántas lleva cada quien, con la CD contada como C y D (lo que piden las combinaciones). */
    private val letras: Map<String, Map<Int, Int>> by lazy {
        val out = HashMap<String, HashMap<Int, Int>>()
        for (a in inRange) {
            val s = data.shift(a.shiftId) ?: continue
            if (s.isOff || s.group in MARKER) continue
            taskParts(a.task).flatMap { DESCOMPONE[it] ?: listOf(it) }
                .map { if (it == "F" || it == "G") "FG" else it }.distinct()
                .forEach { c -> out.getOrPut(c) { HashMap() }.merge(a.personId, 1, Int::plus) }
        }
        out
    }

    /** Combinación → cuántas lleva cada quien (la suma de sus letras). */
    val comboCounts: Map<String, Map<Int, Int>> by lazy {
        COMBOS.mapValues { (_, miembros) ->
            val acc = HashMap<Int, Int>()
            miembros.forEach { c -> letras[c]?.forEach { (pid, n) -> acc.merge(pid, n, Int::plus) } }
            acc.toMap()
        }
    }

    /** Combinación → (las tuyas, la media del equipo). */
    fun comboRows(pid: Int): List<Triple<String, Double, Double>> {
        val n = active.size.coerceAtLeast(1)
        return comboCounts.map { (name, m) -> Triple(name, (m[pid] ?: 0).toDouble(), m.values.sum().toDouble() / n) }
            .filter { it.second > 0 || it.third > 0 }
    }

    /** Quién lleva más de esa combinación. */
    fun comboTop(name: String): List<Pair<Int, Double>> =
        comboCounts[name].orEmpty().entries.sortedByDescending { it.value }.map { it.key to it.value.toDouble() }

    /** Por día: personas en cada grupo de trabajo. */
    val coverage: List<Pair<LocalDate, Map<String, Int>>> = run {
        val byDate = inRange.groupBy { it.date }
        generateSequence(start) { it.plusDays(1) }.takeWhile { it < end }.map { d ->
            val l = byDate[d.toString()].orEmpty()
            val counts = l.groupBy { it.personId }.values.mapNotNull { rows ->
                val gs = rows.mapNotNull { data.shift(it.shiftId) }
                if (gs.any { it.group in setOf("notrabajado", "permiso", "incapacidad", "promocion") }) null
                else gs.firstOrNull { it.group in WORK && !it.isOff }?.group
            }.groupingBy { it }.eachCount()
            d to counts
        }.toList()
    }
}

@Composable
private fun V2Title(t: String) = SectionTitle(t)

/** Horas y días trabajados no abren nada: son el dato en bruto, sin top que mirar. */
private val SIN_TOP = setOf("Horas", "Días trabajados")

@Composable
private fun Kpis(m: V2Metrics, pid: Int, onKpi: (V2Metrics.Kpi) -> Unit) {
    m.kpis.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { k ->
                val v = k.value(pid)
                val avg = m.avg(k)
                val diff = if (avg > 0) ((v - avg) / avg * 100).roundToInt() else 0
                val rank = m.rank(k, pid)
                val tocable = k.label !in SIN_TOP
                Surface(
                    Modifier.weight(1f).then(if (tocable) Modifier.clickable { onKpi(k) } else Modifier),
                    shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(k.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(k.fmt(v), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        val c = when {
                            diff > 10 -> Color(0xFFE8753A)
                            diff < -10 -> Color(0xFF3B82F6)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Text(
                            "media ${k.fmt(avg)} · " + (if (diff == 0) "igual" else if (diff > 0) "+$diff%" else "$diff%"),
                            style = MaterialTheme.typography.labelSmall, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (rank > 0) Text(
                            "puesto $rank de ${m.active.size}" + if (tocable) " · ver top" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (tocable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        // barra: posición respecto al máximo del equipo
                        val max = m.max(k)
                        Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            if (max > 0) Box(Modifier.fillMaxWidth((v / max).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                        }
                    }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
    val saldo = m.rs.saldo(pid)
    if (saldo != 0) Text("Saldo de horas anotado en el periodo: ${fmtSaldo(saldo)}", Modifier.padding(start = 4.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelMedium)
}

/** Color del día: el turno de trabajo, si no el primero que haya. */
private fun dayColor(data: ShifterState, pid: Int, d: String): Pair<Color, String>? {
    val shifts = data.of(pid, d).mapNotNull { data.shift(it.shiftId) }
    val s = shifts.firstOrNull { it.group in WORK && !it.isOff } ?: shifts.firstOrNull { it.group != "asueto" } ?: shifts.firstOrNull() ?: return null
    return s.color.toColor() to s.abbr
}

@Composable
private fun Heatmap(data: ShifterState, pid: Int, start: LocalDate, end: LocalDate, year: Boolean) {
    val empty = MaterialTheme.colorScheme.surfaceVariant
    if (year) {
        // 12 filas (meses) × 31 columnas
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (mo in 1..12) {
                val ym = YearMonth.of(start.year, mo)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(monthName(ym.month).take(3), Modifier.width(30.dp), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        for (d in 1..31) {
                            val c = if (d <= ym.lengthOfMonth()) dayColor(data, pid, ym.atDay(d).toString())?.first ?: empty else Color.Transparent
                            Box(Modifier.weight(1f).aspectRatio(0.7f).clip(RoundedCornerShape(1.dp)).background(c))
                        }
                    }
                }
            }
        }
        return
    }
    // semanas (filas) × 7 días, con la letra del turno
    val firstDay = if (data.firstDayMonday) DayOfWeek.MONDAY else DayOfWeek.SUNDAY
    var cur = start
    while (cur.dayOfWeek != firstDay) cur = cur.minusDays(1)
    val today = LocalDate.now()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        while (cur < end) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (i in 0 until 7) {
                    val d = cur.plusDays(i.toLong())
                    val inside = d >= start && d < end
                    val dc = if (inside) dayColor(data, pid, d.toString()) else null
                    Box(
                        Modifier.weight(1f).height(26.dp).clip(RoundedCornerShape(5.dp))
                            .background(if (!inside) Color.Transparent else dc?.first?.copy(alpha = 0.85f) ?: empty),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (inside) Text(
                            if (dc != null) dc.second else "${d.dayOfMonth}",
                            fontSize = 10.sp, fontWeight = if (d == today) FontWeight.Black else FontWeight.Medium,
                            color = if (dc != null) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            cur = cur.plusDays(7)
        }
    }
}

@Composable
private fun WeekdayBars(m: V2Metrics, pid: Int) {
    val mine = remember(m, pid) { m.rs.weekdays(pid) }
    val team = remember(m) {
        val n = m.active.size.coerceAtLeast(1)
        val acc = DoubleArray(7)
        m.active.forEach { p -> m.rs.weekdays(p.id).forEachIndexed { i, v -> acc[i] += v.toDouble() } }
        acc.map { it / n }
    }
    CompareBars(listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom").mapIndexed { i, n -> Triple(n, mine[i].toDouble(), team[i]) })
}

/** Barras horizontales: tú (color) y la media del equipo (marca gris). */
@Composable
private fun CompareBars(rows: List<Triple<String, Double, Double>>, labelWidth: Dp = 48.dp, onRow: ((String) -> Unit)? = null) {
    val max = rows.maxOfOrNull { maxOf(it.second, it.third) }?.takeIf { it > 0 } ?: 1.0
    val primary = MaterialTheme.colorScheme.primary
    val mark = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            rows.forEach { (label, mine, avg) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = if (onRow == null) Modifier else Modifier.clip(RoundedCornerShape(6.dp)).clickable { onRow(label) },
                ) {
                    Text(label, Modifier.width(labelWidth), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.weight(1f).height(14.dp)) {
                        Box(Modifier.fillMaxWidth().fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
                        Box(Modifier.fillMaxWidth((mine / max).toFloat().coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(primary))
                        // marca de la media
                        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
                            val f = (avg / max).toFloat().coerceIn(0f, 1f)
                            if (f > 0f) Spacer(Modifier.weight(f))
                            Box(Modifier.width(2.dp).fillMaxHeight().background(mark))
                            if (f < 1f) Spacer(Modifier.weight((1f - f).coerceAtLeast(0.0001f)))
                        }
                    }
                    Text("${mine.roundToInt()}", Modifier.width(32.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
            Text(
                "Barra: tú · línea: media del equipo" + if (onRow != null) " · toca una para ver el top" else "",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Fairness(m: V2Metrics, pid: Int, onPerson: (Int) -> Unit) {
    var metric by rememberSaveable { mutableStateOf(0) }
    val opts = listOf("Horas", "Noches", "Findes")
    val value: (Int) -> Double = when (metric) {
        1 -> { id -> m.rs.nights(id).toDouble() }
        2 -> { id -> m.rs.weekendDays(id).toDouble() }
        else -> { id -> m.rs.minutes(id).toDouble() }
    }
    // el reparto se mide por día disponible: así las vacaciones, los permisos, los días no
    // trabajados y las incapacidades no hacen parecer desigual al equipo
    val rate: (Int) -> Double = { id -> m.avail(id).let { if (it > 0) value(id) / it else 0.0 } }
    val score = remember(m, metric) { m.fairness(rate) }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        opts.forEachIndexed { i, l -> SegmentedButton(selected = metric == i, onClick = { metric = i }, shape = SegmentedButtonDefaults.itemShape(i, opts.size)) { Text(l) } }
    }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp)) {
            val sc = when { score >= 85 -> Color(0xFF16A34A); score >= 65 -> Color(0xFFF59E0B); else -> Color(0xFFDC2626) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Reparto", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text("$score/100", color = sc, fontWeight = FontWeight.Bold)
            }
            Text(
                when { score >= 85 -> "Equilibrado"; score >= 65 -> "Algo desigual"; else -> "Muy desigual" } + " entre ${m.active.size} personas",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val rows = m.active.map { Triple(it, rate(it.id), value(it.id)) }.sortedByDescending { it.second }
            val max = rows.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1.0
            val avg = if (rows.isEmpty()) 0.0 else rows.sumOf { it.second } / rows.size
            Spacer(Modifier.height(8.dp))
            rows.forEach { (p, r, v) ->
                val fuera = m.away(p.id)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { onPerson(p.id) }.padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(p.color.toColor()))
                    Text(p.display + if (fuera > 0) " ·${fuera}d" else "", Modifier.width(100.dp).padding(start = 6.dp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelMedium, fontWeight = if (p.id == pid) FontWeight.Bold else FontWeight.Normal)
                    Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        Box(Modifier.fillMaxWidth((r / max).toFloat().coerceIn(0f, 1f)).fillMaxHeight()
                            .background(if (p.id == pid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)))
                    }
                    val txt = if (metric == 0) fmtMinutes(v.roundToInt()) else "${v.roundToInt()}"
                    Text(txt, Modifier.width(56.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelMedium,
                        color = if (avg > 0 && r > avg * 1.15) Color(0xFFE8753A) else MaterialTheme.colorScheme.onSurface)
                }
            }
            Text(
                "Se compara por día disponible: las vacaciones, los permisos, los días no trabajados y las incapacidades no cuentan (·d = días fuera).",
                Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Coverage(m: V2Metrics) {
    val groups = listOf("mañana" to "M", "tarde" to "T", "noche" to "N")
    val used = groups.filter { (g, _) -> m.coverage.any { (it.second[g] ?: 0) > 0 } }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp)) {
            if (used.isEmpty()) {
                Text("Sin turnos en el periodo.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Row {
                Text("", Modifier.weight(1f))
                listOf("Mín", "Media", "Máx").forEach { Text(it, Modifier.width(52.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            used.forEach { (g, abbr) ->
                val xs = m.coverage.map { it.second[g] ?: 0 }
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text(abbr + " · " + g.replaceFirstChar { it.uppercase() }, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    Text("${xs.min()}", Modifier.width(52.dp), color = if (xs.min() == 0) Color(0xFFDC2626) else MaterialTheme.colorScheme.onSurface)
                    Text("%.1f".format(xs.average()), Modifier.width(52.dp))
                    Text("${xs.max()}", Modifier.width(52.dp))
                }
            }
            // días con menos gente (sumando los turnos usados)
            val thin = m.coverage.filter { it.first >= LocalDate.now().minusDays(400) }
                .sortedBy { (_, c) -> used.sumOf { c[it.first] ?: 0 } }.take(5)
            Text("Días con menos gente", Modifier.padding(top = 10.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge)
            thin.forEach { (d, c) ->
                Text("${dayName(d.dayOfWeek, short = true)} ${d.dayOfMonth}/${d.monthValue}: " + used.joinToString("  ") { (g, a) -> "$a ${c[g] ?: 0}" },
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Upcoming(data: ShifterState, pid: Int) {
    val today = LocalDate.now()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in 0 until 14) {
            val d = today.plusDays(i.toLong())
            val dc = dayColor(data, pid, d.toString())
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(dayName(d.dayOfWeek, short = true).take(1).uppercase(), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.fillMaxWidth().height(30.dp).clip(RoundedCornerShape(5.dp))
                    .background(dc?.first ?: MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                    Text(dc?.second ?: "", fontSize = 10.sp, color = Color.White, fontWeight = FontWeight.Bold)
                }
                Text("${d.dayOfMonth}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Lo que se enseña al tocar un indicador o una asignación: el top del equipo y, si toca, los días. */
internal data class TopInfo(
    val titulo: String,
    val filas: List<Triple<Int, String, Double>>, // persona, valor escrito, valor
    val dias: List<String> = emptyList(),
    val nota: String = "",
)

@Composable
internal fun TopDialog(data: ShifterState, info: TopInfo, pid: Int, onDismiss: () -> Unit) {
    val max = info.filas.maxOfOrNull { it.third }?.takeIf { it > 0 } ?: 1.0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(info.titulo) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (info.filas.isEmpty()) Text("Nadie tiene nada en este periodo.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                info.filas.forEachIndexed { k, (id, texto, v) ->
                    val p = data.people.firstOrNull { it.id == id }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${k + 1}.", Modifier.width(24.dp), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(p?.color?.toColor() ?: Color.Gray))
                        Text(
                            p?.display ?: "?", Modifier.width(96.dp).padding(start = 6.dp), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (id == pid) FontWeight.Bold else FontWeight.Normal,
                        )
                        Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            Box(Modifier.fillMaxWidth((v / max).toFloat().coerceIn(0f, 1f)).fillMaxHeight()
                                .background(if (id == pid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)))
                        }
                        Text(texto, Modifier.width(56.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (id == pid) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                if (info.dias.isNotEmpty()) {
                    Text("Qué días fueron", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.labelLarge)
                    porMes(info.dias).forEach { (mes, dias) ->
                        Text("$mes: $dias", Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (info.nota.isNotEmpty()) {
                    Text(info.nota, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

/** «enero: 3, 10, 17» — los días agrupados por mes, que una lista de fechas largas no se lee. */
internal fun porMes(dias: List<String>): List<Pair<String, String>> =
    dias.sorted().groupBy { it.take(7) }.map { (ym, l) ->
        val mes = runCatching { monthName(YearMonth.parse(ym).month).lowercase() + " " + ym.take(4) }.getOrElse { ym }
        mes to l.joinToString(", ") { it.substring(8).trimStart('0') }
    }

/** Quién recibe a quién: la noche entrega el área a la mañana y al revés. */
@Composable
private fun Handovers(data: ShifterState, pid: Int, start: LocalDate, end: LocalDate, onTop: (TopInfo) -> Unit) {
    val e = remember(data, pid, start, end) { dev.shifter.mobile.Handover.of(data, pid, start, end) }
    if (e.recibi.isEmpty() && e.meRecibieron.isEmpty()) {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
            Text(
                "Todavía no hay con quién: hacen falta asignaciones I, K o J (noche) y CD, H o B (mañana) pintadas en el periodo.",
                Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp)) {
            listOf("A quién recibí" to e.recibi, "Quién me recibió" to e.meRecibieron).forEachIndexed { k, (titulo, filas) ->
                if (k > 0) Spacer(Modifier.height(10.dp))
                Text(titulo, style = MaterialTheme.typography.labelLarge)
                if (filas.isEmpty()) {
                    Text("Nadie todavía.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val max = filas.maxOfOrNull { it.veces }?.takeIf { it > 0 } ?: 1
                filas.take(6).forEach { f ->
                    val p = data.people.firstOrNull { it.id == f.personId }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                            .clickable { onTop(TopInfo("$titulo · ${p?.display ?: "?"}", emptyList(), f.dias,
                                "Los días en que coincidieron. Cada noche (I, K, J) se encuentra con su mañana (CD, H, B).")) }
                            .padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(p?.color?.toColor() ?: Color.Gray))
                        Text(p?.display ?: "?", Modifier.width(100.dp).padding(start = 6.dp), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                        Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            Box(Modifier.fillMaxWidth(f.veces / max.toFloat()).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                        }
                        Text("${f.veces}", Modifier.width(32.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold)
                    }
                }
            }
            Text(
                "La noche I releva a la mañana CD, la K a la H y la J a la B. Toca una fila para ver los días.",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
