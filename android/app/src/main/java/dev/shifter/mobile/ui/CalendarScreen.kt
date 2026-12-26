package dev.shifter.mobile.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shifter.mobile.Assignment
import dev.shifter.mobile.CompareMode
import dev.shifter.mobile.Conn
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.Person
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.Shift
import dev.shifter.mobile.Tool
import dev.shifter.mobile.UiState
import dev.shifter.mobile.appliedBefore
import dev.shifter.mobile.shownTask
import dev.shifter.mobile.taskLabel
import dev.shifter.mobile.balanceOn
import dev.shifter.mobile.balanceUpTo
import dev.shifter.mobile.fmtSaldo
import dev.shifter.mobile.saldoPhrase
import dev.shifter.mobile.hasCustom
import dev.shifter.mobile.matchScore
import dev.shifter.mobile.meetingDay
import dev.shifter.mobile.payDay
import dev.shifter.mobile.meetingDayConfigured
import dev.shifter.mobile.payDayConfigured
import dev.shifter.mobile.turnsUntil
import dev.shifter.mobile.meetTarget
import dev.shifter.mobile.payTarget
import dev.shifter.mobile.summary
import dev.shifter.mobile.dayHours
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

private val DIAS_LARGOS = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")

val PayColor = Color(0xFFF1C40F)
val MeetColor = Color(0xFFA78BFA)
val LeadColor = Color(0xFFE74C3C) // jefe de turno: insignia en la esquina, como las de pago y reunión

