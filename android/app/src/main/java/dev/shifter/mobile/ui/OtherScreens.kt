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
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.Swap
import dev.shifter.mobile.SwapItem
import dev.shifter.mobile.UiState
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun TeamScreen(ui: UiState, vm: MainViewModel) {
    var dateText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val date = LocalDate.parse(dateText)
    LaunchedEffect(date) { vm.showMonth(YearMonth.from(date)) }

    PullToRefreshBox(isRefreshing = false, onRefresh = vm::refresh) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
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
                if (date != LocalDate.now()) TextButton(onClick = { dateText = LocalDate.now().toString() }) { Text("Hoy") }
                IconButton(onClick = { dateText = date.minusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Día anterior") }
                IconButton(onClick = { dateText = date.plusDays(1).toString() }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Día siguiente") }
            }
            Row(Modifier.padding(start = 20.dp, end = 16.dp, top = 2.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                SyncPill(ui, Modifier.weight(1f))
                // desactivado por defecto: se activa en Más → Opciones de la web → Reloj UTC
                ui.data?.takeIf { it.setting("utc_clock") == "1" }?.let { UtcClock(it.setting("utc_offset", "5").toIntOrNull() ?: 0) }
            }
            val data = ui.data
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.padding(16.dp)) {
                    if (data == null || YearMonth.from(date) != ui.month) {
                        Text("Cargando…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        TeamDayList(data, date, highlight = ui.person?.id)
                    }
                }
            }
            if (data != null && YearMonth.from(date) == ui.month) PendingCard(data, ui.month, vm)
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Reloj UTC real y «mío» con [aheadMin] minutos de adelanto. Rojo entre 01:00–04:00 y 06:00–10:00 UTC. */
@Composable
private fun UtcClock(aheadMin: Int, modifier: Modifier = Modifier) {
    var now by remember { mutableStateOf(java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)) }
    LaunchedEffect(Unit) {
        while (true) {
            now = java.time.ZonedDateTime.now(java.time.ZoneOffset.UTC)
            kotlinx.coroutines.delay(1000)
        }
    }
    val red = now.hour in 1..3 || now.hour in 6..9
    val mine = now.plusMinutes(aheadMin.toLong())
    Text(
        "UTC %02d:%02d:%02d\nMío %02d:%02d:%02d".format(now.hour, now.minute, now.second, mine.hour, mine.minute, mine.second),
        modifier.clip(RoundedCornerShape(8.dp)).background((if (red) LocalPalette.current.danger else MaterialTheme.colorScheme.surfaceVariant).copy(alpha = 0.25f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = if (red) LocalPalette.current.danger else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
    )
}

/** Botones "pendientes" de la web: quién tiene días sin pintar este mes. */
@Composable
private fun PendingCard(data: dev.shifter.mobile.ShifterState, month: YearMonth, vm: MainViewModel) {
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
                    Modifier.fillMaxWidth().clickable { vm.setPerson(p.id) }.padding(horizontal = 16.dp, vertical = 8.dp),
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
    val swaps = data?.swaps.orEmpty().sortedWith(compareBy({ !it.pending }, { -it.id }))
    PullToRefreshBox(isRefreshing = false, onRefresh = vm::refresh) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(start = 4.dp, top = 12.dp)) {
                    Text("Cambios de turno", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${monthName(ui.month.month)} ${ui.month.year} · pendientes primero",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SyncPill(ui, Modifier.padding(top = 2.dp))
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
                    OutlinedButton(onClick = { vm.rejectSwap(sw.id) }, enabled = ui.online, modifier = Modifier.weight(1f)) { Text("Rechazar") }
                    if (sw.exception) Button(onClick = { vm.approveSwapException(sw.id) }, enabled = ui.online, modifier = Modifier.weight(1f)) { Text("Aprobar (excepción)") }
                    else Button(onClick = { vm.approveSwap(sw.id) }, enabled = ui.online, modifier = Modifier.weight(1f)) { Text("Aprobar") }
                }
            }
            var askDelete by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { askDelete = true }, enabled = ui.online, modifier = Modifier.align(Alignment.End)) {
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
    val palette = LocalPalette.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 8.dp)) {
            Text("Saldo de horas", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { dialog = null to 0 }, enabled = ui.online) { Text("+ Anotar") }
        }
        if (rows.isEmpty()) {
            Text(
                "Nadie debe horas ni se le deben. Se anotan solas con «Crear cambio → Solo yo» cuando se añade o quita un turno (cubrir una Noche = 2 Mañanas), o a mano con «+ Anotar».",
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
                            if (b.swapId == null) TextButton(onClick = { askDelete = b }, enabled = ui.online) { Text("×", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        OutlinedButton(onClick = { dialog = p.id to 0 }, enabled = ui.online) { Text("+ Anotar") }
                        if (info.total != 0) Button(onClick = { dialog = p.id to -info.total }, enabled = ui.online) {
                            Text("Saldar ${fmtSaldo(info.total).removePrefix("+").removePrefix("−")}")
                        }
                    }
                }
            }
        }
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
                OutlinedTextField(reason, { reason = it.take(300) }, label = { Text("Justificación") }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                Text(
                    "Para cambiar turnos usa «Crear cambio → Solo yo»: el saldo se anota solo. Esto es para horas sin cambio en el calendario (pagadas, no reclamadas…).",
                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = pid != null && date != null && h != null && h > 0 && reason.isNotBlank(),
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
fun SettingsScreen(ui: UiState, vm: MainViewModel, onboarding: Boolean = false) {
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

        SectionTitle("Apariencia")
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

        SectionTitle("Ajustes avanzados")
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Sincronizar con una PC")
                Text(
                    if (pcOn) "Envía tus cambios a la web de Shifter y trae los de los demás"
                    else "Desactivado: la app usa el plan de este móvil (p. ej. un archivo .shifter)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            androidx.compose.material3.Switch(
                checked = pcOn,
                onCheckedChange = { on -> if (on) pcOn = true else if (ui.standalone) pcOn = false else askOff = true },
            )
        }
        if (pcOn) {
            Spacer(Modifier.height(8.dp))
            ServerFields()
            if (!ui.standalone) {
                SyncPill(ui, Modifier.padding(top = 12.dp))
                SectionTitle("Sincronizar con la PC cada")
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
                    "Además se envía solo unos segundos después de cada cambio y al cerrar la app. Si la PC está apagada, se reintenta después.",
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = vm::syncNow, enabled = !ui.syncing, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(if (ui.syncing) "Sincronizando…" else "Sincronizar ahora")
                }
            }
        }

        SectionTitle("Acerca de")
        Text("Shifter móvil ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
        Text(
            "El móvil tiene su propia base: pintas, editas y calculas sin la PC. Con la PC activada, cada cierto tiempo envía tus cambios y trae los de la web; si los dos tocan lo mismo, gana el cambio más reciente.",
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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