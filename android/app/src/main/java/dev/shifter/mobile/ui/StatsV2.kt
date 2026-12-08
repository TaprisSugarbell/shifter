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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    var period by rememberSaveable { mutableStateOf(0) } // 0 mes, 1 trimestre, 2 año
    var pickPerson by rememberSaveable { mutableStateOf(false) }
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
                listOf("Mes", "Trimestre", "Año").forEachIndexed { i, l ->
                    SegmentedButton(selected = period == i, onClick = { period = i }, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(l) }
                }
            }
            if (data == null || person == null) {
                Text("Cargando…", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            val (start, end) = periodRange(ui.month, period)
            val m = remember(data, start, end) { V2Metrics(data, start, end) }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text(periodLabel(ui.month, period), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                Kpis(m, person.id)
                V2Title("Mapa de días")
                Heatmap(data, person.id, start, end, period == 2)
                V2Title("Por día de la semana")
                WeekdayBars(m, person.id)
                val tasks = remember(m, person.id) { m.tasks(person.id) }
                if (tasks.isNotEmpty()) {
                    V2Title("Asignaciones (tú vs media del equipo)")
                    CompareBars(tasks)
                }
                V2Title("Equidad del equipo")
                Fairness(m, person.id) { vm.setPerson(it) }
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
}

private fun periodRange(month: YearMonth, period: Int): Pair<LocalDate, LocalDate> = when (period) {
    1 -> {
        val q = (month.monthValue - 1) / 3
        val s = YearMonth.of(month.year, q * 3 + 1)
        s.atDay(1) to s.plusMonths(3).atDay(1)
    }
    2 -> LocalDate.of(month.year, 1, 1) to LocalDate.of(month.year + 1, 1, 1)
    else -> month.atDay(1) to month.plusMonths(1).atDay(1)
}

private fun periodLabel(month: YearMonth, period: Int) = when (period) {
    1 -> "Trimestre ${(month.monthValue - 1) / 3 + 1} de ${month.year}"
    2 -> "Año ${month.year}"
    else -> "${monthName(month.month)} ${month.year}"
}

private val WORK = setOf("mañana", "tarde", "noche")

// Turnos que no son trabajo de verdad: lo que lleven escrito no cuenta como asignación.
private val MARKER = dev.shifter.mobile.MARKER_GROUPS

// Días que no cuentan para la equidad: nadie elige estar de vacaciones ese mes, sin contrato,
// con un imprevisto o enfermo. Se compara a cada quien solo por los días en que estuvo disponible.
private val AWAY = setOf("vacacion", "notrabajado", "permiso", "incapacidad")

/** 3 → "3"; 3.67 → "3.7" (las medias del equipo con un decimal). */
private fun num(v: Double): String = if (v % 1.0 == 0.0) "${v.toInt()}" else "%.1f".format(java.util.Locale.US, v)

/** Cálculos del periodo para todo el equipo. */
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

    fun avg(k: Kpi): Double = if (active.isEmpty()) 0.0 else active.sumOf { k.value(it.id) } / active.size

    /** Puesto (1 = el que más) entre las personas activas. */
    fun rank(k: Kpi, pid: Int): Int = active.map { k.value(it.id) }.sortedDescending().indexOf(k.value(pid)).let { if (it < 0) 0 else it + 1 }

    private val totalDays = java.time.temporal.ChronoUnit.DAYS.between(start, end).toInt().coerceAtLeast(0)

    /** Días fuera del periodo: vacación, no trabajado, permiso o incapacidad. */
    fun away(pid: Int): Int = data.assignments
        .filter { it.personId == pid && it.date >= start.toString() && it.date < end.toString() }
        .groupBy { it.date }
        .count { (_, rows) -> rows.any { data.shift(it.shiftId)?.group in AWAY } }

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

    /** Asignación → (tuyas, media del equipo). */
    fun tasks(pid: Int): List<Triple<String, Double, Double>> {
        // solo cuentan las de un turno de trabajo: en el asueto la «asignación» es si es nacional
        // o institucional (cosa del backend) y en un permiso o una incapacidad ese día no se trabaja
        val real = inRange.filter { a -> data.shift(a.shiftId)?.let { !it.isOff && it.group !in MARKER } == true }
        // un día con dos asignaciones («CD/PR») suma en cada una, no crea una fila propia
        val byTask = real.flatMap { a -> taskParts(a.task).map { it to a } }.groupBy({ it.first }, { it.second })
        val n = active.size.coerceAtLeast(1)
        return byTask.map { (t, l) -> Triple(t, l.count { it.personId == pid }.toDouble(), l.size.toDouble() / n) }
            .sortedByDescending { it.second + it.third }.take(10)
    }

    /** Por día: personas en cada grupo de trabajo. */
    val coverage: List<Pair<LocalDate, Map<String, Int>>> = run {
        val byDate = inRange.groupBy { it.date }
        generateSequence(start) { it.plusDays(1) }.takeWhile { it < end }.map { d ->
            val l = byDate[d.toString()].orEmpty()
            val counts = l.groupBy { it.personId }.values.mapNotNull { rows ->
                val gs = rows.mapNotNull { data.shift(it.shiftId) }
                if (gs.any { it.group in setOf("notrabajado", "permiso", "incapacidad") }) null
                else gs.firstOrNull { it.group in WORK && !it.isOff }?.group
            }.groupingBy { it }.eachCount()
            d to counts
        }.toList()
    }
}

@Composable
private fun V2Title(t: String) = SectionTitle(t)

@Composable
private fun Kpis(m: V2Metrics, pid: Int) {
    m.kpis.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { k ->
                val v = k.value(pid)
                val avg = m.avg(k)
                val diff = if (avg > 0) ((v - avg) / avg * 100).roundToInt() else 0
                val rank = m.rank(k, pid)
                Surface(Modifier.weight(1f), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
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
                        if (rank > 0) Text("puesto $rank de ${m.active.size}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // barra: posición respecto al máximo del equipo
                        val max = m.active.maxOfOrNull { k.value(it.id) } ?: 0.0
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
private fun CompareBars(rows: List<Triple<String, Double, Double>>) {
    val max = rows.maxOfOrNull { maxOf(it.second, it.third) }?.takeIf { it > 0 } ?: 1.0
    val primary = MaterialTheme.colorScheme.primary
    val mark = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            rows.forEach { (label, mine, avg) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.width(48.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            Text("Barra: tú · línea: media del equipo", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