@Composable
fun SyncPill(ui: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    var cola by rememberSaveable { mutableStateOf(false) }
    val (color, text) = when {
        ui.serverUrl.isEmpty() -> MaterialTheme.colorScheme.outline to "Sin PC · los cambios se guardan en este móvil"
        ui.syncing -> MaterialTheme.colorScheme.primary to "Sincronizando con la PC…"
        // con la PC puesta los cambios viajan solos en unos segundos: no se cuentan ni se avisan
        ui.busy && ui.conn == Conn.Online -> MaterialTheme.colorScheme.primary to "Guardando en la PC…"
        // tres días sin PC: este móvil es el original y deja de avisar como si faltara algo
        ui.phoneIsMaster -> p.ok to "Este móvil es el original · la PC lleva ${ui.daysOffline} días apagada"
        ui.busy -> p.warn to "${ui.pending} cambio${if (ui.pending != 1) "s" else ""} por enviar a la PC"
        ui.conn == Conn.Online -> p.ok to "Al día con la PC" + (ui.syncedAt?.let { " · ${formatTime(it)}" } ?: "")
        ui.conn == Conn.Syncing -> MaterialTheme.colorScheme.primary to "Sincronizando…"
        else -> p.warn to (ui.syncedAt?.let { "PC no disponible · al día a las ${formatTime(it)}" } ?: "PC no disponible")
    }
    // con cambios en espera el aviso se toca y enseña cuáles son: antes era texto muerto
    Row(
        if (ui.busy) modifier.clip(RoundedCornerShape(8.dp)).clickable { cola = true }.padding(horizontal = 4.dp, vertical = 2.dp) else modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(
            if (ui.busy) "$text ›" else text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (cola) PendingDialog(ui, vm) { cola = false }
}

/** Qué espera a la PC: se puede enviar ya o quitar uno de la cola. */
@Composable
private fun PendingDialog(ui: UiState, vm: MainViewModel, onDismiss: () -> Unit) {
    // la lista se rehace cuando cambia el número en espera (al descartar uno o al enviarlos)
    val ops = remember(ui.pending) { vm.pendingOps() }
    var borrar by rememberSaveable { mutableStateOf<String?>(null) }
    if (ops.isEmpty()) { onDismiss(); return }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${ops.size} cambio${if (ops.size != 1) "s" else ""} por enviar") },
        text = {
            Column {
                Text(
                    if (ui.online) "Se envían solos a la PC. Puedes quitar uno si no lo querías."
                    else "La PC no está disponible: esperan aquí. Puedes quitar uno si no lo querías.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(ops, key = { it.id }) { op ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(op.what, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text(
                                    listOf(op.detail, formatTime(op.ts)).filter { it.isNotEmpty() }.joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            // mientras se está enviando no se quita nada: ese cambio puede ir ya de camino
                            IconButton(enabled = !ui.syncing, onClick = { borrar = op.id }) {
                                Icon(Icons.Filled.Close, "Quitar de la cola", tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !ui.syncing, onClick = { vm.syncNow(); onDismiss() }) { Text("Enviar ahora") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
    borrar?.let { id ->
        ConfirmDialog(
            "Quitar de la cola",
            "Ese cambio no se envía a la PC y el móvil vuelve a como estaba sin él. Si otro cambio posterior dependía de este, se quedará sin efecto.",
            "Quitar", danger = true,
            onConfirm = { vm.dropPending(id); borrar = null },
            onDismiss = { borrar = null },
        )
    }
}

fun formatTime(millis: Long): String {
    val t = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
    val today = t.toLocalDate() == LocalDate.now()
    return if (today) "%02d:%02d".format(t.hour, t.minute) else "%02d/%02d %02d:%02d".format(t.dayOfMonth, t.monthValue, t.hour, t.minute)
}

@Composable
fun Avatar(p: Person, sizeDp: Int) {
    val c = p.color.toColor()
    Box(Modifier.size(sizeDp.dp).clip(CircleShape).background(c), contentAlignment = Alignment.Center) {
        Text(p.display.take(1).uppercase(), color = contrastOn(c), fontSize = (sizeDp * 0.45f).sp, fontWeight = FontWeight.Bold)
    }
}

/** Fila de mes: ‹ Noviembre 2026 › y botón Hoy. Desliza también el calendario para cambiar de mes. */
@Composable
fun MonthBar(ui: UiState, vm: MainViewModel, trailing: @Composable () -> Unit = {}) {
    var picker by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.goMonth(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Mes anterior") }
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { picker = true }.padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${monthName(ui.month.month)} ${ui.month.year}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(" ▾", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            SyncDot(ui) // estado de la PC en un punto (el texto completo está en Más)
        }
        IconButton(onClick = { vm.goMonth(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Mes siguiente") }
        if (ui.month != YearMonth.now()) TextButton(onClick = vm::goToday, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Hoy") }
        trailing()
    }
    if (picker) MonthPicker(ui.month, ui.data, ui.person?.id, onPick = { vm.showMonth(it); picker = false }, onDismiss = { picker = false })
}

/**
 * «Deslizar para refrescar» que sí se cierra: el indicador se activa al soltar y se oculta cuando termina la
 * sincronización (antes siempre era isRefreshing = false y se quedaba a medias). Sin PC solo hace la animación.
 */
@Composable
fun RefreshBox(vm: MainViewModel, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch { try { vm.refreshNow() } finally { refreshing = false } }
        },
        content = content,
    )
}

/** Punto de estado de sincronización: verde al día, naranja pendiente/sin PC disponible, gris sin PC. */
@Composable
private fun SyncDot(ui: UiState) {
    val p = LocalPalette.current
    val color = when {
        ui.standalone -> MaterialTheme.colorScheme.outline
        ui.syncing || ui.conn == Conn.Syncing -> MaterialTheme.colorScheme.primary
        ui.conn == Conn.Online -> p.ok // con PC los cambios se envían solos: no es un aviso
        ui.phoneIsMaster -> p.ok // el móvil es el original: tampoco
        else -> p.warn
    }
    Box(Modifier.size(9.dp).clip(CircleShape).background(color))
}

/**
 * Fila compacta sobre el calendario: pago, reunión y saldo de horas como chips pequeños (antes eran tarjetas
 * grandes que empujaban el calendario hacia abajo). Al tocarlos se abre el detalle.
 */
@Composable
private fun InfoChips(data: ShifterState, ui: UiState, vm: MainViewModel, person: Person) {
    val month = ui.month
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val pay = data.payTarget(month)
    val meet = data.meetTarget(month)
    val saldo = remember(data, person.id, month) { data.balanceUpTo(person.id, month.plusMonths(1).atDay(1).toString()) }
    fun fmt(d: LocalDate) = "${dayName(d.dayOfWeek, short = true).take(3).lowercase()} ${d.dayOfMonth}"
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (pay != null) MiniChip("$", PayColor, "${fmt(pay.date)} · ${data.turnsUntil(person.id, pay.date)}t", "pay" in ui.highlight) { open = "pay" }
        MiniChip("⚑", MeetColor, "${fmt(meet.date)} · ${data.turnsUntil(person.id, meet.date)}t", "meet" in ui.highlight) { open = "meet" }
        if (saldo.total != 0 || saldo.open.isNotEmpty()) {
            val p = LocalPalette.current
            val c = if (saldo.total > 0) p.ok else if (saldo.total < 0) p.danger else MaterialTheme.colorScheme.outline
            MiniChip("±", c, fmtSaldo(saldo.total), false) { open = "saldo" }
        }
    }
    when (open) {
        "pay", "meet" -> SpecialSheet(open!!, data, ui, vm) { open = null }
        "saldo" -> androidx.compose.material3.AlertDialog(
            onDismissRequest = { open = null },
            icon = {
                val p = LocalPalette.current
                Badge("±", if (saldo.total > 0) p.ok else if (saldo.total < 0) p.danger else MaterialTheme.colorScheme.outline, 32)
            },
            title = { Text("Horas de ${person.display}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    InfoBlock {
                        Text("Saldo al cierre de ${monthName(month.month).lowercase()}", style = MaterialTheme.typography.titleMedium)
                        Text(
                            fmtSaldo(saldo.total), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black,
                        )
                        Text(saldoPhrase(saldo.total), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (saldo.open.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        InfoBlock {
                            Text("Pendiente", style = MaterialTheme.typography.labelLarge)
                            saldo.open.forEach { b ->
                                val d = LocalDate.parse(b.date)
                                Text("${d.dayOfMonth}/${d.monthValue}  ${fmtSaldo(b.minutes)}  ${b.reason.ifEmpty { "Ajuste propio" }}",
                                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Text("«Saldar» elige qué días pasan a Libre (o qué libres trabaja si debe horas).", Modifier.padding(top = 10.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                val total = data.balanceUpTo(person.id).total
                if (total != 0 && ui.canEdit) TextButton(onClick = { open = "saldar" }) { Text("Saldar…") }
            },
            dismissButton = { TextButton(onClick = { open = null }) { Text("Cerrar") } },
        )
        "saldar" -> SaldarDialog(data, person.id, data.balanceUpTo(person.id).total, vm,
            onPaid = {
                val t = data.balanceUpTo(person.id).total
                vm.addBalance(person.id, LocalDate.now(), -t, "Pagado"); open = null
            }) { open = null }
    }
}

@Composable
private fun MiniChip(symbol: String, color: Color, text: String, on: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (on) color.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (on) color else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(start = 4.dp, end = 10.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Badge(symbol, color, 20)
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** Selector de mes por año (el desplegable del título en la web). */
@Composable
private fun MonthPicker(current: YearMonth, data: ShifterState?, personId: Int?, onPick: (YearMonth) -> Unit, onDismiss: () -> Unit) {
    var year by rememberSaveable { mutableStateOf(current.year) }
    // mapa de calor: los mismos días que cuenta el número de la persona en Equipo (fechas con algo puesto)
    val painted = remember(data, personId, year) {
        val counts = IntArray(12)
        if (data != null && personId != null) {
            val prefix = "%04d-".format(year)
            data.assignments.asSequence()
                .filter { it.personId == personId && it.date.startsWith(prefix) }
                .map { it.date }.distinct().forEach { counts[it.substring(5, 7).toInt() - 1]++ }
        }
        counts
    }
    val accent = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.surfaceContainerHigh
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onPick(YearMonth.now()) }) { Text("Hoy") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { year-- }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Año anterior") }
                Text("$year", Modifier.weight(1f), textAlign = TextAlign.Center)
                IconButton(onClick = { year++ }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Año siguiente") }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..12).chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { m ->
                            val ym = YearMonth.of(year, m)
                            val on = ym == current
                            val n = painted[m - 1]
                            val frac = n.toFloat() / ym.lengthOfMonth()
                            val bg = if (n == 0) empty else androidx.compose.ui.graphics.lerp(empty, accent, 0.18f + 0.6f * frac)
                            Surface(
                                onClick = { onPick(ym) },
                                shape = RoundedCornerShape(10.dp),
                                color = bg,
                                border = if (on) BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface) else null,
                                modifier = Modifier.weight(1f),
                            ) {
                                Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        monthName(ym.month).take(3),
                                        textAlign = TextAlign.Center,
                                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                        color = if (n == 0) MaterialTheme.colorScheme.onSurfaceVariant else contrastOn(bg),
                                    )
                                    Text(
                                        if (n == 0) "—" else "$n d",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (n == 0) MaterialTheme.colorScheme.onSurfaceVariant else contrastOn(bg).copy(alpha = 0.8f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
fun CalendarScreen(ui: UiState, vm: MainViewModel) {
    val data = ui.data
    val person = ui.person
    var openDay by rememberSaveable { mutableStateOf<String?>(null) }
    var pickPerson by rememberSaveable { mutableStateOf(false) }
    var pickCompare by rememberSaveable { mutableStateOf(false) }
    val capture = rememberGraphicsLayer()
    var capturando by remember { mutableStateOf(false) } // solo al compartir se graba la capa
    val shareBg = MaterialTheme.colorScheme.background.toArgb()
    val shareFg = MaterialTheme.colorScheme.onBackground.toArgb()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // hueco bajo el calendario = lo que mide de verdad la barra de edición (el panel de un cambio en
    // «Modo pasado» y «Solo yo» es mucho más alto, y antes tapaba la última fila del mes)
    val densidad = androidx.compose.ui.platform.LocalDensity.current
    var barraAlto by remember { androidx.compose.runtime.mutableStateOf(220.dp) }

    Box(Modifier.fillMaxSize()) {
        RefreshBox(vm) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                // cabecera compacta: persona (con su color) · comparar · compartir
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (person != null) PersonButton(person, { pickPerson = true }, Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                    if (data != null && person != null) {
                        val n = ui.compareIds.size
                        IconButton(
                            onClick = { pickCompare = true },
                            // el ⇄ es un carácter, no un icono: sin esto TalkBack no sabe decirlo
                            modifier = Modifier.semantics { contentDescription = "Comparar con otras personas" },
                        ) {
                            androidx.compose.material3.BadgedBox(badge = { if (n > 0) androidx.compose.material3.Badge { Text("$n") } }) {
                                Text("⇄", fontSize = 20.sp, fontWeight = FontWeight.Bold,
                                    color = if (n > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    // el receptor no exporta ni comparte: solo mira el plan que le pasaron
                    if (!dev.shifter.mobile.LocalReceptor.current) IconButton(
                        onClick = {
                            // Ajustes: diseño de la web (dibujado aparte) o como se ve en la app (captura del calendario)
                            val d = data
                            val p = person
                            if (d != null && p != null) scope.launch {
                                val name = calendarFileName(d, ui.month, p.id, ui.compareIds)
                                if (ui.shareAppLook) {
                                    // se graba la capa y se deja dibujar antes de leerla
                                    capturando = true
                                    repeat(3) { androidx.compose.runtime.withFrameNanos { } }
                                    shareCapture(
                                        context, capture, name,
                                        ShareHeader(
                                            "${monthName(ui.month.month)} ${ui.month.year}",
                                            p.name,
                                            compareNote(d, p.id, ui.compareIds, ui.compareMode),
                                            shareBg, shareFg,
                                        ),
                                    )
                                    capturando = false
                                }
                                else SharePreview.show(
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                        buildCalendarBitmap(d, ui.month, p.id, ui.compareIds, ui.compareMode)
                                    },
                                    name,
                                )
                            }
                        },
                        enabled = data != null,
                    ) { Icon(Icons.Filled.Share, "Exportar imagen") }
                }
                MonthBar(ui, vm)
                EntregasAviso(ui, vm)
                if (data == null || person == null) {
                    EmptyState(ui)
                    return@Column
                }
                if (ui.compareIds.isNotEmpty()) CompareBar(ui, data, vm, onAdd = { pickCompare = true })
                Column(Modifier.capturable(capture, capturando).padding(bottom = 8.dp)) {
                    InfoChips(data, ui, vm, person)
                    // La rejilla tiene el alto fijo de la pantalla: con la letra del sistema al 150 %
                    // la del turno se montaba encima del número del día. Aquí crece hasta un 15 %,
                    // como las pestañas de abajo; el texto entero está a un toque, en la hoja del día.
                    val dens = LocalDensity.current
                    CompositionLocalProvider(
                        LocalDensity provides Density(dens.density, dens.fontScale.coerceAtMost(1.15f)),
                    ) {
                        // sin el UiState entero: así abrir o cerrar la barra no vuelve a componer el mes
                        MonthGrid(
                            ui.month, data, person.id, ui.compareIds, ui.compareMode, ui.swap, ui.highlight,
                            onSwipe = vm::goMonth,
                        ) { d ->
                            if (!vm.applyTool(d)) openDay = d.toString()
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    SummaryCard(data, person, ui.month)
                }
                Spacer(Modifier.height(if (ui.editing) barraAlto + 16.dp else 88.dp))
            }
        }

        if (data != null && person != null) {
            AnimatedVisibility(
                visible = !ui.editing,
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) {
                if (ui.canEdit) androidx.compose.material3.FloatingActionButton(onClick = { vm.setEditing(true) }) {
                    Icon(Icons.Filled.Edit, "Editar con barra rápida")
                }
            }
            AnimatedVisibility(
                visible = ui.editing,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
            ) {
                Box(
                    Modifier.onSizeChanged { barraAlto = with(densidad) { it.height.toDp() } },
                ) { QuickBar(ui, data, vm) }
            }
        }
    }

    if (data != null && person != null) {
        openDay?.let(LocalDate::parse)?.let { day ->
            DaySheet(day, data, person, ui, vm, onDismiss = { openDay = null })
        }
        if (pickPerson) {
            PersonSheet(data, person.id, ui.recents, multi = false, selected = emptySet(),
                onPick = { vm.setPerson(it); pickPerson = false }, onClear = {}, onDismiss = { pickPerson = false })
        }
        if (pickCompare) {
            PersonSheet(data, person.id, ui.recents, multi = true, selected = ui.compareIds,
                onPick = vm::toggleCompare, onClear = vm::clearCompare, onDismiss = { pickCompare = false })
        }
    }
}

@Composable
private fun EmptyState(ui: UiState) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (ui.conn == Conn.Syncing) CircularProgressIndicator(Modifier.padding(bottom = 16.dp))
        Text(
            if (ui.conn == Conn.Syncing) "Descargando la base de la PC…"
            else "Aún no hay base en el móvil.\nLa primera vez hay que conectarse a la PC (misma Wi-Fi) para copiarla.",
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Personas con las que se compara + modo Turnos/Libres + leyenda. */
@Composable
private fun CompareBar(ui: UiState, data: ShifterState, vm: MainViewModel, onAdd: () -> Unit) {
    val others = ui.compareIds.mapNotNull(data::person)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onAdd,
            shape = RoundedCornerShape(50),
            color = if (others.isEmpty()) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Text(
                if (others.isEmpty()) "⇄  Comparar" else "⇄  ${others.size}",
                Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (others.isNotEmpty()) {
            SingleChoiceSegmentedButtonRow {
                listOf(CompareMode.Shifts to "Turnos", CompareMode.Free to "Libres").forEachIndexed { i, (mode, label) ->
                    SegmentedButton(
                        selected = ui.compareMode == mode,
                        onClick = { vm.setCompareMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                        icon = {},
                    ) { Text(label, fontSize = 12.sp) }
                }
            }
            others.forEach { p ->
                Surface(
                    onClick = { vm.toggleCompare(p.id) },
                    shape = RoundedCornerShape(50),
                    color = p.color.toColor().copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, p.color.toColor()),
                ) {
                    Row(Modifier.padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Avatar(p, 22)
                        Spacer(Modifier.width(6.dp))
                        Text(p.display, style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Filled.Close, "Quitar", Modifier.size(14.dp))
                    }
                }
            }
        }
    }
    if (others.isNotEmpty()) {
        val p = LocalPalette.current
        Row(Modifier.padding(horizontal = 20.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Legend(p.ok, if (ui.compareMode == CompareMode.Free) "libres juntos" else "mismo turno")
            Legend(p.warn, if (ui.compareMode == CompareMode.Free) "libre distinto" else "se solapan")
            Legend(p.danger, "no coinciden")
        }
    }
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 14.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Spacer(Modifier.width(5.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SpecialDaysLine(data: ShifterState, ui: UiState, vm: MainViewModel) {
    val month = ui.month
    val pid = ui.person?.id ?: return
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val pay = data.payTarget(month)
    val meet = data.meetTarget(month)
    fun fmt(d: LocalDate) = "${dayName(d.dayOfWeek, short = true).take(3).lowercase()} ${d.dayOfMonth}"
    // Como las cajas Pago/Reunión de la web: fecha + turnos que faltan; al tocar se abre su ventana
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        fun turns(n: Int) = "Faltan $n turno${if (n != 1) "s" else ""}"
        if (pay != null) SpecialChip("$", PayColor, "Pago ${fmt(pay.date)}", turns(data.turnsUntil(pid, pay.date)), "pay" in ui.highlight, Modifier.weight(1f)) { open = "pay" }
        SpecialChip("⚑", MeetColor, "Reunión ${fmt(meet.date)}", turns(data.turnsUntil(pid, meet.date)), "meet" in ui.highlight, Modifier.weight(1f)) { open = "meet" }
    }
    open?.let { SpecialSheet(it, data, ui, vm) { open = null } }
}

@Composable
private fun SpecialChip(symbol: String, color: Color, title: String, sub: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = if (on) color.copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, if (on) color else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Badge(symbol, color, 22)
            Spacer(Modifier.width(8.dp))
            Column {
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Bloque destacado de las tres ventanas (Pago, Reunión y Saldo): el dato grande sobre fondo propio. */
@Composable
private fun InfoBlock(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { Column(Modifier.padding(12.dp), content = content) }
}

/** Sección plegable de ajustes, igual en las tres ventanas. */
@Composable
private fun InfoSettings(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        TextButton(onClick = { open = !open }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp)) {
            Text(if (open) "▾  $title" else "▸  $title", style = MaterialTheme.typography.labelLarge)
        }
        if (open) Column(content = content)
    }
}

/** Ventana de Pago / Reunión: la cuenta atrás arriba, el salario en resumen y el día del mes en «Ajustes». */
@Composable
private fun SpecialSheet(kind: String, data: ShifterState, ui: UiState, vm: MainViewModel, onDismiss: () -> Unit) {
    val ym = ui.month
    val pay = kind == "pay"
    val base = if (pay) "pay_day" else "meeting_day"
    val monthLower = monthName(ym.month).lowercase()
    val custom = data.hasCustom(base, ym)
    val eff = if (pay) data.payDay(ym) else data.meetingDay(ym)
    val target = if (pay) data.payTarget(ym) else data.meetTarget(ym)
    var value by rememberSaveable(kind, ym.toString()) {
        mutableStateOf((if (pay) data.payDayConfigured(ym) else data.meetingDayConfigured(ym)).toString())
    }
    val today = LocalDate.now()
    val salary = pay && data.flag("finance_enabled", false)
    fun label(d: LocalDate) = "${dayName(d.dayOfWeek)} ${d.dayOfMonth} de ${monthName(d.month).lowercase()}"
    val extra = buildList {
        if (pay && eff != null && eff.dayOfMonth != minOf(data.payDayConfigured(ym), ym.lengthOfMonth())) add("trasladado por caer en domingo")
        if (!pay && !custom && data.meetingDayConfigured(ym) == 0) add("último viernes del mes")
        if (custom) add("excepción de este mes")
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Badge(if (pay) "$" else "⚑", if (pay) PayColor else MeetColor, 32) },
        title = { Text(if (pay) "Pago" else "Reunión") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                InfoBlock {
                    Text(
                        (eff?.let(::label) ?: "sin día configurado") + if (extra.isNotEmpty()) " (${extra.joinToString(", ")})" else "",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (target != null) {
                        val days = java.time.temporal.ChronoUnit.DAYS.between(today, target.date).coerceAtLeast(0)
                        val turns = data.turnsUntil(ui.person?.id ?: -1, target.date)
                        Text(
                            "Faltan $days día${if (days != 1L) "s" else ""} · $turns turno${if (turns != 1) "s" else ""}",
                            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Black,
                        )
                        Text("de ${ui.person?.display ?: ""}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (target.rolled) Text(
                            "${if (pay) "El pago" else "La reunión"} de este mes ya pasó: se cuenta hasta ${if (pay) "el próximo" else "la siguiente"} (${label(target.date)}).",
                            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, color = LocalPalette.current.warn,
                        )
                    }
                }
                // Finanzas activado: solo el resumen del salario; el desglose está en la pestaña Finanzas
                if (salary && target != null) {
                    val pid = ui.person?.id ?: -1
                    val r = remember(data, pid, target.date) { dev.shifter.mobile.Finance.compute(data, pid, YearMonth.from(target.date)) }
                    Spacer(Modifier.height(10.dp))
                    InfoBlock {
                        FinanceSummary(r)
                        Text("El desglose completo está en la pestaña Finanzas.", Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 10.dp)) {
                    Text("Resaltar en el calendario", Modifier.weight(1f))
                    Switch(checked = kind in ui.highlight, onCheckedChange = { vm.toggleHighlight(kind) })
                }
                InfoSettings("Ajustes de ${if (pay) "pago" else "reunión"}") {
                    androidx.compose.material3.OutlinedTextField(
                        value, { value = it.filter(Char::isDigit).take(2) },
                        label = { Text("${if (pay) "Día de pago" else "Día de reunión"} de $monthLower") },
                        singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        if (pay) "Solo aplica a $monthLower. Los demás meses usan el día por defecto (${data.setting("pay_day", "22")}). Si cae en domingo se adelanta al viernes."
                        else "0 = automático (último viernes del mes). Solo aplica a $monthLower.",
                        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row {
                        TextButton(
                            onClick = { vm.saveSpecialDay(base, ym, value); onDismiss() },
                            enabled = ui.canEdit && value.isNotEmpty() && (value.toIntOrNull() ?: 99) <= 31,
                        ) { Text("Guardar el día") }
                        if (custom) TextButton(onClick = { vm.saveSpecialDay(base, ym, ""); onDismiss() }, enabled = ui.canEdit) {
                            Text(if (pay) "Por defecto" else "Automático")
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun Badge(symbol: String, color: Color, sizeDp: Int) {
    Box(Modifier.size(sizeDp.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text(symbol, color = contrastOn(color), fontSize = (sizeDp * 0.6f).sp, fontWeight = FontWeight.Black, lineHeight = (sizeDp * 0.6f).sp)
    }
}

@Composable
fun MonthGrid(
    month: YearMonth,
    data: ShifterState,
    personId: Int,
    compareIds: Set<Int>,
    compareMode: dev.shifter.mobile.CompareMode,
    swap: dev.shifter.mobile.SwapDraft?,
    highlight: Set<String>,
    onSwipe: (Int) -> Unit,
    onDay: (LocalDate) -> Unit,
) {
    val first = if (data.firstDayMonday) DayOfWeek.MONDAY else DayOfWeek.SUNDAY
    val days = remember(month, first) {
        val start = month.atDay(1)
        val offset = (start.dayOfWeek.value - first.value + 7) % 7
        val gridStart = start.minusDays(offset.toLong())
        val weeks = (offset + month.lengthOfMonth() + 6) / 7
        (0 until weeks * 7).map { gridStart.plusDays(it.toLong()) }
    }
    // pago y reunión de los tres meses visibles
    val specials = remember(data, month) {
        listOf(month.minusMonths(1), month, month.plusMonths(1)).flatMap { ym ->
            listOfNotNull(data.payDay(ym)?.let { it to "pay" }, data.meetingDay(ym) to "meet")
        }.groupBy({ it.first }, { it.second })
    }
    val today = LocalDate.now()
    // opciones de la web (Opciones → Calendario / Apariencia)
    val base = LocalPalette.current
    val palette = base.copy(
        weekend = data.setting("weekend_border_color").let { if (it.isEmpty()) base.weekend else ShifterState.parseColor(it, 0xFFF1C40F).toColor() },
        weekendLetter = data.setting("weekend_letter_color").let { if (it.isEmpty()) base.weekendLetter else ShifterState.parseColor(it, 0xFFE74C3C).toColor() },
    )
    val showWeekend = data.flag("highlight_weekends")
    val showAdjacent = data.flag("show_adjacent_days")
    val showWeekNo = data.flag("show_week_of_month")
    val showWeekHours = data.flag("show_week_hours")
    val target = data.setting("weekly_hours_target", "40").toDoubleOrNull() ?: 40.0
    // días con cambio pendiente de esta persona y días elegidos en "Crear cambio"
    val pendingSwapDays = remember(data, personId) {
        data.swaps.filter { it.pending && (it.personA == personId || it.personB == personId) }
            .flatMap { (it.itemsA + it.itemsB).map { i -> i.date } }.toSet()
    }
    val selected = swap?.let { sw -> (sw.mine.map { it.date } + sw.days).toSet() }.orEmpty()
    // cambios aplicados: lo de antes se dibuja abajo del turno nuevo (como la web)
    val before = remember(data, personId) { data.appliedBefore(personId) }
    // "Resaltar en calendario" de Pago / Reunión
    val highlighted = buildMap {
        if ("pay" in highlight) data.payDay(month)?.let { put(it.toString(), PayColor) }
        if ("meet" in highlight) put(data.meetingDay(month).toString(), MeetColor)
    }
    var drag by remember { mutableStateOf(0f) }
    Column(
        Modifier.padding(horizontal = 10.dp).pointerInput(month) {
            detectHorizontalDragGestures(
                onDragStart = { drag = 0f },
                onDragEnd = { if (abs(drag) > 120) onSwipe(if (drag < 0) 1 else -1) },
                onHorizontalDrag = { _, dx -> drag += dx },
            )
        },
    ) {
        val weekCol = showWeekNo || showWeekHours
        Row {
            if (weekCol) Spacer(Modifier.width(34.dp))
            for (i in 0 until 7) {
                val dow = first.plus(i.toLong())
                val weekend = dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY
                Text(
                    dayName(dow, short = true).take(3).uppercase(),
                    Modifier.weight(1f).padding(bottom = 6.dp),
                    textAlign = TextAlign.Center,
                    style = captionStyle,
                    color = if (weekend) palette.weekendLetter else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        days.chunked(7).forEachIndexed { wi, week ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (weekCol) {
                    // como la columna S1/S2 de la web: semana del mes y horas de la persona en esa semana (solo días del mes)
                    val hours = week.filter { YearMonth.from(it) == month }.sumOf { d -> data.dayHours(personId, d.toString()) }
                    Column(Modifier.width(30.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (showWeekNo) Text("S${wi + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (showWeekHours) Text(
                            "%.0fh".format(hours),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hours > target) palette.danger else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                week.forEach { d ->
                    val key = d.toString()
                    val inMonth = YearMonth.from(d) == month
                    if (!inMonth && !showAdjacent) {
                        Spacer(Modifier.weight(1f).aspectRatio(0.68f))
                        return@forEach
                    }
                    CompositionLocalProvider(LocalPalette provides palette) {
                        DayCell(
                            date = d,
                            inMonth = inMonth,
                            list = data.of(personId, key),
                            data = data,
                            isToday = d == today,
                            special = specials[d].orEmpty(),
                            match = if (compareIds.isEmpty()) null else data.matchScore(personId, compareIds, key, compareMode),
                            weekendBorder = showWeekend,
                            selected = key in selected,
                            manual = (personId to key) in data.manualChanges,
                            pendingSwap = key in pendingSwapDays,
                            saldo = data.balanceOn(personId, key),
                            before = before[key].orEmpty(),
                            highlight = highlighted[key],
                            modifier = Modifier.weight(1f),
                            onClick = { onDay(d) },
                        )
                    }
                }
            }
        }
    }
}

/** Un día con Mañana y Tarde se dibuja como un solo bloque morado «M/T»; los dos turnos siguen guardados aparte. */
private val MtColor = Color(0xFF7E57C2)

/** Mañana + Noche el mismo día son 24 horas seguidas: un solo bloque, con su propio color. */
private val H24Color = Color(0xFFBE185D)

private data class CellBlock(val abbr: String, val task: String, val color: Color)

/**
 * Un día de Mañana y Tarde se pinta como un bloque M/T y uno de Mañana y Noche como un bloque 24
 * (la Noche entra a las 15:00, así que con la Mañana son 24 horas seguidas). Siguen siendo dos
 * turnos: al quitar uno, el otro se queda y vuelve a pintarse solo.
 */
private fun mergeMT(list: List<Pair<Assignment, Shift>>): List<CellBlock> {
    val i = list.indexOfFirst { it.second.group == "mañana" }
    val j = list.indexOfFirst { it.second.group == "tarde" }
    val n = list.indexOfFirst { it.second.group == "noche" }
    val other = if (j >= 0) j else n
    if (i < 0 || other < 0) return list.map { (a, s) -> CellBlock(s.abbr, shownTask(s.group, a.task), s.color.toColor()) }
    val label = if (j >= 0) "M/T" else "24"
    val color = if (j >= 0) MtColor else H24Color
    // las asignaciones de los dos turnos se juntan con barra, como el bloque: «MT/REL»
    val task = listOf(list[i].first.task, list[other].first.task).filter { it.isNotBlank() }.joinToString("/")
    return list.filterIndexed { k, _ -> k != other }
        .map { (a, s) -> if (s.group == "mañana") CellBlock(label, taskLabel(task), color) else CellBlock(s.abbr, shownTask(s.group, a.task), s.color.toColor()) }
}

/** ¿Ese bloque es un turno de trabajo? (M, T, N o los juntos M/T y 24) */
private fun esTurno(abbr: String, data: ShifterState): Boolean =
    abbr == "M/T" || abbr == "24" || data.shifts.firstOrNull { it.abbr == abbr }?.group in dev.shifter.mobile.SWAPPABLE

private fun mergeMTOld(before: List<dev.shifter.mobile.SwapItem>, data: ShifterState): List<CellBlock> {
    val groupOf = { abbr: String -> data.shifts.firstOrNull { it.abbr == abbr }?.group.orEmpty() }
    val i = before.indexOfFirst { groupOf(it.abbr) == "mañana" }
    val j = before.indexOfFirst { groupOf(it.abbr) == "tarde" }
    if (i < 0 || j < 0) return before.map { CellBlock(it.abbr, "", it.color.toColor()) }
    return before.filterIndexed { k, _ -> k != j }
        .map { if (groupOf(it.abbr) == "mañana") CellBlock("M/T", "", MtColor) else CellBlock(it.abbr, "", it.color.toColor()) }
}

@Composable
private fun DayCell(
    date: LocalDate,
    inMonth: Boolean,
    list: List<Assignment>,
    data: ShifterState,
    isToday: Boolean,
    special: List<String>,
    match: Int?,
    weekendBorder: Boolean,
    selected: Boolean,
    manual: Boolean,
    pendingSwap: Boolean,
    saldo: Int = 0,
    before: List<dev.shifter.mobile.SwapItem> = emptyList(),
    highlight: Color? = null,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(10.dp)
    val sorted = list.sortedWith(ShifterState.cellOrder(data))
    val pairs = sorted.mapNotNull { a -> data.shift(a.shiftId)?.let { a to it } }
    // un permiso o una incapacidad mandan ese día: ocupan la celda y debajo queda el turno que cubren
    // (sin tachar: ese turno no se trabaja, y sus horas tampoco cuentan en el resumen)
    val cover = pairs.firstOrNull { it.second.group == "permiso" || it.second.group == "incapacidad" }
    val covered = if (cover == null) emptyList() else pairs.filter { it !== cover }
        .map { (a, s) -> CellBlock(s.abbr, shownTask(s.group, a.task), s.color.toColor()) }
    val arriba = if (cover != null) listOf(CellBlock(cover.second.abbr, shownTask(cover.second.group, cover.first.task), cover.second.color.toColor()))
    else mergeMT(pairs.take(2))
    // debajo: lo que cubre el permiso y el turno de antes de un cambio aplicado
    val abajo = (covered + mergeMTOld(before, data)).take((3 - arriba.size).coerceAtLeast(1))
    // en un día de un cambio la asignación solo dice de qué iba el turno que se dio: se escribe en
    // ese turno (el de abajo), no en el Libre que quedó arriba (y no cuenta en las estadísticas)
    val nota = if (cover != null) null else arriba.firstOrNull { it.task.isNotEmpty() }?.task
    val notaAbajo = nota != null && pairs.all { it.second.isOff } &&
        abajo.firstOrNull()?.let { esTurno(it.abbr, data) } == true
    val main = if (notaAbajo) arriba.map { it.copy(task = "") } else arriba
    val old = if (!notaAbajo) abajo else abajo.mapIndexed { i, b -> if (i == 0) b.copy(task = nota.orEmpty()) else b }
    val rows = main.size + old.size
    val weekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
    val border = when {
        highlight != null -> BorderStroke(4.dp, highlight)
        selected -> BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface)
        isToday -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        pendingSwap && inMonth -> BorderStroke(2.dp, palette.warn)
        weekend && inMonth && weekendBorder -> BorderStroke(1.5.dp, palette.weekend.copy(alpha = 0.8f))
        else -> null
    }
    Box(
        modifier
            .aspectRatio(0.68f)
            .alpha(if (inMonth) 1f else 0.42f)
            .clip(shape)
            .background(if (main.isEmpty()) palette.cellEmpty else main.first().color)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .clickable(onClick = onClick)
            // TalkBack leía «28 M»: aquí dice el día entero. El bloque solo se calcula si hay
            // un lector de pantalla encendido, así que no cuesta nada al pintar
            .semantics {
                contentDescription = buildString {
                    append(DIAS_LARGOS[date.dayOfWeek.value - 1])
                    append(" ${date.dayOfMonth} de ${monthName(date.month).lowercase()}")
                    val dichos = (main + old).mapNotNull { b ->
                        data.shifts.firstOrNull { it.abbr == b.abbr }?.name?.let { n ->
                            n + if (b.task.isNotEmpty()) ", asignación ${b.task}" else ""
                        }
                    }
                    append(if (dichos.isEmpty()) ", sin turno" else ", " + dichos.joinToString(" y "))
                }
            },
    ) {
        if (main.isNotEmpty() || old.isNotEmpty()) {
            // franja superior libre para el número del día, con el color del primer turno
            Column(Modifier.fillMaxSize().padding(top = 12.dp)) {
                old.takeIf { main.isEmpty() }?.let { Spacer(Modifier.weight(1f)) }
                main.forEach { b ->
                    val bg = b.color
                    val fg = contrastOn(bg)
                    Box(Modifier.weight(1f).fillMaxWidth().background(bg), contentAlignment = Alignment.Center) {
                        if (rows > 1) {
                            // media celda: letra y asignación en una línea (debajo no cabía y se cortaba, p. ej. M CAP del 25/11)
                            Text(
                                b.abbr + (if (b.task.isNotEmpty()) " ${b.task}" else ""),
                                color = fg,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = if (b.task.length > 2) 9.sp else 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Clip,
                            )
                            return@Box
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                b.abbr,
                                color = fg,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = if (b.abbr.length > 2) 14.sp else 17.sp,
                                maxLines = 1,
                            )
                            if (b.task.isNotEmpty()) {
                                Text(
                                    b.task,
                                    color = fg,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Clip,
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(fg.copy(alpha = 0.18f))
                                        .padding(horizontal = 4.dp),
                                )
                            }
                        }
                    }
                }
                old.forEach { b ->
                    Box(Modifier.weight(1f).fillMaxWidth().background(b.color), contentAlignment = Alignment.Center) {
                        Text(
                            b.abbr + (if (b.task.isNotEmpty()) " ${b.task}" else ""),
                            color = contrastOn(b.color), fontWeight = FontWeight.ExtraBold, fontSize = 12.sp, maxLines = 1,
                        )
                    }
                }
            }
        }
        val numColor = if (main.isNotEmpty()) contrastOn(main.first().color).copy(alpha = 0.95f)
        else MaterialTheme.colorScheme.onSurfaceVariant
        Text("%02d".format(date.dayOfMonth), Modifier.padding(start = 4.dp, top = 2.dp), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = numColor)
        Row(Modifier.align(Alignment.TopEnd).padding(2.dp), horizontalArrangement = Arrangement.spacedBy(1.dp), verticalAlignment = Alignment.CenterVertically) {
            // saldo arriba, en la franja del número: abajo tapaba la letra del turno de antes (p. ej. la L del 25/11)
            if (saldo != 0 && inMonth) {
                Text(
                    fmtSaldo(saldo).replace(" h", ""),
                    Modifier.clip(RoundedCornerShape(4.dp)).background(if (saldo > 0) Color(0xFF16A34A) else Color(0xFFDC2626))
                        .padding(horizontal = 2.dp),
                    color = Color.White, fontSize = 7.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, lineHeight = 8.sp,
                )
            }
            if ("pay" in special) Badge("$", PayColor, 13)
            if ("meet" in special) Badge("⚑", MeetColor, 13)
        }
        if (manual || pendingSwap || before.isNotEmpty()) {
            Row(Modifier.align(Alignment.BottomStart).padding(start = 2.dp, bottom = if (match != null) 6.dp else 2.dp)) {
                if (manual) Badge("✎", Color(0xFF64748B), 13)
                // naranja si el cambio está pendiente y azul si ya se aplicó, como en la imagen de la web
                if (pendingSwap) Badge("⇄", palette.warn, 13) else if (before.isNotEmpty()) Badge("⇄", Color(0xFF4DA3FF), 13)
            }
        }
        // jefe de turno: insignia en la esquina, no pegado a la letra del turno
        if (sorted.any { it.isLead }) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 2.dp, bottom = if (match != null) 6.dp else 2.dp)) {
                Badge("▲", LeadColor, 13)
            }
        }
        if (match != null) {
            val c = when (match) { 3 -> palette.ok; 2 -> palette.warn; else -> palette.danger }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(5.dp).background(c))
        }
    }
}

/** Saldo de horas de la persona al cierre del mes que se ve, con lo que sigue pendiente (como la franja de la web). */
@Composable
private fun SaldoStrip(data: ShifterState, person: Person, month: YearMonth) {
    val info = remember(data, person.id, month) { data.balanceUpTo(person.id, month.plusMonths(1).atDay(1).toString()) }
    if (info.total == 0 && info.open.isEmpty()) return
    val palette = LocalPalette.current
    val c = when { info.total > 0 -> palette.ok; info.total < 0 -> palette.danger; else -> MaterialTheme.colorScheme.outline }
    Surface(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, c.copy(alpha = 0.6f)),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("Saldo de horas: ${person.display} ${saldoPhrase(info.total)}", color = c, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
            info.open.forEach { b ->
                val d = LocalDate.parse(b.date)
                Text(
                    "${d.dayOfMonth}/${d.monthValue} ${fmtSaldo(b.minutes)} · ${b.reason.ifEmpty { "Ajuste propio" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SummaryCard(data: ShifterState, person: Person, month: YearMonth) {
    val s = remember(data, person.id, month) { data.summary(person.id, month) }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(vertical = 16.dp)) {
            Stat("Horas", "%.0f".format(s.hours), Modifier.weight(1f))
            Stat("Trabajados", "${s.worked}", Modifier.weight(1f))
            Stat("Libres", "${s.off}", Modifier.weight(1f))
            Stat("Noches", "${s.nights}", Modifier.weight(1f))
        }
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Hoja del día (como el popover de la web y /hoy del bot): primero el equipo del día agrupado por turno y lo que
 * falta cubrir; al tocar a alguien se pinta su turno y su asignación.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DaySheet(date: LocalDate, data: ShifterState, person: Person, ui: UiState, vm: MainViewModel, onDismiss: () -> Unit) {
    val ym = YearMonth.from(date)
    var editPerson by rememberSaveable { mutableStateOf<Int?>(null) }
    var pickOther by rememberSaveable { mutableStateOf(false) }
    var hours by rememberSaveable { mutableStateOf<Int?>(null) } // asignación con horario a mano
    editPerson?.let { pid ->
        data.person(pid)?.let { p -> PersonDayDialog(date, data, p, ui, vm, onHours = { hours = it }, onDismiss = { editPerson = null }) }
    }
    hours?.let { id -> AssignmentDialog(data, date, data.assignments.firstOrNull { it.id == id }, vm, onDismiss = { hours = null }) }
    if (pickOther) {
        PersonSheet(data, null, ui.recents, multi = false, selected = emptySet(),
            onPick = { editPerson = it; pickOther = false }, onClear = {}, onDismiss = { pickOther = false }, title = "¿A quién pintas?")
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState())) {
            val first = if (data.firstDayMonday) DayOfWeek.MONDAY else DayOfWeek.SUNDAY
            val offset = (date.withDayOfMonth(1).dayOfWeek.value - first.value + 7) % 7
            Text("${dayName(date.dayOfWeek)} ${date.dayOfMonth} de ${monthName(date.month).lowercase()}", style = MaterialTheme.typography.titleLarge)
            Text(
                "Semana ${(date.dayOfMonth + offset - 1) / 7 + 1} del mes · toca a alguien para pintar su turno",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!ui.standalone && !ui.online && !ui.phoneIsMaster) {
                // una línea: ocupaba dos en cada hoja de día, siempre el mismo texto
                Text(
                    "PC no disponible · se envía cuando vuelva",
                    Modifier.padding(top = 8.dp),
                    color = LocalPalette.current.warn,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            CoverageLine(data, date)
            Spacer(Modifier.height(8.dp))
            TeamDayList(data, date, highlight = person.id, onPerson = if (ui.canEdit) { p -> editPerson = p.id } else null)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 12.dp)) {
                FilledTonalButton(onClick = { editPerson = person.id }, enabled = ui.canEdit, modifier = Modifier.weight(1f)) {
                    Text("Pintar a ${person.display}", maxLines = 1)
                }
                OutlinedButton(onClick = { pickOther = true }, enabled = ui.canEdit) { Text("+ Otra persona") }
            }

            SectionTitle("Días especiales de ${monthName(date.month).lowercase()}")
            SpecialRow("$", PayColor, "Día de pago", data.payDay(ym), date, data.hasCustom("pay_day", ym), ui.canEdit,
                onSet = { vm.setSpecialDay("pay_day", ym, date) }, onReset = { vm.setSpecialDay("pay_day", ym, null) })
            SpecialRow("⚑", MeetColor, "Reunión", data.meetingDay(ym), date, data.hasCustom("meeting_day", ym), ui.canEdit,
                onSet = { vm.setSpecialDay("meeting_day", ym, date) }, onReset = { vm.setSpecialDay("meeting_day", ym, null) })
        }
    }
}

/** Asignaciones que tiene que haber cada día (como el botón «Asignaciones» de la web). */
private val REQUIRED_TASKS = listOf("noche" to listOf("I", "J", "K"), "mañana" to listOf("A", "B", "E", "F", "G", "H"))
private val HIDDEN_GROUPS = setOf("libre", "asueto", "vacacion", "notrabajado", "promocion", "permiso")

/** Códigos de una asignación: «CD PR», «CD/PR» o «CD, PR» son dos, y "F/G" o "FG" cuentan como F y G. */
private fun taskCodes(a: Assignment): List<String> =
    dev.shifter.mobile.taskParts(a.task).flatMap { if (it == "FG") listOf("F", "G") else listOf(it) }

/** «Noche I J K ✓ · Día falta F G»: qué asignaciones faltan por cubrir ese día. */
@Composable
private fun CoverageLine(data: ShifterState, date: LocalDate) {
    val covered = remember(data, date) { data.on(date.toString()).flatMap(::taskCodes).toSet() }
    val palette = LocalPalette.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 10.dp),
    ) {
        // sin esta palabra, «Noche falta I J K» son letras sueltas para quien no las conoce
        Text(
            "Asignaciones:",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        REQUIRED_TASKS.forEach { (group, codes) ->
            val missing = codes.filter { it !in covered }
            val label = if (group == "noche") "Noche" else "Día"
            Text(
                if (missing.isEmpty()) "$label ${codes.joinToString(" ")} ✓" else "$label faltan ${missing.joinToString(" ")}",
                Modifier.clip(RoundedCornerShape(8.dp)).background((if (missing.isEmpty()) palette.ok else palette.warn).copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                color = if (missing.isEmpty()) palette.ok else palette.warn,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Pintar el turno de alguien ese día, igual que en la hoja del día (lo usa Equipo → Día). */
@Composable
fun PersonDayEditor(date: LocalDate, data: ShifterState, p: Person, ui: UiState, vm: MainViewModel, onDismiss: () -> Unit) {
    var hours by rememberSaveable { mutableStateOf<Int?>(null) } // asignación con horario a mano
    hours?.let { id -> AssignmentDialog(data, date, data.assignments.firstOrNull { it.id == id }, vm, onDismiss = { hours = null }) }
    PersonDayDialog(date, data, p, ui, vm, onHours = { hours = it }, onDismiss = onDismiss)
}

/**
 * Pintar a una persona en un día: turno y asignación. Las asignaciones salen según lo que tenga pintado
 * (Mañana → A B E F G H…, Noche → J K I; sin turno, las dos y al elegir una se pone su turno). La Tarde es siempre REL.
 * En cada asignación se ve si ya la tiene otra persona ese día.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PersonDayDialog(date: LocalDate, data: ShifterState, p: Person, ui: UiState, vm: MainViewModel, onHours: (Int) -> Unit, onDismiss: () -> Unit) {
    val key = date.toString()
    val mine = data.of(p.id, key).sortedWith(ShifterState.cellOrder(data))
    val work = mine.filter { data.shift(it.shiftId)?.let { s -> !s.isOff && s.group in setOf("mañana", "tarde", "noche") } == true }
    val workGroups = work.mapNotNull { data.shift(it.shiftId)?.group }.toSet()
    val taken = remember(data, key, p.id) {
        data.on(key).filter { it.personId != p.id }.flatMap { a -> taskCodes(a).map { it to (data.person(a.personId)?.display ?: "?") } }
            .groupBy({ it.first }, { it.second })
    }
    val palette = LocalPalette.current
    // repetir una asignación que no se suele repetir (J, A, B…): se pide confirmación
    var confirmTask by rememberSaveable { mutableStateOf<String?>(null) }
    confirmTask?.let { code ->
        ConfirmDialog(
            "Repetir $code",
            "$code ya la tiene ${taken[code].orEmpty().joinToString(", ")} ese día. ¿Ponerla también a ${p.display}?",
            "Poner",
            onConfirm = { vm.setTask(p.id, date, code); confirmTask = null },
            onDismiss = { confirmTask = null },
        )
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(p, 28)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(p.display, style = MaterialTheme.typography.titleLarge)
                    Text("${dayName(date.dayOfWeek)} ${date.dayOfMonth} de ${monthName(date.month).lowercase()}",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("TURNO", style = captionStyle, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    data.pickerShifts.forEach { s ->
                        val on = mine.any { it.shiftId == s.id }
                        val bg = s.color.toColor()
                        Surface(
                            onClick = { vm.setShift(p.id, date, s.id) },
                            enabled = ui.canEdit,
                            shape = RoundedCornerShape(10.dp),
                            color = if (on) bg else bg.copy(alpha = 0.16f),
                            border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.onSurface else bg.copy(alpha = 0.5f)),
                        ) {
                            Text(
                                s.abbr + if (s.group == "tarde") " · REL" else "",
                                Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                fontWeight = FontWeight.ExtraBold,
                                color = if (on) contrastOn(bg) else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                // asignaciones según lo pintado; sin turno de trabajo se ofrecen Día y Noche
                val groups = if (workGroups.isEmpty()) listOf("mañana", "noche") else listOf("mañana", "noche").filter { it in workGroups }
                if ("tarde" in workGroups) {
                    Text("Tarde: la asignación es siempre REL", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (groups.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        if (workGroups.isEmpty()) "ASIGNACIÓN (pone también el turno)" else "ASIGNACIÓN",
                        style = captionStyle, color = MaterialTheme.colorScheme.primary,
                    )
                }
                groups.forEach { group ->
                    val color = data.shifts.firstOrNull { it.group == group && !it.isOff }?.color?.toColor() ?: MaterialTheme.colorScheme.primary
                    val codes = ShifterState.TASK_GROUPS.filter { it.second == group }.flatMap { it.third }
                    val current = work.firstOrNull { data.shift(it.shiftId)?.group == group }?.let(::taskCodes).orEmpty()
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                        Spacer(Modifier.width(6.dp))
                        Text(if (group == "noche") "Noche" else "Día", style = MaterialTheme.typography.labelLarge)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        codes.forEach { code ->
                            val on = code in current
                            val repeatable = code in ShifterState.REPEATABLE_TASKS
                            val who = taken[code].orEmpty()
                            val blocked = who.isNotEmpty() && !repeatable // la tiene otra persona y no se suele repetir
                            val required = REQUIRED_TASKS.any { (g, c) -> g == group && code in c }
                            Surface(
                                onClick = { if (blocked && !on) confirmTask = code else vm.setTask(p.id, date, code) },
                                enabled = ui.canEdit,
                                shape = RoundedCornerShape(10.dp),
                                color = when {
                                    on -> color
                                    blocked -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = BorderStroke(
                                    if (on) 2.dp else 1.dp,
                                    when {
                                        on -> MaterialTheme.colorScheme.onSurface
                                        who.isEmpty() && required -> palette.ok // libre y hace falta cubrirla
                                        else -> MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                            ) {
                                Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(code, fontWeight = FontWeight.ExtraBold,
                                        color = when {
                                            on -> contrastOn(color)
                                            blocked -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                            else -> MaterialTheme.colorScheme.onSurface
                                        })
                                    if (who.isNotEmpty() && !on) Text((if (repeatable) "+ " else "") + who.joinToString(", "), fontSize = 9.sp, maxLines = 1,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
                Text(
                    "Verde = libre y hace falta cubrirla · gris = ya la tiene alguien (se puede repetir confirmando) · PR, MT, H, E y CAP las pueden tener varias personas",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (work.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                        Text("Jefe de turno ▲", Modifier.weight(1f))
                        Switch(checked = work.any { it.isLead }, onCheckedChange = { vm.toggleLead(p.id, date, data.shift(work.first().shiftId)!!.group) }, enabled = ui.canEdit)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    if (work.isNotEmpty()) TextButton(onClick = { onHours(work.first().id) }, enabled = ui.canEdit) { Text("Horario…") }
                    Spacer(Modifier.weight(1f))
                    if (mine.isNotEmpty()) TextButton(onClick = { vm.setShift(p.id, date, null) }, enabled = ui.canEdit) {
                        Text("Borrar el día", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
    )
}

@Composable
private fun SpecialRow(
    symbol: String, color: Color, label: String, current: LocalDate?, date: LocalDate, custom: Boolean, enabled: Boolean,
    onSet: () -> Unit, onReset: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Badge(symbol, color, 24)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                (current?.let { "${dayName(it.dayOfWeek)} ${it.dayOfMonth}" } ?: "sin fecha") + if (custom) " · cambiado" else " · por defecto",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (current != date) OutlinedButton(onClick = onSet, enabled = enabled) { Text("Poner aquí") }
        else if (custom) TextButton(onClick = onReset, enabled = enabled) { Text("Restablecer") }
        else Text("Este día", style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text.uppercase(), Modifier.padding(top = 20.dp, bottom = 10.dp), style = captionStyle, color = MaterialTheme.colorScheme.primary)
}

/**
 * Equipo del día agrupado por turno, como el popover de la web y /hoy del bot: primero los turnos de trabajo
 * (con su asignación y ▲), luego incapacidad, Descanso; libres, asueto, vacaciones y NT van recogidos al final.
 */
@Composable
fun TeamDayList(
    data: ShifterState,
    date: LocalDate,
    highlight: Int? = null,
    showTasks: Boolean = true,
    onPerson: ((Person) -> Unit)? = null,
) {
    val key = date.toString()
    val taskOrder = remember { ShifterState.TASK_GROUPS.flatMap { it.third } + "REL" }
    val rows = remember(data, key) {
        data.on(key)
            .mapNotNull { a -> data.shift(a.shiftId)?.let { s -> data.person(a.personId)?.let { p -> Triple(a, s, p) } } }
            .filter { (_, s, _) -> s.group !in HIDDEN_GROUPS }
    }
    val hidden = remember(data, key) {
        data.on(key).mapNotNull { a -> data.shift(a.shiftId)?.takeIf { it.group in HIDDEN_GROUPS }?.let { s -> data.person(a.personId)?.let { it to s } } }
            .filter { (p, _) -> rows.none { it.third.id == p.id && it.second.group !in setOf("descanso") } }
            // quien ese mes solo tiene asuetos pintados no es del equipo ese mes: no sale en la lista
            .filter { (p, _) -> data.enElMes(p.id, key.take(7)) }
            .distinctBy { it.first.id }
            .sortedWith(compareBy({ ShifterState.GROUP_ORDER[it.second.group] ?: 9 }, { it.first.display.lowercase() }))
    }
    if (rows.isEmpty() && hidden.isEmpty()) {
        Text("Nadie tiene turno pintado este día.", Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val incap = data.on(key).filter { data.shift(it.shiftId)?.group == "incapacidad" }.map { it.personId }.toSet()
    // quien está de permiso pero tiene turno pintado sale igual que el incapacitado: con su marca
    val permiso = data.on(key)
        .mapNotNull { a -> data.shift(a.shiftId)?.takeIf { it.group == "permiso" }?.let { a.personId to it } }.toMap()
    // grupos: el descanso arriba (va plegado y ocupa una línea), luego el trabajo (M, N, T) e incapacidad
    val groupRank = { s: Shift -> when (s.group) { "descanso" -> -1; "incapacidad" -> 20; else -> ShifterState.GROUP_ORDER[s.group] ?: 9 } }
    val groups = rows.groupBy { it.second.id }.values.sortedWith(compareBy({ groupRank(it.first().second) }, { it.first().second.sortOrder }))
    var showDescanso by rememberSaveable { mutableStateOf(false) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    groups.forEach { list ->
        val s = list.first().second
        val isDescanso = s.group == "descanso"
        Surface(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Row(Modifier.height(IntrinsicSize.Min)) {
                Box(Modifier.width(5.dp).fillMaxHeight().background(s.color.toColor()))
                Column(Modifier.padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().then(if (isDescanso) Modifier.clickable { showDescanso = !showDescanso } else Modifier),
                    ) {
                        Text("${s.abbr} · ${s.name}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        s.hours?.let { Text("  $it", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Spacer(Modifier.weight(1f))
                        Text("${list.size}" + if (isDescanso) if (showDescanso) " ▴" else " ▾" else "",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (!isDescanso || showDescanso) {
                        list.sortedWith(compareBy({ r -> taskCodes(r.first).firstOrNull()?.let { taskOrder.indexOf(it).takeIf { i -> i >= 0 } } ?: 99 }, { it.third.display.lowercase() }))
                            .forEach { (a, _, p) ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                        .then(if (onPerson != null) Modifier.clickable { onPerson(p) } else Modifier)
                                        .padding(vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Avatar(p, 24)
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        p.display + (if (p.emoji.isNotEmpty()) " ${p.emoji}" else "") + if (a.isLead) "  ▲" else "",
                                        Modifier.weight(1f),
                                        fontWeight = if (p.id == highlight) FontWeight.Bold else FontWeight.Normal,
                                        color = if (p.id == highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (p.id in incap && s.group != "incapacidad") Badge("I", Color(0xFF94A3B8), 18)
                                    if (s.group != "permiso") permiso[p.id]?.let { Badge("P", it.color.toColor(), 18) }
                                    if (showTasks && a.task.isNotEmpty()) {
                                        Text(
                                            a.task,
                                            Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp)).background(s.color.toColor()).padding(horizontal = 8.dp, vertical = 2.dp),
                                            color = contrastOn(s.color.toColor()),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    } else if (showTasks && s.group in setOf("mañana", "noche")) {
                                        Text("—", Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                    }
                }
            }
        }
    }
    if (hidden.isNotEmpty()) {
        TextButton(onClick = { showHidden = !showHidden }, modifier = Modifier.padding(top = 4.dp)) {
            Text("Libres, asueto y otros (${hidden.size}) " + if (showHidden) "▴" else "▾")
        }
        if (showHidden) {
            hidden.forEach { (p, s) ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .then(if (onPerson != null) Modifier.clickable { onPerson(p) } else Modifier)
                        .padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(p, 22)
                    Spacer(Modifier.width(10.dp))
                    Text(p.display, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(s.abbr, Modifier.clip(RoundedCornerShape(6.dp)).background(s.color.toColor()).padding(horizontal = 8.dp, vertical = 2.dp),
                        color = contrastOn(s.color.toColor()), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
