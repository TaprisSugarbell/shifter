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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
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
import dev.shifter.mobile.RangeStats
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.fmtSaldo
import dev.shifter.mobile.StatsIndex
import dev.shifter.mobile.UiState
import dev.shifter.mobile.fmtMinutes
import dev.shifter.mobile.shiftCounts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Iconos de la barra de abajo que material-icons-core no trae. Rellenos, como los que sí trae. */
val MoneyIcon: ImageVector by lazy {
    ImageVector.Builder("money", 24.dp, 24.dp, 24f, 24f).path(
        // billete con la moneda calada en medio: con relleno normal el círculo se pintaría encima
        // del billete y el icono salía como un ladrillo
        fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd,
    ) {
        moveTo(3f, 6.5f); horizontalLineTo(21f); verticalLineTo(17.5f); horizontalLineTo(3f); close()
        moveTo(12f, 8.6f); curveTo(13.9f, 8.6f, 15.4f, 10.1f, 15.4f, 12f)
        curveTo(15.4f, 13.9f, 13.9f, 15.4f, 12f, 15.4f)
        curveTo(10.1f, 15.4f, 8.6f, 13.9f, 8.6f, 12f)
        curveTo(8.6f, 10.1f, 10.1f, 8.6f, 12f, 8.6f); close()
    }.build()
}

val SwapIcon: ImageVector by lazy {
    ImageVector.Builder("swap", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.Black)) {
        // dos flechas opuestas: lo mismo que la marca ⇄ de los cambios en el calendario
        moveTo(15.5f, 3.5f); lineTo(21f, 8.2f); lineTo(15.5f, 12.9f); verticalLineTo(9.7f)
        horizontalLineTo(4f); verticalLineTo(6.7f); horizontalLineTo(15.5f); close()
        moveTo(8.5f, 11.1f); verticalLineTo(14.3f); horizontalLineTo(20f); verticalLineTo(17.3f)
        horizontalLineTo(8.5f); verticalLineTo(20.5f); lineTo(3f, 15.8f); close()
    }.build()
}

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
    if (ui.statsV2) return StatsV2Screen(ui, vm) // Ajustes avanzados → Nuevas estadísticas (experimental)
    LaunchedEffect(ui.serverUrl, ui.data) { vm.loadStats() } // se recalcula cuando cambian los datos (web o app)
    val stats = ui.stats
    val person = ui.person
    var view by rememberSaveable { mutableStateOf(0) } // 0 = Individual, 1 = Todos, 2 = Año, 3 = Total
    val all = view == 1
    var pickPerson by rememberSaveable { mutableStateOf(false) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var detalle by remember { mutableStateOf<TopInfo?>(null) }
    val capture = rememberGraphicsLayer()
    var capturando by remember { mutableStateOf(false) } // solo al compartir se graba la capa
    val shareBg = MaterialTheme.colorScheme.background.toArgb()
    val shareFg = MaterialTheme.colorScheme.onBackground.toArgb()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val interval = ui.interval ?: StatsIndex.currentQuarter()
    val idx = remember(stats, ui.month, interval) { stats?.let { StatsIndex(it, ui.month, interval) } }

    RefreshBox(vm) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (person != null) PersonButton(person, { pickPerson = true }, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                if (!dev.shifter.mobile.LocalReceptor.current) IconButton(
                    onClick = {
                        scope.launch {
                            capturando = true
                            repeat(3) { androidx.compose.runtime.withFrameNanos { } }
                            shareCapture(
                                context, capture, "shifter_resumen_${ui.month}_${if (all) "todos" else person?.display ?: ""}",
                                ShareHeader(
                                    when (view) {
                                        2 -> "${ui.month.year}"
                                        3 -> "Todo el plan"
                                        else -> "${monthName(ui.month.month)} ${ui.month.year}"
                                    },
                                    if (all) null else person?.name,
                                    when (view) {
                                        1 -> "Resumen de todo el equipo"
                                        2 -> "Resumen del año"
                                        3 -> "Resumen de todo el plan"
                                        else -> "Resumen del mes"
                                    },
                                    shareBg, shareFg,
                                ),
                            )
                            capturando = false
                        }
                    },
                    enabled = idx != null,
                ) { Icon(Icons.Filled.Share, "Exportar imagen") }
            }
            Spacer(Modifier.height(4.dp))
            MonthBar(ui, vm)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                listOf("Individual", "Todos", "Año", "Total").forEachIndexed { i, label ->
                    SegmentedButton(selected = view == i, onClick = { view = i }, shape = SegmentedButtonDefaults.itemShape(i, 4)) { Text(label) }
                }
            }
            if (idx == null || person == null) {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                return@Column
            }
            Column(Modifier.capturable(capture, capturando).padding(horizontal = 16.dp, vertical = 8.dp)) {
                when (view) {
                    1 -> AllStats(idx, ui, vm, onPanel = { panel = it }, onPerson = { vm.setPerson(it); view = 0 })
                    2 -> YearStats(idx.data, person.id, ui, vm, onPerson = { vm.setPerson(it) },
                        onDetalle = { rs, label -> detalle = detalleDe(idx.data, rs, person.id, label) })
                    3 -> TotalStats(idx.data, person.id, onPerson = { vm.setPerson(it) },
                        onDetalle = { rs, label -> detalle = detalleDe(idx.data, rs, person.id, label) })
                    else -> PersonStats(idx, person.id, ui, onPanel = { panel = it },
                        onDetalle = { rs, label -> detalle = detalleDe(idx.data, rs, person.id, label) })
                }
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
    if (data != null && person != null) detalle?.let { TopDialog(data, it, person.id) { detalle = null } }
}

