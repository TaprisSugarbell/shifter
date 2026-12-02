package dev.shifter.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shifter.mobile.COMBOS
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.Period
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.StatsIndex
import dev.shifter.mobile.UiState
import dev.shifter.mobile.fmtMinutes
import dev.shifter.mobile.shiftCounts
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Icono de barras (material-icons-core no trae uno de gráfico). */
val BarsIcon: ImageVector by lazy {
    ImageVector.Builder("bars", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
        moveTo(4f, 13f); horizontalLineTo(8f); verticalLineTo(20f); horizontalLineTo(4f); close()
        moveTo(10f, 4f); horizontalLineTo(14f); verticalLineTo(20f); horizontalLineTo(10f); close()
        moveTo(16f, 9f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(16f); close()
    }.build()
}

/** Celda de tabla: texto mostrado y valor para ordenar. */
data class Cell(val text: String, val sort: Double = text.toDoubleOrNull() ?: 0.0, val strong: Boolean = false)

private fun c(n: Int) = Cell("$n", n.toDouble())

/** Panel de detalle (como los modales de la web al tocar una fila). */
private sealed interface Panel {
    data class Task(val key: String) : Panel
    data class Combo(val key: String, val mine: Boolean) : Panel
}

@Composable
fun StatsScreen(ui: UiState, vm: MainViewModel) {
    LaunchedEffect(ui.serverUrl, ui.data) { vm.loadStats() } // se recalcula cuando cambian los datos (web o app)
    val stats = ui.stats
    val person = ui.person
    var all by rememberSaveable { mutableStateOf(false) }
    var pickPerson by rememberSaveable { mutableStateOf(false) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    val capture = rememberGraphicsLayer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val interval = ui.interval ?: StatsIndex.currentQuarter()
    val idx = remember(stats, ui.month, interval) { stats?.let { StatsIndex(it, ui.month, interval) } }

    PullToRefreshBox(isRefreshing = false, onRefresh = vm::refresh) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (person != null) PersonButton(person, { pickPerson = true }, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = { scope.launch { shareCapture(context, capture, "shifter_resumen_${ui.month}_${if (all) "todos" else person?.display ?: ""}") } },
                    enabled = idx != null,
                ) { Icon(Icons.Filled.Share, "Exportar imagen") }
            }
            Spacer(Modifier.height(4.dp))
            MonthBar(ui, vm)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                listOf(false to "Individual", true to "Todos").forEachIndexed { i, (v, label) ->
                    SegmentedButton(selected = all == v, onClick = { all = v }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
            if (idx == null || person == null) {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                return@Column
            }
            Column(Modifier.capturable(capture).padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (all) AllStats(idx, ui, vm, onPanel = { panel = it }, onPerson = { vm.setPerson(it); all = false })
                else PersonStats(idx, person.id, ui, onPanel = { panel = it })
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    val data = ui.data
    if (pickPerson && data != null && person != null) {
        PersonSheet(data, person.id, ui.recents, multi = false, selected = emptySet(),
            onPick = { vm.setPerson(it); pickPerson = false }, onClear = {}, onDismiss = { pickPerson = false })
    }
    if (idx != null && person != null) panel?.let { PanelSheet(it, idx, person.id) { panel = null } }
}

// --- Individual ---

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonStats(idx: StatsIndex, pid: Int, ui: UiState, onPanel: (Panel) -> Unit) {
    val p = idx.data.person(pid) ?: return
    val m = remember(idx, pid) { idx.monthCounts(pid) }
    val asu = remember(idx, pid) { idx.asueto(pid) }
    val dim = ui.month.lengthOfMonth()
    Text("${p.display} · ${monthName(ui.month.month)} ${ui.month.year}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
    Card {
        Row(Modifier.padding(vertical = 16.dp)) {
            Stat("de $dim días", "${m.worked}", Modifier.weight(1f))
            Stat("horas del mes", fmtMinutes(m.minutes), Modifier.weight(1f))
            Stat("asignaciones", "${m.total}", Modifier.weight(1f))
            Stat("media/día", if (m.worked > 0) fmtMinutes(m.minutes / m.worked) else "0h", Modifier.weight(1f))
        }
        LinearProgressIndicator(
            progress = { (m.worked.toFloat() / dim).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 14.dp).height(6.dp).clip(RoundedCornerShape(3.dp)),
        )
    }
    // desglose por tipo de día (chips de la web)
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        KindChip("M ${m.kinds["mañana"]}", Color(0xFFF6A92B))
        KindChip("T ${m.kinds["tarde"]}", Color(0xFFE8753A))
        KindChip("N ${m.kinds["noche"]}", Color(0xFF7B6CF0))
        KindChip("Mañana/Tarde ${m.kinds["completo"]}", Color(0xFF34D399))
        KindChip("24h ${m.kinds["24h"]}", Color(0xFF2DD4BF))
        KindChip("Libre ${m.kinds["libre"]}", Color(0xFF9AA0A6))
        if ((m.kinds["otros"] ?: 0) > 0) KindChip("Otros ${m.kinds["otros"]}", Color(0xFF8A8A8A))
        if (asu.days > 0) KindChip("Asueto ${asu.days}d · ${fmtMinutes(asu.minutes)}", Color(0xFF2DD4BF))
    }

    val shifts = remember(idx, pid) { idx.data.shiftCounts(pid, ui.month) }
    StatTable(
        "Turnos de ${p.display}", listOf("Turno", "Mes", "Año", "Total"), listOf(130.dp, 56.dp, 56.dp, 56.dp),
        shifts.map { (s, k) -> listOf(Cell(s.name, 0.0), c(k.month), c(k.year), c(k.total)) },
    )
    val tasks = remember(idx, pid) {
        idx.taskKeys.map { k -> listOf(Cell(k, 0.0), c(idx.taskCount(pid, k, Period.Month)), c(idx.taskCount(pid, k, Period.Year)), c(idx.taskCount(pid, k, Period.Total))) }
            .filter { r -> r.drop(1).any { it.sort > 0 } }
    }
    StatTable("Asignaciones de ${p.display} — mes, año y total", listOf("Asignación", "Mes", "Año", "Total"), listOf(130.dp, 56.dp, 56.dp, 56.dp), tasks,
        onRow = { onPanel(Panel.Task(tasks[it][0].text)) })
    val combos = remember(idx, pid) {
        COMBOS.map { (name, members) -> listOf(Cell(name, 0.0), c(idx.comboCount(pid, members, Period.Month)), c(idx.comboCount(pid, members, Period.Year)), c(idx.comboCount(pid, members, Period.Total))) }
    }
    StatTable("Combinaciones de ${p.display} — mes, año y total", listOf("Combinación", "Mes", "Año", "Total"), listOf(130.dp, 56.dp, 56.dp, 56.dp), combos,
        onRow = { onPanel(Panel.Combo(combos[it][0].text, mine = true)) })
}

@Composable
private fun KindChip(text: String, color: Color) {
    Text(
        text,
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 5.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

// --- Todos ---

@Composable
private fun AllStats(idx: StatsIndex, ui: UiState, vm: MainViewModel, onPanel: (Panel) -> Unit, onPerson: (Int) -> Unit) {
    val people = idx.data.people
    val rows = remember(idx) {
        people.map { p ->
            val m = idx.monthCounts(p.id)
            val asu = idx.asueto(p.id)
            listOf(
                Cell(p.display, 0.0), c(m.worked), Cell(fmtMinutes(m.minutes), m.minutes.toDouble()),
                c(m.kinds["mañana"] ?: 0), c(m.kinds["noche"] ?: 0), c(m.kinds["tarde"] ?: 0), c(m.kinds["completo"] ?: 0),
                c(m.kinds["24h"] ?: 0), c(m.kinds["libre"] ?: 0),
                Cell(if (asu.days > 0) "${fmtMinutes(asu.minutes)} (${asu.days}d)" else "0", asu.minutes.toDouble()), c(m.total),
            )
        }
    }
    StatTable(
        "Equipo en ${monthName(ui.month.month).lowercase()}",
        listOf("Persona", "Días", "Horas", "M", "N", "T", "M/T", "24h", "Libre", "Asueto h", "Asig."),
        listOf(110.dp, 48.dp, 56.dp, 40.dp, 40.dp, 40.dp, 46.dp, 44.dp, 48.dp, 84.dp, 50.dp),
        rows, highlightMax = setOf(4, 9), onRow = { onPerson(people[it].id) }, initialSort = 1,
    )

    IntervalPicker(ui, vm)

    val tops = remember(idx) {
        idx.taskKeys.map { k ->
            listOf(Cell(k, 0.0)) + listOf(Period.Month, Period.Interval, Period.Year, Period.Total).map { p ->
                Cell(idx.top { idx.taskCount(it, k, p) }, people.sumOf { idx.taskCount(it.id, k, p) }.toDouble())
            }
        }
    }
    StatTable("Personas por asignación", listOf("Asignación", "Mes", "Intervalo", "Año", "Total"), listOf(84.dp, 120.dp, 120.dp, 120.dp, 120.dp), tops,
        onRow = { onPanel(Panel.Task(tops[it][0].text)) })

    val turnos = remember(idx) {
        people.map { p ->
            val iv = idx.dayKinds(p.id, Period.Interval)
            val yr = idx.dayKinds(p.id, Period.Year)
            val tt = idx.dayKinds(p.id, Period.Total)
            listOf(Cell(p.display, 0.0)) + listOf("mañana", "noche", "tarde", "completo", "24h", "asueto").map { k ->
                Cell("${iv[k]} / ${yr[k]} / ${tt[k]}", (tt[k] ?: 0).toDouble())
            }
        }
    }
    StatTable("Turnos por persona (intervalo / año / total)", listOf("Persona", "Mañana", "Noche", "Tarde", "M/T", "24h", "Asueto d"),
        listOf(110.dp, 96.dp, 96.dp, 96.dp, 96.dp, 96.dp, 96.dp), turnos, onRow = { onPerson(people[it].id) })

    val combos = remember(idx) {
        COMBOS.map { (name, members) ->
            listOf(Cell(name, 0.0)) + listOf(Period.Month, Period.Interval, Period.Year, Period.Total).map { p ->
                Cell(idx.top { idx.comboCount(it, members, p) }, people.sumOf { idx.comboCount(it.id, members, p) }.toDouble())
            }
        }
    }
    StatTable("Personas por combinación", listOf("Combinación", "Mes", "Intervalo", "Año", "Total"), listOf(96.dp, 120.dp, 120.dp, 120.dp, 120.dp), combos,
        onRow = { onPanel(Panel.Combo(combos[it][0].text, mine = false)) })
}

/** "Intervalo: desde → hasta" + "Trimestre actual" (fin exclusivo, como la web). */
@Composable
private fun IntervalPicker(ui: UiState, vm: MainViewModel) {
    val (start, endExcl) = ui.interval ?: StatsIndex.currentQuarter()
    var editing by remember { mutableStateOf<Int?>(null) } // 0 = desde, 1 = hasta
    fun fmt(d: LocalDate) = "%02d/%02d/%04d".format(d.dayOfMonth, d.monthValue, d.year)
    SectionTitle("Intervalo")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { editing = 0 }) { Text(fmt(start)) }
        Text("→")
        OutlinedButton(onClick = { editing = 1 }) { Text(fmt(endExcl.minusDays(1))) }
        if (ui.interval != null) TextButton(onClick = { vm.setInterval(null) }) { Text("Trimestre") }
    }
    editing?.let { which ->
        val initial = if (which == 0) start else endExcl.minusDays(1)
        val state = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { editing = null },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val d = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                        val range = if (which == 0) d to maxOf(endExcl, d.plusDays(1)) else minOf(start, d) to d.plusDays(1)
                        vm.setInterval(range)
                    }
                    editing = null
                }) { Text("Aceptar") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancelar") } },
        ) { DatePicker(state) }
    }
}

// --- tabla genérica ordenable, exportable a PNG ---

@Composable
private fun StatTable(
    title: String,
    headers: List<String>,
    widths: List<Dp>,
    rows: List<List<Cell>>,
    highlightMax: Set<Int> = emptySet(),
    initialSort: Int? = null,
    onRow: ((Int) -> Unit)? = null,
) {
    var sortCol by rememberSaveable(title) { mutableStateOf(initialSort ?: -1) }
    var asc by rememberSaveable(title) { mutableStateOf(false) }
    val capture = rememberGraphicsLayer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val order = remember(rows, sortCol, asc) {
        val idx = rows.indices.toList()
        when {
            sortCol < 0 -> idx
            sortCol == 0 -> idx.sortedBy { rows[it][0].text.lowercase() }.let { if (asc) it else it.reversed() }
            else -> idx.sortedBy { rows[it][sortCol].sort }.let { if (asc) it else it.reversed() }
        }
    }
    val maxes = highlightMax.associateWith { col -> rows.maxOfOrNull { it[col].sort } ?: 0.0 }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
        Text(title.uppercase(), Modifier.weight(1f).padding(vertical = 8.dp), style = captionStyle, color = MaterialTheme.colorScheme.primary)
        IconButton(onClick = { scope.launch { shareCapture(context, capture, "shifter_" + title.take(24).replace(Regex("[^A-Za-z0-9]+"), "_")) } }) {
            Icon(Icons.Filled.Share, "Exportar tabla", Modifier.size(18.dp))
        }
    }
    Card {
      androidx.compose.foundation.layout.BoxWithConstraints {
        // si la tabla cabe, la primera columna absorbe el sobrante (sin hueco a la derecha de "Total")
        val natural = widths.fold(24.dp) { a, b -> a + b }
        val widths = if (natural < maxWidth) listOf(widths[0] + (maxWidth - natural)) + widths.drop(1) else widths
        Column(Modifier.capturable(capture).horizontalScroll(rememberScrollState())) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                headers.forEachIndexed { i, h ->
                    val arrow = if (sortCol == i) (if (asc) " ▲" else " ▼") else ""
                    Text(
                        h + arrow,
                        Modifier.width(widths[i]).clickable { if (sortCol == i) asc = !asc else { sortCol = i; asc = i == 0 } }.padding(vertical = 4.dp),
                        textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                        style = captionStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            if (rows.isEmpty()) Text("Sin registros", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            order.forEach { r ->
                HorizontalDivider(Modifier.width(widths.fold(24.dp) { a, b -> a + b }), color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.then(if (onRow != null) Modifier.clickable { onRow(r) } else Modifier).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rows[r].forEachIndexed { i, cell ->
                        val top = i in highlightMax && cell.sort > 0 && cell.sort == maxes[i]
                        Text(
                            cell.text,
                            Modifier.width(widths[i]),
                            textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                            fontWeight = if (i == 0 || top) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (top) LocalPalette.current.warn else MaterialTheme.colorScheme.onSurface,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
      }
    }
}

/** Detalle de una asignación o combinación: personas y conteos (modales de la web). */
@Composable
private fun PanelSheet(panel: Panel, idx: StatsIndex, pid: Int, onDismiss: () -> Unit) {
    val periods = listOf(Period.Month, Period.Year, Period.Total)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            when (panel) {
                is Panel.Task -> {
                    val rows = idx.data.people.map { p -> listOf(Cell(p.display, 0.0)) + periods.map { c(idx.taskCount(p.id, panel.key, it)) } }
                        .filter { r -> r.drop(1).any { it.sort > 0 } }
                        .sortedByDescending { it[3].sort }
                    Text("Asignación ${panel.key}", style = MaterialTheme.typography.titleLarge)
                    StatTable("Personas con ${panel.key}", listOf("Persona", "Mes", "Año", "Total"), listOf(140.dp, 56.dp, 56.dp, 56.dp), rows)
                }
                is Panel.Combo -> {
                    val members = COMBOS[panel.key].orEmpty()
                    Text("Combinación ${panel.key}", style = MaterialTheme.typography.titleLarge)
                    if (panel.mine) {
                        val rows = members.map { m -> listOf(Cell(m, 0.0)) + periods.map { c(idx.taskCount(pid, m, it)) } }
                        StatTable("${idx.data.person(pid)?.display ?: ""} por asignación", listOf("Asignación", "Mes", "Año", "Total"), listOf(140.dp, 56.dp, 56.dp, 56.dp), rows)
                    } else {
                        val rows = idx.data.people.map { p -> listOf(Cell(p.display, 0.0)) + periods.map { c(idx.comboCount(p.id, members, it)) } }
                            .filter { r -> r.drop(1).any { it.sort > 0 } }
                            .sortedByDescending { it[3].sort }
                        StatTable("Personas con ${panel.key}", listOf("Persona", "Mes", "Año", "Total"), listOf(140.dp, 56.dp, 56.dp, 56.dp), rows)
                    }
                }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column { content() }
    }
}
