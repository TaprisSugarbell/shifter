package dev.shifter.mobile.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.Person
import dev.shifter.mobile.Shift
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.UiState
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

private val PALETTE = listOf(
    "#4da3ff", "#f472b6", "#34d399", "#fbbf24", "#a78bfa", "#f87171", "#2dd4bf", "#fb923c",
    "#a0649c", "#7b6cf0", "#e8753a", "#f6a92b", "#10b981", "#64748b", "#94a3b8", "#1e3a8a",
)

private fun hex(c: Long) = "#%06x".format(c and 0xFFFFFF)

@Composable
fun ManageScreen(ui: UiState, vm: MainViewModel) {
    val data = ui.data
    var section by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text("Más", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 20.dp, top = 16.dp))
        SyncPill(ui, Modifier.padding(start = 20.dp, top = 4.dp, bottom = 8.dp))
        if (data == null) {
            Text("Conéctate al servidor para gestionar personas, turnos y opciones.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Group("Personas", "${data.people.size} personas · fichas, colores y fijados", section == "people") { section = if (section == "people") null else "people" }
            if (section == "people") PeopleSection(data, ui, vm)
            Group("Turnos", "${data.shifts.size} turnos · nombre, letra, color y horario", section == "shifts") { section = if (section == "shifts") null else "shifts" }
            if (section == "shifts") ShiftsSection(data, ui, vm)
            Group("Opciones de la web", "Calendario, pago, reunión, cambios y exportación", section == "options") { section = if (section == "options") null else "options" }
            if (section == "options") OptionsSection(data, ui, vm)
            Group("Importar / exportar", "Copias JSON, CSV y SQLite", section == "data") { section = if (section == "data") null else "data" }
            if (section == "data") DataSection(ui, vm)
        }
        Group("Conexión y apariencia", ui.serverUrl.removePrefix("http://"), section == "app") { section = if (section == "app") null else "app" }
        if (section == "app") SettingsScreen(ui, vm)
    }
}

@Composable
private fun Group(title: String, subtitle: String, open: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        shape = MaterialTheme.shapes.large,
        color = if (open) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if (open) "▴" else "▾", style = MaterialTheme.typography.titleMedium)
        }
    }
}

// --- personas ---

@Composable
private fun PeopleSection(data: ShifterState, ui: UiState, vm: MainViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) } // -1 = nueva
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, placeholder = { Text("Buscar persona…") }, singleLine = true,
                shape = RoundedCornerShape(50), modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Button(onClick = { editing = -1 }, enabled = ui.canEdit) { Text("+ Añadir") }
        }
        val q = query.trim().lowercase()
        data.people.sortedWith(compareBy({ !it.pinned }, { it.pinOrder }, { it.display.lowercase() }))
            .filter { q.isEmpty() || it.display.lowercase().contains(q) || it.name.lowercase().contains(q) }
            .forEach { p ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = ui.canEdit) { editing = p.id }.padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(p, 34)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.display + if (p.emoji.isNotEmpty()) " ${p.emoji}" else "", fontWeight = FontWeight.Medium)
                        val sub = listOfNotNull(p.name.takeIf { it != p.display }, p.profile["phone"]?.ifEmpty { null }, p.profile["employee_no"]?.ifEmpty { null }?.let { "nº $it" })
                        if (sub.isNotEmpty()) Text(sub.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.togglePin(p.id) }, enabled = ui.canEdit) {
                        Icon(Icons.Filled.Star, if (p.pinned) "Quitar fijado" else "Fijar",
                            tint = if (p.pinned) PayColor else MaterialTheme.colorScheme.outline)
                    }
                }
            }
    }
    editing?.let { id ->
        PersonDialog(data.people.firstOrNull { it.id == id }, vm, onDismiss = { editing = null })
    }
}