// --- Individual ---

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonStats(idx: StatsIndex, pid: Int, ui: UiState, onPanel: (Panel) -> Unit, onDetalle: (RangeStats, String) -> Unit) {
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

    // --- más tablas del mes ---
    val rs = remember(idx, pid) { RangeStats.month(idx.data, ui.month) }
    val first = if (idx.data.firstDayMonday) java.time.DayOfWeek.MONDAY else java.time.DayOfWeek.SUNDAY
    val weeks = remember(rs, pid) { rs.weeklyMinutes(pid, first) }
    val target = (idx.data.setting("weekly_hours_target", "40").toDoubleOrNull() ?: 40.0) * 60
    StatTable("Horas por semana de ${p.display}", listOf("Semana", "Horas", "Objetivo"), listOf(150.dp, 64.dp, 80.dp),
        weeks.map { (w, m) -> listOf(Cell(w, 0.0), Cell(fmtMinutes(m), m.toDouble()), Cell(if (m > target) "pasa" else "ok", m - target)) })
    val wd = remember(rs, pid) { rs.weekdays(pid) }
    StatTable("Días trabajados por día de la semana", listOf("Día", "Días"), listOf(150.dp, 64.dp),
        WEEKDAYS.mapIndexed { i, n -> listOf(Cell(n, i.toDouble()), c(wd[i])) }, highlightMax = setOf(1))
    val detalles = remember(rs, pid) { detailRows(rs, pid) }
    StatTable("Detalles del mes", listOf("Dato", "Valor"), listOf(190.dp, 80.dp), detalles,
        onRow = { onDetalle(rs, detalles[it][0].text) })
}

private val WEEKDAYS = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo")
private val MONTHS_SHORT = listOf("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")

/**
 * Lo que se enseña al tocar una fila de «Detalles»: el top del equipo y, cuando toca, qué días
 * fueron. Las horas y los días trabajados no abren nada: son el dato en bruto.
 */
private fun detalleDe(data: ShifterState, rs: RangeStats, pid: Int, label: String): TopInfo? {
    val dias: (Int) -> List<String> = when (label) {
        "Noches" -> { id -> rs.nightDays(id) }
        "Fines de semana trabajados (días)" -> { id -> rs.weekendDayList(id) }
        else -> { _ -> emptyList() }
    }
    val medida: ((Int) -> Double)? = when (label) {
        "Noches" -> { id -> rs.nights(id).toDouble() }
        "Fines de semana trabajados (días)" -> { id -> rs.weekendDays(id).toDouble() }
        "Asuetos trabajados" -> { id -> rs.asuetosWorked(id).toDouble() }
        "Libres / descansos" -> { id -> rs.offDays(id).toDouble() }
        "No trabajado" -> { id -> rs.notWorked(id).toDouble() }
        "Racha más larga trabajando" -> { id -> rs.longestRun(id, true).toDouble() }
        "Racha más larga libre" -> { id -> rs.longestRun(id, false).toDouble() }
        "Cambios de turno" -> { id -> rs.swaps(id).toDouble() }
        "Saldo de horas anotado" -> { id -> rs.saldo(id).toDouble() }
        else -> null
    }
    val valor = medida ?: return null
    val escribe: (Double) -> String = when (label) {
        "Saldo de horas anotado" -> { v -> if (v == 0.0) "0 h" else fmtSaldo(v.toInt()) }
        "Racha más larga trabajando", "Racha más larga libre" -> { v -> "${v.toInt()} d" }
        else -> { v -> "${v.toInt()}" }
    }
    val filas = data.people.map { it.id to valor(it.id) }.filter { it.second != 0.0 }
        .sortedByDescending { it.second }.map { (id, v) -> Triple(id, escribe(v), v) }
    return TopInfo(
        "Top · $label", filas, dias(pid),
        if (label == "Cambios de turno") "Los ajustes propios no cuentan: eso lo mueve la jefa, no es un cambio con nadie." else "",
    )
}

