package dev.shifter.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.runtime.remember
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.shifter.mobile.BalanceEntry
import dev.shifter.mobile.BuildConfig
import dev.shifter.mobile.Conn
import dev.shifter.mobile.balanceUpTo
import dev.shifter.mobile.fmtSaldo
import dev.shifter.mobile.saldoPhrase
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.ownAdjustDelta
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.Swap
import dev.shifter.mobile.SwapItem
import dev.shifter.mobile.UiState
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun TeamScreen(ui: UiState, vm: MainViewModel) {
    var dateText by rememberSaveable { mutableStateOf("") }
    var apartado by rememberSaveable { mutableStateOf(0) } // 0 día, 1 pendientes, 2 personas
    var verPersona by rememberSaveable { mutableStateOf<Int?>(null) }
    var pintarPersona by rememberSaveable { mutableStateOf<Int?>(null) }
    var pickPerson by rememberSaveable { mutableStateOf(false) }
    // el mes manda, que es el mismo en toda la app: si el día guardado es de otro mes se deja el
    // día 1 de ese mes (hoy solo cuando el mes que se mira es el de hoy). Se calcula aquí, sin
    // efectos: con ellos el mes elegido y el día se pisaban al entrar en la pestaña.
    val date = runCatching { LocalDate.parse(dateText) }.getOrNull()?.takeIf { YearMonth.from(it) == ui.month }
        ?: if (ui.month == YearMonth.now()) LocalDate.now() else ui.month.atDay(1)
    // mover el día fuera del mes cambia el mes de toda la app
    fun irA(d: LocalDate) {
        dateText = d.toString()
        if (YearMonth.from(d) != ui.month) vm.showMonth(YearMonth.from(d))
    }

    RefreshBox(vm) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            // la misma barra de Mes y Resumen: el recurso elegido es el mismo en toda la app
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                ui.person?.let { PersonButton(it, { pickPerson = true }, Modifier.weight(1f)) } ?: Spacer(Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (date == LocalDate.now()) "Hoy" else dayName(date.dayOfWeek),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        "${date.dayOfMonth} de ${monthName(date.month).lowercase()} ${date.year}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (date != LocalDate.now()) TextButton(onClick = { irA(LocalDate.now()) }) { Text("Hoy") }
                IconButton(onClick = { irA(date.minusDays(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Día anterior") }
                IconButton(onClick = { irA(date.plusDays(1)) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Día siguiente") }
            }
            Row(Modifier.padding(start = 20.dp, end = 16.dp, top = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SyncPill(ui, vm, Modifier.weight(1f))
                // desactivado por defecto: se activa en Más → Opciones de la web → Reloj UTC
                ui.data?.takeIf { it.setting("utc_clock") in setOf("1", "2") }?.let {
                    UtcClock(it.setting("utc_clock") == "2", it.setting("utc_offset", "5").toIntOrNull() ?: 0)
                }
            }
            val data = ui.data
            // en secciones: el día, lo que falta por pintar y las personas
            val sinPintar = remember(data, ui.month) {
                data?.people?.count { p -> (1..ui.month.lengthOfMonth()).any { d -> data.of(p.id, ui.month.atDay(d).toString()).isEmpty() } } ?: 0
            }
            // los interinatos viven en Contratos: aquí estorbaban
            val secciones = listOf(
                "Día" to 0,
                "Pendientes" to sinPintar,
                "Personas" to (data?.people?.size ?: 0),
            )
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                secciones.forEachIndexed { k, (texto, n) ->
                    SegmentedButton(
                        selected = apartado == k, onClick = { apartado = k }, icon = {},
                        shape = SegmentedButtonDefaults.itemShape(k, secciones.size),
                    ) { Text(if (n > 0) "$texto ($n)" else texto, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium) }
                }
            }
            when {
                data == null -> Text("Cargando…", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                apartado == 2 -> PeopleSection(data, ui, vm)
                apartado == 1 -> PendingCard(data, ui.month, onPerson = { verPersona = it })
                else -> {
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            if (YearMonth.from(date) != ui.month) {
                                Text("Cargando…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                TeamDayList(
                                    data, date, highlight = ui.person?.id, showTasks = !ui.hideDayTasks,
                                    // tocar a alguien pinta su turno de ese día; su ficha está en «Personas»
                                    onPerson = if (ui.canEdit) { p -> pintarPersona = p.id } else { p -> verPersona = p.id },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    val datos = ui.data
    if (pickPerson && datos != null) {
        PersonSheet(datos, ui.person?.id, ui.recents, multi = false, selected = emptySet(),
            onPick = { vm.setPerson(it); pickPerson = false }, onClear = {}, onDismiss = { pickPerson = false })
    }
    pintarPersona?.let { id ->
        val d = ui.data
        val persona = d?.people?.firstOrNull { it.id == id }
        if (d == null || persona == null) pintarPersona = null
        else PersonDayEditor(date, d, persona, ui, vm, onDismiss = { pintarPersona = null })
    }
    // ver la ficha de alguien no cambia el plan que se está mirando
    verPersona?.let { id ->
        val data = ui.data
        val persona = data?.people?.firstOrNull { it.id == id }
        if (data == null || persona == null) verPersona = null
        else PersonDialog(persona, vm, nuevoColor = colorLibre(data.people), onDismiss = { verPersona = null })
    }
}

/**
 * Un solo reloj: UTC+0 (rojo entre 01:00–04:00 y 06:00–10:00) o, si [mine], el mío = UTC−6 h + [aheadMin]
 * minutos, siempre en color normal.
 */
@Composable
private fun UtcClock(mine: Boolean, aheadMin: Int, modifier: Modifier = Modifier) {
    var now by remember { mutableStateOf(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)) }
    LaunchedEffect(Unit) {
        while (true) {
            now = java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)
            kotlinx.coroutines.delay(1000)
        }
    }
    val red = !mine && (now.hour in 1..3 || now.hour in 6..9)
    val t = if (mine) now.plusMinutes(aheadMin.toLong() - 360) else now
    Text(
        "%s %02d:%02d:%02d".format(if (mine) "Mío" else "UTC", t.hour, t.minute, t.second),
        modifier.clip(RoundedCornerShape(8.dp)).background((if (red) LocalPalette.current.danger else MaterialTheme.colorScheme.surfaceVariant).copy(alpha = 0.25f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = if (red) LocalPalette.current.danger else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
    )
}

/** Botones "pendientes" de la web: quién tiene días sin pintar este mes. */
@Composable
private fun PendingCard(data: dev.shifter.mobile.ShifterState, month: YearMonth, onPerson: (Int) -> Unit) {
    val rows = remember(data, month) {
        data.people.map { p ->
            p to (1..month.lengthOfMonth()).count { d -> data.of(p.id, month.atDay(d).toString()).isEmpty() }
        }.filter { it.second > 0 }.sortedByDescending { it.second }
    }
    Text(
        "PENDIENTES DE ${monthName(month.month).uppercase()}",
        Modifier.padding(start = 20.dp, top = 20.dp, bottom = 8.dp),
        style = captionStyle, color = MaterialTheme.colorScheme.primary,
    )
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(vertical = 8.dp)) {
            if (rows.isEmpty()) Text("Todos tienen el mes completo ✓", Modifier.padding(16.dp), color = LocalPalette.current.ok)
            rows.forEach { (p, n) ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPerson(p.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(p, 26)
                    Spacer(Modifier.width(10.dp))
                    Text(p.display, Modifier.weight(1f))
                    Text("$n día${if (n != 1) "s" else ""} sin turno", style = MaterialTheme.typography.labelMedium, color = LocalPalette.current.warn)
                }
            }
        }
    }
}

@Composable
fun SwapsScreen(ui: UiState, vm: MainViewModel) {
    val data = ui.data
    // los últimos arriba: por cuándo se hicieron (los hechos sin PC llevan id provisional negativo)
    val swaps = data?.swaps.orEmpty().sortedWith(
        compareByDescending<dev.shifter.mobile.Swap> { it.createdAt }
            .thenByDescending { if (it.id < 0) Int.MAX_VALUE else it.id },
    )
    RefreshBox(vm) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(start = 4.dp, top = 12.dp)) {
                    Text("Cambios de turno", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${monthName(ui.month.month)} ${ui.month.year} · los últimos primero",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SyncPill(ui, vm, Modifier.padding(top = 2.dp))
                }
            }
            if (data != null) item { SaldoSection(data, ui, vm) }
            if (swaps.isEmpty()) {
                item {
                    Text(
                        "No hay cambios pendientes ni de este mes.\nCréalos con el lápiz → Más → Crear cambio.",
                        Modifier.padding(top = 24.dp, start = 4.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(swaps, key = { it.id }) { sw -> SwapCard(sw, ui, vm) }
        }
    }
}

@Composable
private fun SwapCard(sw: Swap, ui: UiState, vm: MainViewModel) {
    val data = ui.data ?: return
    val a = data.person(sw.personA)
    val b = data.person(sw.personB)
    val palette = LocalPalette.current
    val (statusColor, statusText) = when (sw.status) {
        "pendiente" -> palette.warn to "Pendiente"
        "aprobado" -> palette.ok to "Aprobado"
        "rechazado" -> palette.danger to "Rechazado"
        else -> MaterialTheme.colorScheme.onSurfaceVariant to sw.status
    }
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (sw.hasReceiver) "${a?.display ?: sw.nameA.ifEmpty { "?" }}  ⇄  ${b?.display ?: sw.nameB.ifEmpty { sw.otherName.ifEmpty { "?" } }}" else "${a?.display ?: sw.nameA.ifEmpty { "?" }} · ajuste propio",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    statusText,
                    Modifier.clip(RoundedCornerShape(50)).background(statusColor.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 3.dp),
                    color = statusColor,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(10.dp))
            if (!sw.hasReceiver && sw.prev.isNotEmpty()) SwapSide("Antes", sw.prev)
            SwapSide(if (sw.hasReceiver) a?.display ?: sw.nameA.ifEmpty { "?" } else "Queda", sw.itemsA)
            if (sw.hasReceiver) SwapSide(b?.display ?: sw.nameB.ifEmpty { sw.otherName.ifEmpty { "?" } }, sw.itemsB)
            if (sw.note.isNotEmpty()) {
                Text(sw.note, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (sw.reason.isNotEmpty()) {
                Text("Justificación: ${sw.reason}", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
            if (sw.minutes != 0) {
                Text(
                    "Saldo: ${fmtSaldo(sw.minutes)} (${a?.display ?: sw.nameA.ifEmpty { "?" }} ${saldoPhrase(sw.minutes)})",
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (sw.minutes > 0) palette.ok else palette.danger,
                )
            }
            if (sw.exception && sw.pending) {
                Text("Supera el límite (2 cambios/mes, 16 h o 2 turnos): necesita excepción.", Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.labelSmall, color = palette.warn)
            }
            if (sw.pending && sw.hasReceiver) {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { vm.rejectSwap(sw.id) }, enabled = ui.canEdit, modifier = Modifier.weight(1f)) { Text("Rechazar") }
                    if (sw.exception) Button(onClick = { vm.approveSwapException(sw.id) }, enabled = ui.canEdit, modifier = Modifier.weight(1f)) { Text("Aprobar (excepción)") }
                    else Button(onClick = { vm.approveSwap(sw.id) }, enabled = ui.canEdit, modifier = Modifier.weight(1f)) { Text("Aprobar") }
                }
            }
            var askDelete by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { askDelete = true }, enabled = ui.canEdit, modifier = Modifier.align(Alignment.End)) {
                Text(if ((sw.status == "aprobado" && sw.hasReceiver) || !sw.hasReceiver) "Eliminar y deshacer" else "Eliminar", color = MaterialTheme.colorScheme.error)
            }
            if (askDelete) {
                ConfirmDialog("Eliminar cambio",
                    when {
                        !sw.hasReceiver -> "Los días vuelven a lo que tenían antes y se quita su anotación del saldo."
                        sw.status == "aprobado" -> "El cambio ya está aplicado: al eliminarlo se devuelven los turnos a sus dueños."
                        else -> "Se elimina el cambio."
                    },
                    "Eliminar", danger = true, onConfirm = { vm.deleteSwap(sw.id); askDelete = false }, onDismiss = { askDelete = false })
            }
        }
    }
}

/** Saldo de horas: a quién se le deben horas o quién debe, con sus anotaciones abiertas (como Cambios de la web). */
@Composable
private fun SaldoSection(data: dev.shifter.mobile.ShifterState, ui: UiState, vm: MainViewModel) {
    val rows = remember(data) {
        data.people.map { it to data.balanceUpTo(it.id) }.filter { (_, i) -> i.total != 0 || i.open.isNotEmpty() }
    }
    var dialog by remember { mutableStateOf<Pair<Int?, Int>?>(null) } // persona, horas a saldar
    var askDelete by remember { mutableStateOf<BalanceEntry?>(null) }
    var saldar by remember { mutableStateOf<Pair<Int, Int>?>(null) } // persona, saldo
    val palette = LocalPalette.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) {
            Text("Saldo de horas", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { dialog = null to 0 }, enabled = ui.canEdit) { Text("+ Anotar") }
        }
        if (rows.isEmpty()) {
            Text(
                "Nadie debe horas ni se le deben. Se anotan con «Crear cambio → Solo yo» o con «+ Anotar».",
                Modifier.padding(start = 4.dp, bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        rows.forEach { (p, info) ->
            val c = if (info.total > 0) palette.ok else if (info.total < 0) palette.danger else MaterialTheme.colorScheme.outline
            Surface(
                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, c.copy(alpha = 0.6f)),
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text("${p.display}: ${saldoPhrase(info.total)}", fontWeight = FontWeight.Bold, color = c)
                    info.open.forEach { b ->
                        val d = LocalDate.parse(b.date)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${d.dayOfMonth}/${d.monthValue}  ${fmtSaldo(b.minutes)}  ${b.reason.ifEmpty { "Ajuste propio" }}${if (b.swapId != null) " · cambio" else ""}",
                                Modifier.weight(1f).padding(vertical = 3.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            if (b.swapId == null) TextButton(onClick = { askDelete = b }, enabled = ui.canEdit) { Text("×", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        OutlinedButton(onClick = { dialog = p.id to 0 }, enabled = ui.canEdit) { Text("+ Anotar") }
                        if (info.total != 0) Button(onClick = { saldar = p.id to info.total }, enabled = ui.canEdit) {
                            Text("Saldar ${fmtSaldo(info.total).removePrefix("+").removePrefix("−")}")
                        }
                    }
                }
            }
        }
    }
    saldar?.let { (pid, total) ->
        SaldarDialog(data, pid, total, vm, onPaid = { saldar = null; dialog = pid to -total }) { saldar = null }
    }
    dialog?.let { (pid, settle) -> BalanceDialog(data, pid ?: ui.person?.id, settle, vm) { dialog = null } }
    askDelete?.let { b ->
        ConfirmDialog("Borrar anotación", "Se quita del saldo de horas.", "Borrar", danger = true,
            onConfirm = { vm.deleteBalance(b.id); askDelete = null }, onDismiss = { askDelete = null })
    }
}

@Composable
private fun BalanceDialog(data: dev.shifter.mobile.ShifterState, personId: Int?, settle: Int, vm: MainViewModel, onDismiss: () -> Unit) {
    var pid by remember { mutableStateOf(personId) }
    var owed by remember { mutableStateOf(settle >= 0) } // true: se le deben; false: debe / se le quitaron o pagaron
    var hours by remember { mutableStateOf(if (settle != 0) fmtSaldo(kotlin.math.abs(settle)).removePrefix("+").removeSuffix(" h") else "8") }
    var dateText by remember { mutableStateOf(LocalDate.now().toString()) }
    var reason by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    val date = runCatching { LocalDate.parse(dateText) }.getOrNull()
    val h = hours.replace(",", ".").toDoubleOrNull()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (settle != 0) "Saldar horas" else "Anotar en el saldo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedButton(onClick = { pick = true }, modifier = Modifier.fillMaxWidth()) { Text(pid?.let(data::person)?.display ?: "Elegir persona") }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    SegmentedButton(selected = owed, onClick = { owed = true }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Le deben") }
                    SegmentedButton(selected = !owed, onClick = { owed = false }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Debe / saldar") }
                }
                OutlinedTextField(hours, { hours = it.take(5) }, label = { Text("Horas") }, singleLine = true, isError = h == null || h <= 0,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                OutlinedTextField(dateText, { dateText = it }, label = { Text("Fecha (AAAA-MM-DD)") }, singleLine = true, isError = date == null,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                OutlinedTextField(reason, { reason = it.take(300) }, label = { Text("Justificación (opcional)") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                Text(
                    "Para cambiar turnos usa «Crear cambio → Solo yo»: el saldo se anota solo. Esto es para horas sin cambio en el calendario (pagadas, no reclamadas…).",
                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = pid != null && date != null && h != null && h > 0,
                onClick = {
                    val minutes = Math.round(h!! * 60).toInt() * (if (owed) 1 else -1)
                    vm.addBalance(pid!!, date!!, minutes, reason)
                    onDismiss()
                },
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
    if (pick) {
        PersonSheet(data, null, emptyList(), multi = false, selected = emptySet(),
            onPick = { pid = it; pick = false }, onClear = {}, onDismiss = { pick = false }, title = "¿Quién?")
    }
}

/**
 * Saldar eligiendo días del calendario: si se le deben horas, días de trabajo que pasan a Libre;
 * si debe, días libres que pasan a un turno. Queda como ajuste propio («Solo yo») y descuenta del saldo.
 * «Anotar como pagado» salda sin tocar el calendario.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaldarDialog(
    data: dev.shifter.mobile.ShifterState, personId: Int, total: Int, vm: MainViewModel,
    onPaid: () -> Unit, onDismiss: () -> Unit,
) {
    val owed = total > 0 // le deben → se le quitan días de trabajo
    val today = LocalDate.now()
    var past by remember { mutableStateOf(false) }
    val workGroups = setOf("mañana", "tarde", "noche")
    val libre = data.shifts.filter { it.group == "libre" }.minByOrNull { it.id }
    val workShifts = data.shifts.filter { it.group in workGroups && !it.isOff }.groupBy { it.group }.map { g -> g.value.minBy { it.id } }.sortedBy { ShifterState.GROUP_ORDER[it.group] ?: 9 }
    var target by remember { mutableStateOf(workShifts.firstOrNull { it.group == "mañana" }?.id ?: workShifts.firstOrNull()?.id) }
    val from = if (past) today.withDayOfMonth(1).minusMonths(1) else today
    val days = remember(data, past) {
        generateSequence(from) { it.plusDays(1) }.takeWhile { it <= today.plusDays(62) }.mapNotNull { d ->
            val rows = data.of(personId, d.toString()).mapNotNull { data.shift(it.shiftId) }
                .filter { it.group !in setOf("asueto") }
            val isWork = rows.any { it.group in workGroups }
            val isFree = rows.isEmpty() || rows.all { it.group == "libre" }
            if ((owed && isWork) || (!owed && isFree)) d to rows else null
        }.toList()
    }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var reason by remember { mutableStateOf("") }
    val newShift = if (owed) libre?.id else target
    val dayShifts = if (newShift == null) emptyMap() else chosen.associateWith { newShift }
    val delta = remember(dayShifts) { data.ownAdjustDelta(personId, dayShifts) }
    val left = total + delta
    val person = data.person(personId)
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Saldar · ${person?.display ?: ""}") },
        text = {
            Column {
                Text(
                    if (owed) "Le deben ${fmtSaldo(total).removePrefix("+")}. Elige qué días pasan a Libre."
                    else "Debe ${fmtSaldo(-total).removePrefix("+")}. Elige qué días libres trabaja.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!owed && workShifts.isNotEmpty()) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        workShifts.forEachIndexed { i, s ->
                            SegmentedButton(selected = target == s.id, onClick = { target = s.id },
                                shape = SegmentedButtonDefaults.itemShape(i, workShifts.size)) { Text(s.abbr) }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Incluir días pasados", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    androidx.compose.material3.Switch(past, { on -> past = on; if (!on) chosen = chosen.filter { d -> d >= today.toString() }.toSet() })
                }
                Column(Modifier.height(260.dp).verticalScroll(rememberScrollState())) {
                    if (days.isEmpty()) Text(
                        if (owed) "No tiene días de trabajo en las próximas semanas." else "No tiene días libres en las próximas semanas.",
                        Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    days.forEach { (d, rows) ->
                        val key = d.toString()
                        val on = key in chosen
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .clickable { chosen = if (on) chosen - key else chosen + key }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.Checkbox(on, { chosen = if (on) chosen - key else chosen + key })
                            Text("${dayName(d.dayOfWeek, short = true)} ${d.dayOfMonth}/${d.monthValue}", Modifier.weight(1f))
                            Text(
                                rows.joinToString(" ") { it.abbr }.ifEmpty { "—" } +
                                    (if (on) " → ${data.shift(newShift ?: -1)?.abbr ?: "?"}" else ""),
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
                if (chosen.isNotEmpty()) {
                    val c = if (left == 0) LocalPalette.current.ok else MaterialTheme.colorScheme.onSurface
                    Text("Cambio ${fmtSaldo(delta)} · queda ${if (left == 0) "al día" else saldoPhrase(left)}",
                        Modifier.padding(top = 6.dp), color = c, fontWeight = FontWeight.Bold)
                }
                OutlinedTextField(reason, { reason = it.take(300) }, label = { Text("Justificación (opcional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                TextButton(onClick = onPaid, modifier = Modifier.padding(top = 4.dp)) {
                    Text("O anotar como pagado (sin tocar el calendario)")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty() && newShift != null, onClick = {
                vm.ownAdjust(personId, dayShifts, reason); onDismiss()
            }) { Text("Saldar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun SwapSide(name: String, items: List<SwapItem>) {
    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(84.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEach { it ->
                val bg = it.color.toColor()
                val d = runCatching { LocalDate.parse(it.date) }.getOrNull()
                Text(
                    "${it.abbr} ${d?.let { x -> "${x.dayOfMonth}/${x.monthValue}" } ?: it.date}",
                    Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
                    color = contrastOn(bg),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
/**
 * Ajustes de la app. En Más se muestra por partes ([part]): "look" apariencia, imagen y widget;
 * "features" funciones opcionales; "sync" conexión con la PC. "all" lo muestra todo.
 */
fun SettingsScreen(ui: UiState, vm: MainViewModel, onboarding: Boolean = false, part: String = "all") {
    fun show(p: String) = part == "all" || part == p
    var input by rememberSaveable { mutableStateOf(ui.serverUrl.removePrefix("http://")) }
    var testing by rememberSaveable { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    // Ajustes avanzados → «Sincronizar con una PC»: desactivado por defecto (la app funciona con un plan compartido)
    var pcOn by rememberSaveable { mutableStateOf(!ui.standalone) }
    var askOff by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    @Composable
    fun ServerFields() {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it; result = null },
            label = { Text("IP de la PC") },
            placeholder = { Text("192.168.1.50:5050") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "En la PC: ejecuta ipconfig y usa la “Dirección IPv4” de la Wi-Fi. El puerto por defecto es 5050." +
                if (ui.standalone && ui.data != null) "\nAl conectar, los datos de este móvil se reemplazan por los de la PC." else "",
            Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = {
                testing = true
                result = null
                scope.launch {
                    val err = vm.testServer(input)
                    testing = false
                    if (err == null) {
                        vm.setServer(input)
                        result = "Conectado ✓"
                    } else {
                        result = err
                    }
                }
            },
            enabled = input.isNotBlank() && !testing,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(48.dp),
        ) { Text(if (testing) "Probando…" else "Probar y guardar") }
        // al compartir datos desde el móvil la PC cae en otro tramo cada vez: así no hay que escribirla
        OutlinedButton(
            onClick = {
                testing = true
                result = null
                scope.launch {
                    val url = vm.findServer()
                    testing = false
                    if (url == null) result = "No encontré ninguna PC con Shifter en esta red"
                    else { input = url.removePrefix("http://"); vm.setServer(url); result = "Conectado ✓ ($input)" }
                }
            },
            enabled = !testing,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp),
        ) { Text(if (testing) "Buscando…" else "Buscar la PC en esta red") }
        result?.let {
            Text(
                it,
                Modifier.padding(top = 8.dp),
                color = if (it.startsWith("Conectado")) LocalPalette.current.ok else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }

    // en la pestaña Más va dentro de otra lista con scroll: sin scroll propio
    Column(if (onboarding) Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp) else Modifier.padding(horizontal = 20.dp)) {
        if (onboarding) {
            Text("Conectar con la PC", style = MaterialTheme.typography.headlineSmall)
            Text(
                "La app se sincroniza con la web de Shifter que corre en tu PC. El móvil tiene que estar en la misma Wi-Fi.",
                Modifier.padding(top = 8.dp, bottom = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ServerFields()
            return@Column
        }

        if (show("look")) {
            SectionTitle("Tema")
            val options = listOf("system" to "Sistema", "dark" to "Oscuro", "light" to "Claro")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                options.forEachIndexed { i, (key, label) ->
                    SegmentedButton(
                        selected = ui.theme == key,
                        onClick = { vm.setTheme(key) },
                        shape = SegmentedButtonDefaults.itemShape(i, options.size),
                    ) { Text(label) }
                }
            }

            SectionTitle("Equipo")
            FeatureSwitch(
                "Esconder la asignación del día",
                "En Equipo → Día sale solo el nombre de cada persona, sin su asignación (A, B, CD…).",
                ui.hideDayTasks, true, vm::setHideDayTasks,
            )
            FeatureSwitch(
                "Esconder el turno al cambiar de persona",
                "Al elegir persona no sale la pastilla «Hoy M» con el turno que tiene hoy cada una.",
                ui.hideTodayShift, true, vm::setHideTodayShift,
            )

            SectionTitle("Imagen al compartir el calendario")
            val looks = listOf(false to "Diseño de la web", true to "Como se ve en la app")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                looks.forEachIndexed { i, (app, label) ->
                    SegmentedButton(
                        selected = ui.shareAppLook == app,
                        onClick = { vm.setShareAppLook(app) },
                        shape = SegmentedButtonDefaults.itemShape(i, looks.size),
                    ) { Text(label, maxLines = 1) }
                }
            }
            Text(
                if (ui.shareAppLook) "Se comparte el calendario tal como lo ves aquí (chips, colores y resumen del mes)."
                else "Se dibuja como la imagen PNG de la web (título, semanas, horas y comparación).",
                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Antes de compartir se muestra una vista previa.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionTitle("Widget")
            val starts = listOf(true to "Desde hoy", false to "La semana")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                starts.forEachIndexed { i, (fromToday, label) ->
                    SegmentedButton(
                        selected = ui.widgetFromToday == fromToday,
                        onClick = { vm.setWidgetFromToday(fromToday) },
                        shape = SegmentedButtonDefaults.itemShape(i, starts.size),
                    ) { Text(label, maxLines = 1) }
                }
            }
            Text(
                if (ui.widgetFromToday) "El widget empieza en hoy y sigue con los 6 días siguientes."
                else "El widget muestra la semana del calendario (de lunes o domingo, según las opciones).",
                Modifier.padding(top = 4.dp, bottom = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val ctx = androidx.compose.ui.platform.LocalContext.current
            OutlinedButton(
                // la misma pantalla del atajo: pide el widget y luego dice dónde quedó
                onClick = { ctx.startActivity(android.content.Intent(ctx, dev.shifter.mobile.PinWidgetActivity::class.java)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Añadir widget Semana a la pantalla de inicio") }
            Text(
                "También: mantén pulsado el icono de Shifter > «Añadir widget».",
                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (show("features")) {
            Spacer(Modifier.height(8.dp))
            FeatureSwitch(
                "Nuevas estadísticas", "Experimental: cambia Resumen por uno nuevo (comparación con el equipo, equidad, cobertura y mapa del año). Solo en este móvil.",
                ui.statsV2, true, vm::setStatsV2,
            )
            FeatureSwitch(
                "Pintar con patrones (beta)",
                "Pestaña «Patrones» en la barra de edición: los bloques que más repite el equipo (N·D·L, M·M·L…). Solo en este móvil.",
                ui.patternsBeta, true, vm::setPatternsBeta,
            )
            FeatureSwitch(
                "Finanzas", "Pestaña Finanzas y, en el botón Pago, el neto aproximado del día de pago con su desglose. Funciona sin conexión; se comparte con la PC.",
                ui.data?.flag("finance_enabled", false) == true, ui.canEdit,
            ) { vm.saveSettings(mapOf("finance_enabled" to if (it) "1" else "0")) }
            FeatureSwitch(
                "Interinatos (beta)",
                "Pestaña «Contratos»: de cuándo a cuándo estuvo contratada cada persona y a quién cubre. Se comparte con la PC.",
                ui.data?.flag("interinatos_beta", false) == true, ui.canEdit,
            ) { vm.saveSettings(mapOf("interinatos_beta" to if (it) "1" else "0")) }
        }

        if (show("sync")) {
            Spacer(Modifier.height(8.dp))
            FeatureSwitch(
                "Sincronizar con una PC",
                if (pcOn) "Envía tus cambios a la web de Shifter y trae los de los demás"
                else "Desactivado: la app usa el plan de este móvil (p. ej. un archivo .shifter)",
                pcOn, true,
            ) { on -> if (on) pcOn = true else if (ui.standalone) pcOn = false else askOff = true }
            if (pcOn) {
                ServerFields()
                if (!ui.standalone) {
                    SyncPill(ui, vm, Modifier.padding(top = 12.dp))
                    SectionTitle("Sincronizar cada")
                    val every = listOf(30 to "30 s", 60 to "1 min", 300 to "5 min", 900 to "15 min")
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        every.forEachIndexed { i, (secs, label) ->
                            SegmentedButton(
                                selected = ui.syncSeconds == secs,
                                onClick = { vm.setSyncEvery(secs) },
                                shape = SegmentedButtonDefaults.itemShape(i, every.size),
                            ) { Text(label) }
                        }
                    }
                    Text(
                        "Además se envía unos segundos después de cada cambio. Abrir o cerrar la app no envía nada. Si la PC está apagada, se reintenta después.",
                        Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = vm::syncNow, enabled = !ui.syncing, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(if (ui.syncing) "Sincronizando…" else "Sincronizar ahora")
                    }
                }
            }
        }

        if (part == "all") {
            SectionTitle("Acerca de")
            Text("Shifter móvil ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
        }
    }
    if (askOff) {
        ConfirmDialog(
            "Desactivar la PC",
            "Los datos se quedan en este móvil y se editan solo aquí. Los cambios de turno con otra persona y el saldo necesitan la PC.",
            "Desactivar",
            onConfirm = { vm.disconnectPc(); askOff = false; if (vm.ui.value.standalone) pcOn = false },
            onDismiss = { askOff = false },
        )
    }
}

/** Interruptor con título y explicación (ajustes de la app). */
@Composable
private fun FeatureSwitch(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(checked = checked, enabled = enabled, onCheckedChange = onChange)
    }
}