@Composable
private fun PersonDialog(p: Person?, vm: MainViewModel, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(p?.name.orEmpty()) }
    var nick by rememberSaveable { mutableStateOf(p?.nick.orEmpty()) }
    var emoji by rememberSaveable { mutableStateOf(p?.emoji.orEmpty()) }
    var color by rememberSaveable { mutableStateOf(p?.let { hex(it.color) } ?: PALETTE.first()) }
    val profile = remember { mutableStateMapOf<String, String>().apply { ShifterState.PROFILE_FIELDS.forEach { put(it, p?.profile?.get(it).orEmpty()) } } }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    val labels = mapOf("phone" to "Teléfono", "email" to "Email", "telegram" to "Telegram", "employee_no" to "Nº empleado", "hired_on" to "Fecha de ingreso", "notes" to "Notas")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (p == null) "Nueva persona" else "Editar persona") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedTextField(nick, { nick = it.take(24) }, label = { Text("Apodo") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(emoji, { emoji = it.take(8) }, label = { Text("Emoji") }, singleLine = true, modifier = Modifier.width(90.dp))
                }
                ColorPicker(color) { color = it }
                ShifterState.PROFILE_FIELDS.forEach { f ->
                    OutlinedTextField(
                        profile[f].orEmpty(), { profile[f] = it }, label = { Text(labels[f] ?: f) },
                        singleLine = f != "notes", minLines = if (f == "notes") 2 else 1,
                        keyboardOptions = KeyboardOptions(keyboardType = when (f) {
                            "phone" -> KeyboardType.Phone
                            "email" -> KeyboardType.Email
                            else -> KeyboardType.Text
                        }),
                        placeholder = if (f == "hired_on") ({ Text("AAAA-MM-DD") }) else null,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
                if (p != null) TextButton(onClick = { askDelete = true }, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Eliminar persona", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                val body = JSONObject().put("name", name.trim()).put("nick", nick.trim()).put("emoji", emoji.trim()).put("color", color)
                    .put("is_primary", p?.isPrimary ?: false) // el servidor reescribe el principal con lo que llegue
                profile.forEach { (k, v) -> body.put(k, v.trim()) }
                vm.savePerson(p?.id, body)
                onDismiss()
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
    if (askDelete && p != null) {
        ConfirmDialog("Eliminar a ${p.display}", "Se borran también todas sus asignaciones y cambios. No se puede deshacer.", "Eliminar", danger = true,
            onConfirm = { vm.deletePerson(p.id); askDelete = false; onDismiss() }, onDismiss = { askDelete = false })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPicker(value: String, onChange: (String) -> Unit) {
    Text("Color", Modifier.padding(top = 10.dp, bottom = 6.dp), style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PALETTE.forEach { c ->
            val col = ShifterState.parseColor(c, 0xFF888888).toColor()
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(col)
                    .border(if (c.equals(value, true)) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                    .clickable { onChange(c) },
            )
        }
    }
    OutlinedTextField(value, { v -> onChange(v.take(7)) }, label = { Text("Hex") }, singleLine = true,
        leadingIcon = { Box(Modifier.size(18.dp).clip(CircleShape).background(ShifterState.parseColor(value, 0xFF888888).toColor())) },
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
}

// --- turnos ---

@Composable
private fun ShiftsSection(data: ShifterState, ui: UiState, vm: MainViewModel) {
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Button(onClick = { editing = -1 }, enabled = ui.canEdit, modifier = Modifier.align(Alignment.End)) { Text("+ Añadir turno") }
        data.shifts.sortedBy { it.sortOrder }.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = ui.canEdit) { editing = s.id }.padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val bg = s.color.toColor()
                Box(Modifier.size(width = 40.dp, height = 32.dp).clip(RoundedCornerShape(8.dp)).background(bg), contentAlignment = Alignment.Center) {
                    Text(s.abbr, color = contrastOn(bg), fontWeight = FontWeight.ExtraBold)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.name, fontWeight = FontWeight.Medium)
                    Text(listOfNotNull(s.hours ?: "sin horario", "libre".takeIf { s.isOff }).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    editing?.let { id -> ShiftDialog(data.shifts.firstOrNull { it.id == id }, vm) { editing = null } }
}

@Composable
private fun ShiftDialog(s: Shift?, vm: MainViewModel, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(s?.name.orEmpty()) }
    var abbr by rememberSaveable { mutableStateOf(s?.abbr.orEmpty()) }
    var color by rememberSaveable { mutableStateOf(s?.let { hex(it.color) } ?: "#888888") }
    var start by rememberSaveable { mutableStateOf(s?.start.orEmpty()) }
    var end by rememberSaveable { mutableStateOf(s?.end.orEmpty()) }
    var off by rememberSaveable { mutableStateOf(s?.isOff ?: false) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    val timeOk = { t: String -> t.isEmpty() || Regex("^([01]\\d|2[0-3]):[0-5]\\d$").matches(t) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (s == null) "Nuevo turno" else "Editar turno") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(abbr, { abbr = it.take(2).uppercase() }, label = { Text("Letra") }, singleLine = true, modifier = Modifier.width(80.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedTextField(start, { start = it.take(5) }, label = { Text("Inicio") }, placeholder = { Text("HH:MM") }, singleLine = true, isError = !timeOk(start), modifier = Modifier.weight(1f))
                    OutlinedTextField(end, { end = it.take(5) }, label = { Text("Fin") }, placeholder = { Text("HH:MM") }, singleLine = true, isError = !timeOk(end), modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Es día libre (no cuenta horas)", Modifier.weight(1f))
                    Switch(off, { off = it })
                }
                ColorPicker(color) { color = it }
                if (s != null) TextButton(onClick = { askDelete = true }, modifier = Modifier.padding(top = 8.dp)) {
                    Text("Eliminar turno", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && abbr.isNotBlank() && timeOk(start) && timeOk(end), onClick = {
                vm.saveShift(s?.id, JSONObject().put("name", name.trim()).put("abbr", abbr.trim()).put("color", color)
                    .put("start_time", start.ifEmpty { JSONObject.NULL }).put("end_time", end.ifEmpty { JSONObject.NULL }).put("is_off", off))
                onDismiss()
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
    if (askDelete && s != null) {
        ConfirmDialog("Eliminar ${s.name}", "Se borran también todas las asignaciones con este turno. No se puede deshacer.", "Eliminar", danger = true,
            onConfirm = { vm.deleteShift(s.id); askDelete = false; onDismiss() }, onDismiss = { askDelete = false })
    }
}

// --- opciones globales (modal Opciones de la web; el tema del móvil va aparte) ---

@Composable
private fun OptionsSection(data: ShifterState, ui: UiState, vm: MainViewModel) {
    val values = remember(data) {
        mutableStateMapOf<String, String>().apply {
            listOf("first_day", "show_week_of_month", "show_week_hours", "highlight_weekends", "show_adjacent_days", "pay_day", "meeting_day",
                "weekly_hours_target", "mt_ask", "swap_overlay_letters", "swap_highlight_cells", "export_tasks", "weekend_border_color", "weekend_letter_color",
            ).forEach { put(it, data.settings[it].orEmpty()) }
        }
    }
    Column(Modifier.padding(horizontal = 20.dp)) {
        SectionTitle("Calendario")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Primer día de la semana", Modifier.weight(1f))
            listOf("monday" to "Lunes", "sunday" to "Domingo").forEach { (k, l) ->
                val on = (values["first_day"].orEmpty().ifEmpty { "monday" }) == k
                TextButton(onClick = { values["first_day"] = k }) { Text(l, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        OptionSwitch(values, "show_week_of_month", "Semana del mes")
        OptionSwitch(values, "show_week_hours", "Horas de la semana")
        OptionSwitch(values, "highlight_weekends", "Resaltar fines de semana")
        OptionSwitch(values, "show_adjacent_days", "Días del mes anterior/siguiente")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            OutlinedTextField(values["weekend_border_color"].orEmpty(), { values["weekend_border_color"] = it.take(7) }, label = { Text("Contorno finde") }, singleLine = true, modifier = Modifier.weight(1f))
            OutlinedTextField(values["weekend_letter_color"].orEmpty(), { values["weekend_letter_color"] = it.take(7) }, label = { Text("Letras Sáb/Dom") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        SectionTitle("Fechas especiales")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(values["pay_day"].orEmpty(), { values["pay_day"] = it.filter(Char::isDigit).take(2) }, label = { Text("Día de pago") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            OutlinedTextField(values["meeting_day"].orEmpty(), { values["meeting_day"] = it.filter(Char::isDigit).take(2) }, label = { Text("Reunión (0=auto)") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        }
        OutlinedTextField(values["weekly_hours_target"].orEmpty(), { values["weekly_hours_target"] = it.filter(Char::isDigit).take(3) }, label = { Text("Objetivo de horas semanales") },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        SectionTitle("Cambios de turno")
        OptionSwitch(values, "mt_ask", "Preguntar siempre al interpretar un MT")
        OptionSwitch(values, "swap_overlay_letters", "Mostrar letra tentativa en cambios pendientes")
        OptionSwitch(values, "swap_highlight_cells", "Resaltar días con cambio pendiente")
        SectionTitle("Exportación")
        OptionSwitch(values, "export_tasks", "Incluir asignaciones al exportar")
        Button(
            onClick = { vm.saveSettings(values.toMap()) },
            enabled = ui.canEdit,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
        ) { Text("Guardar opciones") }
        Text("El token del bot de Telegram solo se edita desde la web.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun OptionSwitch(values: MutableMap<String, String>, key: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(1f))
        Switch(checked = values[key] == "1", onCheckedChange = { values[key] = if (it) "1" else "0" })
    }
}

// --- importar / exportar ---

@Composable
private fun DataSection(ui: UiState, vm: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingImport by remember { mutableStateOf<Pair<String, Uri>?>(null) }
    var importKind by rememberSaveable { mutableStateOf("json") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) pendingImport = importKind to uri
    }
    Column(Modifier.padding(horizontal = 20.dp)) {
        SectionTitle("Exportar (compartir archivo)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("json" to "JSON", "csv" to "CSV", "sqlite" to "SQLite").forEach { (kind, label) ->
                OutlinedButton(onClick = {
                    scope.launch {
                        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                        val ext = if (kind == "sqlite") "db" else kind
                        val file = File(dir, "shifter_${java.time.LocalDate.now()}.$ext")
                        val err = vm.exportFile(kind, file)
                        if (err != null) vm.toast(err) else {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                            val send = Intent(Intent.ACTION_SEND).setType(if (kind == "csv") "text/csv" else "application/octet-stream")
                                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send, "Exportar $label"))
                        }
                    }
                }, enabled = ui.online, modifier = Modifier.weight(1f)) { Text(label) }
            }
        }
        Text("Las imágenes PNG se exportan con el botón compartir del calendario y de Resumen.",
            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SectionTitle("Importar (reemplaza datos del servidor)")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("json" to "JSON", "csv" to "CSV", "sqlite" to "SQLite").forEach { (kind, label) ->
                OutlinedButton(onClick = { importKind = kind; picker.launch("*/*") }, enabled = ui.online, modifier = Modifier.weight(1f)) { Text(label) }
            }
        }
    }
    pendingImport?.let { (kind, uri) ->
        ConfirmDialog(
            "Importar ${kind.uppercase()}",
            if (kind == "csv") "Se añadirán las asignaciones del CSV a los datos actuales."
            else "Se reemplazarán TODOS los datos del servidor (personas, turnos y asignaciones) por los del archivo. Haz antes una copia SQLite.",
            "Importar", danger = kind != "csv",
            onConfirm = {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "import.$kind"
                if (bytes == null) vm.toast("No se pudo leer el archivo") else vm.importFile(kind, name, bytes)
                pendingImport = null
            },
            onDismiss = { pendingImport = null },
        )
    }
}