/** Fines de semana, noches, rachas, asuetos trabajados, cambios y saldo de un rango (mes o año). */
private fun detailRows(rs: RangeStats, pid: Int): List<List<Cell>> = listOf(
    listOf(Cell("Días trabajados", 0.0), c(rs.worked(pid))),
    listOf(Cell("Horas", 0.0), Cell(fmtMinutes(rs.minutes(pid)), rs.minutes(pid).toDouble())),
    listOf(Cell("Noches", 0.0), c(rs.nights(pid))),
    listOf(Cell("Fines de semana trabajados (días)", 0.0), c(rs.weekendDays(pid))),
    listOf(Cell("Asuetos trabajados", 0.0), c(rs.asuetosWorked(pid))),
    listOf(Cell("Libres / descansos", 0.0), c(rs.offDays(pid))),
    listOf(Cell("No trabajado", 0.0), c(rs.notWorked(pid))),
    listOf(Cell("Racha más larga trabajando", 0.0), Cell("${rs.longestRun(pid, true)} d", rs.longestRun(pid, true).toDouble())),
    listOf(Cell("Racha más larga libre", 0.0), Cell("${rs.longestRun(pid, false)} d", rs.longestRun(pid, false).toDouble())),
    listOf(Cell("Cambios de turno", 0.0), c(rs.swaps(pid))),
    listOf(Cell("Saldo de horas anotado", 0.0), Cell(if (rs.saldo(pid) == 0) "0 h" else fmtSaldo(rs.saldo(pid)), rs.saldo(pid).toDouble())),
)

/**
 * Estadísticas anuales: resumen del año de la persona, mes a mes con gráfico de horas, día de la semana,
 * récords y la tabla del equipo en el año. El año es el del mes que se ve (‹ › cambian de año).
 */
@Composable
private fun YearStats(data: ShifterState, pid: Int, ui: UiState, vm: MainViewModel, onPerson: (Int) -> Unit, onDetalle: (RangeStats, String) -> Unit) {
    val year = ui.month.year
    val p = data.person(pid) ?: return
    val ys = remember(data, year) { RangeStats.year(data, year) }
    val months = remember(data, year, pid) { (1..12).map { m -> RangeStats.month(data, java.time.YearMonth.of(year, m)) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.showMonth(ui.month.minusYears(1)) }) { Text("‹", style = MaterialTheme.typography.titleLarge) }
        Text("${p.display} · $year", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        IconButton(onClick = { vm.showMonth(ui.month.plusYears(1)) }) { Text("›", style = MaterialTheme.typography.titleLarge) }
    }
    PeriodoStats(data, pid, ys, (1..12).map { MONTHS_SHORT[it - 1] to months[it - 1] }, "Mes",
        ui.month.monthValue - 1, "de $year", "horas del año", onPerson, onDetalle)
}

/**
 * Vista «Total»: lo mismo que el año pero de punta a punta del plan, año por año.
 */
@Composable
private fun TotalStats(data: ShifterState, pid: Int, onPerson: (Int) -> Unit, onDetalle: (RangeStats, String) -> Unit) {
    val p = data.person(pid) ?: return
    val anos = remember(data) { data.assignments.mapNotNull { it.date.take(4).toIntOrNull() }.distinct().sorted() }
    if (anos.isEmpty()) {
        Text("Todavía no hay nada anotado.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val ts = remember(data) { RangeStats(data, LocalDate.of(anos.first(), 1, 1), LocalDate.of(anos.last() + 1, 1, 1)) }
    val years = remember(data) { anos.map { RangeStats.year(data, it) } }
    Text(
        if (anos.size == 1) "${p.display} · ${anos.first()}" else "${p.display} · ${anos.first()} → ${anos.last()}",
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
    )
    PeriodoStats(data, pid, ts, anos.mapIndexed { i, a -> "$a" to years[i] }, "Año", null, "de todo el plan", "horas en total", onPerson, onDetalle)
}

/**
 * El cuerpo que comparten «Año» y «Siempre»: el total del tramo, las barras y las tablas, partido
 * en [trozos] (los doce meses, o un año por cada uno). [destacado] pinta una barra más fuerte.
 */
@Composable
private fun PeriodoStats(
    data: ShifterState,
    pid: Int,
    rs: RangeStats,
    trozos: List<Pair<String, RangeStats>>,
    columna: String,
    destacado: Int?,
    sufijo: String,
    horasLabel: String,
    onPerson: (Int) -> Unit,
    onDetalle: (RangeStats, String) -> Unit,
) {
    val p = data.person(pid) ?: return
    Card {
        Row(Modifier.padding(vertical = 16.dp)) {
            Stat(horasLabel, fmtMinutes(rs.minutes(pid)), Modifier.weight(1f))
            Stat("días trabajados", "${rs.worked(pid)}", Modifier.weight(1f))
            Stat("noches", "${rs.nights(pid)}", Modifier.weight(1f))
            Stat("findes", "${rs.weekendDays(pid)}", Modifier.weight(1f))
        }
    }

    // gráfico de barras: horas por trozo
    val mins = trozos.map { it.second.minutes(pid) }
    val max = (mins.maxOrNull() ?: 0).coerceAtLeast(1)
    Text("HORAS POR ${columna.uppercase()}", Modifier.padding(top = 16.dp, bottom = 8.dp), style = captionStyle, color = MaterialTheme.colorScheme.primary)
    Card {
        Row(Modifier.fillMaxWidth().height(175.dp).padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.Bottom) {
            mins.forEachIndexed { i, m ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    if (m > 0) Text("${Math.round(m / 60.0)}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(
                        Modifier.width(14.dp).height((90 * m / max).coerceAtLeast(if (m > 0) 2 else 0).dp)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(if (i == destacado) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    )
                    Text(trozos[i].first.let { if (it.length == 4) it.takeLast(2) else it.take(1) }, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    StatTable(
        "$columna a ${columna.lowercase()} de ${p.display}", listOf(columna, "Días", "Horas", "Noches", "Findes", "Libres", "Cambios", "Saldo"),
        listOf(56.dp, 50.dp, 60.dp, 60.dp, 60.dp, 60.dp, 66.dp, 64.dp),
        trozos.mapIndexed { i, (etiqueta, t) ->
            val sal = t.saldo(pid)
            listOf(Cell(etiqueta, i.toDouble()), c(t.worked(pid)), Cell(fmtMinutes(t.minutes(pid)), t.minutes(pid).toDouble()),
                c(t.nights(pid)), c(t.weekendDays(pid)), c(t.offDays(pid)), c(t.swaps(pid)), Cell(if (sal == 0) "0" else fmtSaldo(sal), sal.toDouble()))
        },
        highlightMax = setOf(2, 3),
    )
    val wd = remember(rs, pid) { rs.weekdays(pid) }
    StatTable("Días trabajados por día de la semana", listOf("Día", "Días"), listOf(150.dp, 64.dp),
        WEEKDAYS.mapIndexed { i, n -> listOf(Cell(n, i.toDouble()), c(wd[i])) }, highlightMax = setOf(1))
    val best = mins.indices.maxByOrNull { mins[it] }
    val records = remember(rs, pid, best) {
        detailRows(rs, pid) + listOfNotNull(best?.takeIf { mins[it] > 0 }?.let {
            listOf(Cell("$columna con más horas", 0.0), Cell("${trozos[it].first} (${fmtMinutes(mins[it])})", mins[it].toDouble()))
        })
    }
    StatTable("Récords y totales $sufijo", listOf("Dato", "Valor"), listOf(190.dp, 90.dp), records,
        onRow = { onDetalle(rs, records[it][0].text) })

    val team = remember(rs) {
        data.people.map { q ->
            val sal = rs.saldo(q.id)
            listOf(Cell(q.display, 0.0), Cell(fmtMinutes(rs.minutes(q.id)), rs.minutes(q.id).toDouble()), c(rs.worked(q.id)), c(rs.nights(q.id)),
                c(rs.weekendDays(q.id)), c(rs.asuetosWorked(q.id)), c(rs.longestRun(q.id, true)), c(rs.swaps(q.id)),
                Cell(if (sal == 0) "0" else fmtSaldo(sal), sal.toDouble()))
        }
    }
    StatTable("Equipo $sufijo", listOf("Persona", "Horas", "Días", "Noches", "Findes", "Asuetos", "Racha", "Cambios", "Saldo"),
        listOf(110.dp, 64.dp, 50.dp, 60.dp, 60.dp, 64.dp, 56.dp, 66.dp, 64.dp),
        team, highlightMax = setOf(1, 3, 4, 5), initialSort = 1, onRow = { onPerson(data.people[it].id) })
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
    // las tablas se calculan fuera del hilo de la pantalla y en orden: la primera (la que se ve al
    // entrar) sale enseguida y las demás van apareciendo, en vez de esperar a que estén todas
    var equipo by remember(idx) { mutableStateOf<List<List<Cell>>?>(null) }
    var tops by remember(idx) { mutableStateOf<List<List<Cell>>?>(null) }
    var turnos by remember(idx) { mutableStateOf<List<List<Cell>>?>(null) }
    var combos by remember(idx) { mutableStateOf<List<List<Cell>>?>(null) }
    var extra by remember(idx) { mutableStateOf<List<List<Cell>>?>(null) }
    var wdRows by remember(idx) { mutableStateOf<List<List<Cell>>?>(null) }
    LaunchedEffect(idx) {
        equipo = withContext(Dispatchers.Default) {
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
        tops = withContext(Dispatchers.Default) {
            idx.taskKeys.map { k ->
                listOf(Cell(k, 0.0)) + listOf(Period.Month, Period.Interval, Period.Year, Period.Total).map { p ->
                    Cell(idx.top { idx.taskCount(it, k, p) }, people.sumOf { idx.taskCount(it.id, k, p) }.toDouble())
                }
            }
        }
        turnos = withContext(Dispatchers.Default) {
            people.map { p ->
                val iv = idx.dayKinds(p.id, Period.Interval)
                val yr = idx.dayKinds(p.id, Period.Year)
                val tt = idx.dayKinds(p.id, Period.Total)
                listOf(Cell(p.display, 0.0)) + listOf("mañana", "noche", "tarde", "completo", "24h", "asueto").map { k ->
                    Cell("${iv[k]} / ${yr[k]} / ${tt[k]}", (tt[k] ?: 0).toDouble())
                }
            }
        }
        combos = withContext(Dispatchers.Default) {
            COMBOS.map { (name, members) ->
                listOf(Cell(name, 0.0)) + listOf(Period.Month, Period.Interval, Period.Year, Period.Total).map { p ->
                    Cell(idx.top { idx.comboCount(it, members, p) }, people.sumOf { idx.comboCount(it.id, members, p) }.toDouble())
                }
            }
        }
        val rs = withContext(Dispatchers.Default) { RangeStats.month(idx.data, ui.month) }
        extra = withContext(Dispatchers.Default) {
            people.map { p ->
                val sal = rs.saldo(p.id)
                listOf(Cell(p.display, 0.0), c(rs.weekendDays(p.id)), c(rs.nights(p.id)), c(rs.asuetosWorked(p.id)),
                    c(rs.longestRun(p.id, true)), c(rs.longestRun(p.id, false)), c(rs.swaps(p.id)), c(rs.notWorked(p.id)),
                    Cell(if (sal == 0) "0" else fmtSaldo(sal), sal.toDouble()))
            }
        }
        wdRows = withContext(Dispatchers.Default) {
            people.map { p -> val w = rs.weekdays(p.id); listOf(Cell(p.display, 0.0)) + (0 until 7).map { c(w[it]) } }
        }
    }

    val tEquipo = "Equipo en ${monthName(ui.month.month).lowercase()}"
    equipo.orLoading(tEquipo) { rows ->
        StatTable(
            tEquipo,
            listOf("Persona", "Días", "Horas", "M", "N", "T", "M/T", "24h", "Libre", "Asueto h", "Asig."),
            listOf(110.dp, 48.dp, 56.dp, 40.dp, 40.dp, 40.dp, 46.dp, 44.dp, 48.dp, 84.dp, 50.dp),
            rows, highlightMax = setOf(4, 9), onRow = { onPerson(people[it].id) }, initialSort = 1,
        )
    }

    IntervalPicker(ui, vm)

    tops.orLoading("Personas por asignación") { rows ->
        StatTable("Personas por asignación", listOf("Asignación", "Mes", "Intervalo", "Año", "Total"),
            listOf(84.dp, 120.dp, 120.dp, 120.dp, 120.dp), rows,
            onRow = { onPanel(Panel.Task(rows[it][0].text)) })
    }

    turnos.orLoading("Turnos por persona (intervalo / año / total)") { rows ->
        StatTable("Turnos por persona (intervalo / año / total)", listOf("Persona", "Mañana", "Noche", "Tarde", "M/T", "24h", "Asueto d"),
            listOf(110.dp, 96.dp, 96.dp, 96.dp, 96.dp, 96.dp, 96.dp), rows, onRow = { onPerson(people[it].id) })
    }

    combos.orLoading("Personas por combinación") { rows ->
        StatTable("Personas por combinación", listOf("Combinación", "Mes", "Intervalo", "Año", "Total"),
            listOf(96.dp, 120.dp, 120.dp, 120.dp, 120.dp), rows,
            onRow = { onPanel(Panel.Combo(rows[it][0].text, mine = false)) })
    }

    val tExtra = "Fines de semana, rachas y saldo en ${monthName(ui.month.month).lowercase()}"
    extra.orLoading(tExtra) { rows ->
        StatTable(tExtra,
            listOf("Persona", "Findes", "Noches", "Asuetos", "Racha T", "Racha L", "Cambios", "NT", "Saldo"),
            listOf(110.dp, 60.dp, 60.dp, 64.dp, 64.dp, 64.dp, 66.dp, 44.dp, 64.dp),
            rows, highlightMax = setOf(1, 2, 4), onRow = { onPerson(people[it].id) })
    }

    wdRows.orLoading("Días trabajados por día de la semana") { rows ->
        StatTable("Días trabajados por día de la semana", listOf("Persona", "L", "M", "X", "J", "V", "S", "D"),
            listOf(110.dp, 36.dp, 36.dp, 36.dp, 36.dp, 36.dp, 36.dp, 36.dp), rows, highlightMax = setOf(6, 7), onRow = { onPerson(people[it].id) })
    }
}

/** La tabla cuando ya está, y mientras tanto su título con el indicador de que se está calculando. */
@Composable
private fun List<List<Cell>>?.orLoading(title: String, table: @Composable (List<List<Cell>>) -> Unit) {
    val rows = this
    if (rows == null) {
        SectionTitle(title)
        Row(
            Modifier.fillMaxWidth().padding(vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
    } else {
        table(rows)
    }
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
    var capturando by remember { mutableStateOf(false) } // solo al compartir se graba la capa
    val tableBg = MaterialTheme.colorScheme.background.toArgb()
    val tableFg = MaterialTheme.colorScheme.onBackground.toArgb()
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
        if (!dev.shifter.mobile.LocalReceptor.current) IconButton(onClick = {
            scope.launch {
                capturando = true
                repeat(3) { androidx.compose.runtime.withFrameNanos { } }
                shareCapture(
                    context, capture, "shifter_" + title.take(24).replace(Regex("[^A-Za-z0-9]+"), "_"),
                    ShareHeader(title.replaceFirstChar { it.uppercase() }, null, null, tableBg, tableFg),
                )
                capturando = false
            }
        }) {
            Icon(Icons.Filled.Share, "Exportar tabla", Modifier.size(18.dp))
        }
    }
    Card {
      androidx.compose.foundation.layout.BoxWithConstraints {
        // si la tabla cabe, la primera columna absorbe el sobrante (sin hueco a la derecha de "Total")
        val natural = widths.fold(24.dp) { a, b -> a + b }
        val widths = if (natural < maxWidth) listOf(widths[0] + (maxWidth - natural)) + widths.drop(1) else widths
        Column(Modifier.capturable(capture, capturando).horizontalScroll(rememberScrollState())) {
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
