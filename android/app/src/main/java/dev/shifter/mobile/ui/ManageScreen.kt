package dev.shifter.mobile.ui

import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.AssistChip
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
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import dev.shifter.mobile.CHANGELOG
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

/** Color para alguien nuevo: uno de la paleta que no tenga nadie, al azar; si están todos, uno cualquiera. */
fun colorLibre(gente: List<dev.shifter.mobile.Person>): String {
    val usados = gente.map { hex(it.color).lowercase() }.toSet()
    return PALETTE.shuffled().firstOrNull { it.lowercase() !in usados } ?: PALETTE.random()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ManageScreen(ui: UiState, vm: MainViewModel) {
    val data = ui.data
    // las secciones abiertas, separadas por comas (así se guardan al girar y caben varias)
    var abiertas by rememberSaveable { mutableStateOf("") }
    fun abierta(clave: String) = clave in abiertas.split(",")
    var verNovedades by rememberSaveable { mutableStateOf(false) }
    var ajustesOcultos by rememberSaveable { mutableStateOf(false) }
    fun toggle(key: String) {
        val ahora = abiertas.split(",")
        abiertas = (if (key in ahora) ahora - key else ahora + key).filter { it.isNotEmpty() }.joinToString(",")
    }
    // la receptora, y un móvil al que un plan dejó en «solo mirar», no editan turnos ni opciones
    val soloRecibe = dev.shifter.mobile.SOLO_RECEPTOR || ui.locked
    // Atás cierra la sección abierta antes de volver al mes
    BackHandler(enabled = abiertas.isNotEmpty()) { abiertas = "" }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Text("Más", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 20.dp, top = 16.dp))
        SyncPill(ui, vm, Modifier.padding(start = 20.dp, top = 4.dp, bottom = 4.dp))

        if (data == null) {
            Text("Conéctate al servidor para gestionar personas, turnos y opciones.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (soloRecibe) {
            // la receptora solo mira el plan: no se añaden turnos ni se tocan las opciones
        } else {
            Caption("Equipo")

            // las fichas de las personas viven ahora en la pestaña Equipo → Personas
            Group("🕒", "Turnos", "${data.shifts.size} turnos · nombre, letra, color y horario", abierta("shifts")) { toggle("shifts") }
            if (abierta("shifts")) ShiftsSection(data, ui, vm)


            Caption("Calendario")
            Group("📅", "Calendario, pago y reunión", "Primer día, semanas, fines de semana, día de pago, reloj y cambios", abierta("options")) { toggle("options") }
            if (abierta("options")) OptionsSection(data, ui, vm)
        }

        Caption("Esta app")
        Group("🎨", "Apariencia y compartir", "Tema, Equipo, imagen al compartir y widget", abierta("look")) { toggle("look") }
        if (abierta("look")) SettingsScreen(ui, vm, part = "look")
        if (!soloRecibe) Group("🧪", "Funciones", listOfNotNull(
            "Finanzas".takeIf { data?.flag("finance_enabled", false) == true },
            "Nuevas estadísticas".takeIf { ui.statsV2 },
            "Patrones (beta)".takeIf { ui.patternsBeta },
                    ).joinToString(" · ").ifEmpty { "Finanzas y nuevas estadísticas (apagadas)" }, abierta("features")) { toggle("features") }
        if (abierta("features") && !soloRecibe) SettingsScreen(ui, vm, part = "features")
        Group("🔄", "Conexión con la PC", if (ui.standalone) "Sin PC: los datos viven en este móvil" else ui.serverUrl.removePrefix("http://"), abierta("sync")) { toggle("sync") }
        if (abierta("sync")) SettingsScreen(ui, vm, part = "sync")
        if (ui.crashReport != null) {
            Group("🩺", "La app se cerró sola", "Informe del último cierre inesperado: míralo o mándalo", abierta("crash")) { toggle("crash") }
            if (abierta("crash")) CrashSection(ui.crashReport, vm)
        }

        if (data != null) {
            Caption("Datos")
            val datos = if (dev.shifter.mobile.LocalReceptor.current) "Recibir un plan" to "Abrir un plan (.shifter) o pegar un código"
                else "Importar / exportar" to "Compartir plan (.shifter) · copias JSON, CSV y SQLite"
            Group("📦", datos.first, datos.second, abierta("data")) { toggle("data") }
            if (abierta("data")) DataSection(data, ui, vm)
        }

        // el huevo de pascua pide la combinación: todas las secciones de esta pantalla abiertas
        // (la suya no, y la del cierre inesperado tampoco, que casi nunca está) y después mantener
        // pulsada la versión. Una pulsación larga suelta no abre nada.
        val combinacion = buildList {
            if (data != null && !soloRecibe) { add("shifts"); add("options") }
            add("look")
            if (!soloRecibe) add("features")
            add("sync")
            if (data != null) add("data")
            add("version")
        }
        val secreto = combinacion.all { abierta(it) }

        Group(
            "ℹ️", "Esta versión",
            ui.update?.let { "Shifter móvil ${dev.shifter.mobile.BuildConfig.VERSION_NAME} · hay una nueva: $it" }
                ?: "Shifter móvil ${dev.shifter.mobile.BuildConfig.VERSION_NAME}",
            abierta("version"),
        ) { toggle("version") }
        if (abierta("version")) VersionCard(
            ui, vm,
            onNovedades = { verNovedades = true },
            onOculto = { if (secreto) ajustesOcultos = true },
        )
        Spacer(Modifier.height(8.dp))
    }
    if (verNovedades) ChangelogDialog { verNovedades = false }
    if (ajustesOcultos) OcultoDialog(ui, vm) { ajustesOcultos = false }
}

/**
 * Ajustes ocultos: se abre manteniendo pulsada la versión, al final de Más, y no sale en las
 * novedades. Está para lo que no tiene que ver quien recibe el plan.
 */
@Composable
private fun OcultoDialog(ui: UiState, vm: MainViewModel, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } },
        title = { Text("Ajustes ocultos") },
        text = {
            Column {
                Text(
                    "Solo se llega aquí con todas las secciones de Más abiertas y manteniendo pulsada la versión.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OcultoSwitch(
                    "Planes entregados",
                    "La lista de a quién le pasas el plan y el aviso del día 25 (el 24 en febrero).",
                    ui.entregasOn, vm::setEntregasOn,
                )
                if (!dev.shifter.mobile.SOLO_RECEPTOR) OcultoSwitch(
                    "Compartir y exportar",
                    "Vienen apagados, y al reinstalar vuelven a quedar así. Enciéndelos para compartir el " +
                        "calendario, mandar planes y códigos y sacar copias. Los cambios y los contratos no vuelven.",
                    ui.shareUnlocked, vm::setShareUnlocked,
                )
            }
        },
    )
}

@Composable
private fun OcultoSwitch(titulo: String, detalle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(titulo, style = MaterialTheme.typography.titleSmall)
            Text(detalle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Novedades de cada versión: se abre al tocar la versión al final de Más. */
@Composable
private fun ChangelogDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Cerrar") } },
        title = { Text("Novedades") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                val esta = dev.shifter.mobile.BuildConfig.VERSION_NAME.substringBefore("-receptora")
                for (r in CHANGELOG) {
                    val notas = r.visibles
                    if (notas.isEmpty()) continue   // esa versión solo traía funciones de prueba
                    Text(
                        "Versión ${r.version}" + if (r.version == esta) " · esta" else "",
                        Modifier.padding(top = 10.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = if (r.version == esta) MaterialTheme.colorScheme.primary else Color.Unspecified,
                    )
                    for (n in notas) {
                        Text("• $n", Modifier.padding(top = 3.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text(
                    if (dev.shifter.mobile.SOLO_RECEPTOR) "Esta app empezó en la 1.50: lo de antes es de la otra."
                    else "De las versiones anteriores a la 1.11 no se guardaron notas.",
                    Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

/** El informe del último cierre inesperado: se lee, se manda y se borra. */
@Composable
private fun CrashSection(report: String, vm: MainViewModel) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(
            "Esto es lo que falló la última vez que la app se cerró sola. Mándalo y se puede arreglar.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(max = 260.dp),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp)) {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(report, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val envio = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Shifter: la app se cerró sola")
                        .putExtra(Intent.EXTRA_TEXT, report)
                    ctx.startActivity(Intent.createChooser(envio, "Mandar el informe"))
                },
                modifier = Modifier.weight(1f),
            ) { Text("Mandar") }
            OutlinedButton(onClick = vm::clearCrash, modifier = Modifier.weight(1f)) { Text("Borrar") }
        }
    }
}

@Composable
private fun Caption(text: String) {
    Text(text.uppercase(), Modifier.padding(start = 22.dp, top = 16.dp, bottom = 2.dp), style = captionStyle, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Group(icon: String, title: String, subtitle: String, open: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        color = if (open) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) { Text(icon, fontSize = 18.sp) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
            Text(if (open) "▴" else "▾", style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * Apartado «Esta versión»: qué hay instalado, buscar una más nueva (o bajarla, si ya se encontró) y
 * las novedades. Una tarjeta con filas, como el resto de la pantalla.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VersionCard(ui: UiState, vm: MainViewModel, onNovedades: () -> Unit, onOculto: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            VersionRow(
                "📱", "Shifter móvil", dev.shifter.mobile.BuildConfig.VERSION_NAME,
                // los ajustes ocultos se abren aquí, con la combinación hecha
                modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onOculto),
            )
            Linea()
            val v = ui.update
            val bajando = ui.descarga
            if (v != null) VersionRow(
                "⬇️",
                if (bajando != null) "Bajando la $v…" else "Hay una versión nueva: $v",
                if (bajando != null) "$bajando %" else "instalar",
                destacado = true,
                // mientras baja la fila no hace nada: tocarla otra vez no empieza otra descarga
                modifier = if (bajando != null) Modifier else Modifier.clickable { vm.actualizar() },
            ) else VersionRow(
                "🔄", "Buscar versión nueva", "",
                modifier = Modifier.clickable { vm.buscarVersion() },
            )
            Linea()
            VersionRow("📝", "Novedades", "", modifier = Modifier.clickable { onNovedades() })
        }
    }
}

@Composable
private fun VersionRow(icono: String, titulo: String, valor: String, destacado: Boolean = false, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(icono, fontSize = 18.sp)
        Spacer(Modifier.width(14.dp))
        Text(
            titulo, Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = if (destacado) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        if (valor.isNotEmpty()) Text(
            valor,
            style = MaterialTheme.typography.labelLarge,
            color = if (destacado) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** La rayita entre filas de una tarjeta, alineada con el texto. */
@Composable
private fun Linea() {
    HorizontalDivider(
        Modifier.padding(start = 48.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

// --- personas ---

@Composable
fun PeopleSection(data: ShifterState, ui: UiState, vm: MainViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) } // -1 = nueva
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(query, { query = it }, placeholder = { Text("Buscar persona…") }, singleLine = true,
                shape = RoundedCornerShape(50), modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            if (ui.canEdit) Button(onClick = { editing = -1 }) { Text("+ Añadir") }
        }
        // orden de los fijados (salen primero en el selector de persona): ▲▼ como arrastrar en la web
        val pinned = data.people.filter { it.pinned }.sortedWith(compareBy({ it.pinOrder }, { it.display.lowercase() }))
        if (pinned.size > 1 && query.isBlank()) {
            Text("ORDEN DE LOS FIJADOS", Modifier.padding(top = 12.dp, bottom = 4.dp), style = captionStyle, color = MaterialTheme.colorScheme.primary)
            pinned.forEachIndexed { i, p ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("${i + 1}", Modifier.width(22.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Avatar(p, 26)
                    Spacer(Modifier.width(10.dp))
                    Text(p.display, Modifier.weight(1f))
                    fun move(to: Int) = vm.reorderPinned(pinned.map { it.id }.toMutableList().apply { add(to, removeAt(i)) })
                    IconButton(onClick = { move(i - 1) }, enabled = ui.canEdit && i > 0) { Text("▲") }
                    IconButton(onClick = { move(i + 1) }, enabled = ui.canEdit && i < pinned.size - 1) { Text("▼") }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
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
        val persona = data.people.firstOrNull { it.id == id }
        PersonDialog(persona, vm, nuevoColor = colorLibre(data.people), onDismiss = { editing = null })
    }
}

@Composable
fun PersonDialog(p: Person?, vm: MainViewModel, nuevoColor: String, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(p?.name.orEmpty()) }
    var nick by rememberSaveable { mutableStateOf(p?.nick.orEmpty()) }
    var emoji by rememberSaveable { mutableStateOf(p?.emoji.orEmpty()) }
    var color by rememberSaveable { mutableStateOf(p?.let { hex(it.color) } ?: nuevoColor) }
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
        ConfirmDialog("Eliminar a ${p.display}", "Se borran sus días y su saldo. Sus cambios de turno se conservan (también son de la otra persona) con su nombre.", "Eliminar", danger = true,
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
    if (s != null) {
        // turno existente: solo se cambia el nombre (no se borra; sus días siguen siendo el mismo turno)
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Cambiar nombre del turno") },
            text = {
                Column {
                    OutlinedTextField(name, { name = it }, label = { Text("Nombre") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${s.abbr} · ${s.hours ?: "sin horario"}\nLos turnos no se pueden borrar ni cambiar de letra, color u horario; sus días siguen igual.",
                        Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = { vm.saveShift(s.id, JSONObject().put("name", name.trim())); onDismiss() }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
        )
        return
    }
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
                "utc_clock", "utc_offset", "asuetos_nacionales",
            ).forEach { put(it, data.settings[it].orEmpty()) }
            if (this["utc_offset"].isNullOrEmpty()) put("utc_offset", "5")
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
        NationalDays(values)
        SectionTitle("Cambios de turno")
        OptionSwitch(values, "mt_ask", "Preguntar siempre al interpretar un MT")
        OptionSwitch(values, "swap_overlay_letters", "Mostrar letra tentativa en cambios pendientes")
        OptionSwitch(values, "swap_highlight_cells", "Resaltar días con cambio pendiente")
        SectionTitle("Reloj (pestaña Equipo)")
        val clocks = listOf("0" to "Ninguno", "1" to "UTC", "2" to "Mío")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            clocks.forEachIndexed { i, (k, l) ->
                val cur = values["utc_clock"].orEmpty().let { if (it in setOf("1", "2")) it else "0" }
                SegmentedButton(selected = cur == k, onClick = { values["utc_clock"] = k },
                    shape = SegmentedButtonDefaults.itemShape(i, clocks.size)) { Text(l) }
            }
        }
        Text("UTC: hora UTC+0, en rojo de 01:00–04:00 y 06:00–10:00. Mío: UTC−6 más los minutos de abajo.",
            Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(values["utc_offset"].orEmpty(), { v -> values["utc_offset"] = v.filter { it.isDigit() || it == '-' }.take(4) },
            label = { Text("Minutos que va adelantado el mío") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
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

/** Días que son asueto todos los años: se guardan como «MM-DD» y se ponen solos en cada año. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NationalDays(values: MutableMap<String, String>) {
    val dias = ShifterState.parseNationalDays(values["asuetos_nacionales"])
    var dia by remember { mutableStateOf("") }
    var mes by remember { mutableStateOf("") }
    val guardar = { nuevos: List<String> ->
        values["asuetos_nacionales"] = org.json.JSONArray(nuevos.distinct().sorted()).toString()
    }
    Text("Asuetos nacionales (se ponen solos todos los años)", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
    if (dias.isEmpty()) {
        Text("Ninguno todavía.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            dias.forEach { d ->
                val mesN = d.take(2).toIntOrNull() ?: 1
                AssistChip(
                    onClick = { guardar(dias - d) },
                    label = { Text("${d.drop(3).trimStart('0')} ${MESES_CORTOS.getOrElse(mesN - 1) { "" }}") },
                    trailingIcon = { Text("×", fontWeight = FontWeight.Bold) },
                )
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        OutlinedTextField(dia, { dia = it.filter(Char::isDigit).take(2) }, label = { Text("Día") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        OutlinedTextField(mes, { mes = it.filter(Char::isDigit).take(2) }, label = { Text("Mes") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
        TextButton(onClick = {
            val d = dia.toIntOrNull() ?: 0
            val m = mes.toIntOrNull() ?: 0
            if (d in 1..31 && m in 1..12) {
                guardar(dias + "%02d-%02d".format(m, d))
                dia = ""; mes = ""
            }
        }) { Text("Añadir") }
    }
    Text("Se guarda el día y el mes: cada año que abras, esos días salen ya como asueto para todo el equipo. Quitar uno no borra los asuetos ya puestos.",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val MESES_CORTOS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

@Composable
private fun OptionSwitch(values: MutableMap<String, String>, key: String, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, Modifier.weight(1f))
        Switch(checked = values[key] == "1", onCheckedChange = { values[key] = if (it) "1" else "0" })
    }
}

// --- importar / exportar ---

/** Botón «Abrir un plan»: elige un archivo .shifter y lo ofrece a la app (se confirma antes de abrirlo). */
@Composable
fun rememberOpenPlan(vm: MainViewModel): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            vm.offerPlan(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { readPlanText(context, uri) })
        }
    }
    return { launcher.launch(arrayOf("*/*")) }
}

/** Lee un archivo recibido (máx. 5 MB); null si no se puede. */
fun readPlanText(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = input.readNBytesCompat(dev.shifter.mobile.PlanFile.MAX_BYTES + 1)
        if (bytes.size > dev.shifter.mobile.PlanFile.MAX_BYTES) null else String(bytes, Charsets.UTF_8)
    }
}.getOrNull()

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < max) {
        val n = read(buf, 0, minOf(buf.size, max - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

@Composable
private fun DataSection(data: ShifterState, ui: UiState, vm: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingImport by remember { mutableStateOf<Pair<String, Uri>?>(null) }
    var importKind by rememberSaveable { mutableStateOf("json") }
    var planPerson by rememberSaveable { mutableStateOf(ui.person?.id) }
    var pickPlan by rememberSaveable { mutableStateOf(false) }
    var qrMonth by rememberSaveable { mutableStateOf(ui.month) }
    var qrCode by rememberSaveable { mutableStateOf<String?>(null) }
    var qrYear by rememberSaveable { mutableStateOf(ui.month.year) }
    var pasteCode by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) pendingImport = importKind to uri
    }
    val openPlan = rememberOpenPlan(vm)
    // viene puesto: lo normal es pasar el plan para que lo miren, no para que lo editen
    var soloLectura by rememberSaveable { mutableStateOf(true) }
    val receptor = dev.shifter.mobile.LocalReceptor.current
    val who = planPerson?.let(data::person)
    Column(Modifier.padding(horizontal = 20.dp)) {
        if (!receptor) {
        SectionTitle("Plan para compartir (.shifter)")
        Text(
            "El plan de una persona: turnos, cambios y saldo. Se abre en la app sin PC.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Solo mirar")
                Text(
                    if (soloLectura) "Al abrirlo, ese móvil se queda sin lápiz hasta que le mandes un plan sin esta casilla."
                    else "Ese móvil podrá editar su plan.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(soloLectura, { soloLectura = it })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            OutlinedButton(onClick = { pickPlan = true }, modifier = Modifier.weight(1f)) { Text(who?.name ?: "Elegir persona", maxLines = 1) }
            Button(onClick = {
                val p = who ?: return@Button vm.toast("Elige la persona")
                scope.launch {
                    val file = vm.exportPlan(p.id, File(context.cacheDir, "exports"), soloLectura) ?: return@launch vm.toast("No se pudo crear el archivo")
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                    val send = Intent(Intent.ACTION_SEND).setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, "Plan de ${p.name}")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, "Compartir plan de ${p.name}"))
                }
            }, enabled = who != null) { Text("Compartir") }
        }
        }
        if (receptor) SectionTitle("Recibir un plan")
        OutlinedButton(onClick = openPlan, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Abrir un plan (.shifter)…") }
        if (receptor) {
            OutlinedButton(onClick = { pasteCode = true }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Pegar un código") }
        }

        if (!receptor) {
        SectionTitle("Un mes por QR")
        Text(
            "Solo los turnos de un mes, en un QR que el otro móvil lee con su cámara.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MonthPicker(qrMonth, { qrMonth = it }, Modifier.fillMaxWidth().padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(onClick = {
                val p = who ?: return@Button vm.toast("Elige la persona")
                qrCode = runCatching { dev.shifter.mobile.MonthCode.encode(data, p.id, qrMonth) }.getOrNull()
                    ?: return@Button vm.toast("No se pudo crear el código")
            }, enabled = who != null, modifier = Modifier.weight(1f)) { Text("Ver el QR") }
            OutlinedButton(onClick = { pasteCode = true }, modifier = Modifier.weight(1f)) { Text("Pegar un código") }
        }

        SectionTitle("Un año por QR")
        Text(
            "El año entero de esa persona, comprimido (unos 180 bytes). Sale un QR más denso que el del mes, pero se lee igual de cerca.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        YearPicker(qrYear, { qrYear = it }, Modifier.fillMaxWidth().padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            Button(onClick = {
                val p = who ?: return@Button vm.toast("Elige la persona")
                qrCode = runCatching {
                    dev.shifter.mobile.PlanCode.pack(
                        dev.shifter.mobile.PlanCode.build(data, listOf(p.id), java.time.LocalDate.of(qrYear, 1, 1), java.time.LocalDate.of(qrYear, 12, 31)),
                    )
                }.getOrNull() ?: return@Button vm.toast("No se pudo crear el código")
            }, enabled = who != null, modifier = Modifier.weight(1f)) { Text("Ver el QR del año") }
            OutlinedButton(onClick = {
                val ids = data.people.map { it.id }
                val code = runCatching {
                    dev.shifter.mobile.PlanCode.pack(
                        dev.shifter.mobile.PlanCode.build(data, ids, java.time.LocalDate.of(qrYear, 1, 1), java.time.LocalDate.of(qrYear, 12, 31)),
                    )
                }.getOrNull() ?: return@OutlinedButton vm.toast("No se pudo crear el archivo")
                scope.launch {
                    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                    val f = File(dir, "equipo-$qrYear.shifter").apply { writeText(code) }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", f)
                    val send = Intent(Intent.ACTION_SEND).setType("application/octet-stream")
                        .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, "Turnos del equipo $qrYear")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, "Compartir el año del equipo"))
                }
            }, modifier = Modifier.weight(1f)) { Text("Archivo del equipo") }
        }
        Text(
            "El año de las ${data.people.size} personas (~1 KB), SIN cifrar. Se abre con «Abrir un plan».",
            Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        }

        SectionTitle("Copias de seguridad")
        if (!ui.standalone) {
            Text(
                "Con la PC, las copias las hace la web cada 24 h (en la web: Opciones → Copias de seguridad).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            var tick by remember { mutableStateOf(0) }
            var restoreFile by remember { mutableStateOf<File?>(null) }
            val snaps = remember(tick, ui.data) { vm.snapshots() }
            Text(
                "Sin PC el móvil guarda una copia cada 24 h (las últimas 14). Puedes volver a cualquiera.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { vm.snapshotNow(); tick++ }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) { Text("Hacer una copia ahora") }
            snaps.take(20).forEach { f ->
                val t = java.time.Instant.ofEpochMilli(f.lastModified()).atZone(java.time.ZoneId.systemDefault())
                val kind = when {
                    "_manual" in f.name -> " · manual"
                    "_antes" in f.name -> " · antes de restaurar"
                    else -> ""
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("%02d/%02d/%d %02d:%02d$kind".format(t.dayOfMonth, t.monthValue, t.year, t.hour, t.minute), Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { restoreFile = f }) { Text("Restaurar") }
                }
            }
            restoreFile?.let { f ->
                ConfirmDialog("Restaurar copia", "Todo quedará como estaba en esa copia. Antes se guarda una copia de cómo está ahora.", "Restaurar",
                    onConfirm = { vm.restoreSnapshot(f); restoreFile = null; tick++ }, onDismiss = { restoreFile = null })
            }
        }
        if (!receptor) {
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
    }
    qrCode?.let { code ->
        val compact = dev.shifter.mobile.PlanCode.looksLike(code)
        val link = if (compact) dev.shifter.mobile.PlanCode.link(code) else dev.shifter.mobile.MonthCode.link(code)
        val quien = planPerson?.let(data::person)?.name ?: ""
        val cuando = if (compact) "$qrYear" else "${monthName(qrMonth.month)} ${qrMonth.year}"
        MonthQrDialog(vm, code, link, "$quien · $cuando") { qrCode = null }
    }
    if (pasteCode) PasteCodeDialog(vm) { pasteCode = false }
    if (pickPlan) {
        PersonSheet(data, null, ui.recents, multi = false, selected = emptySet(),
            onPick = { planPerson = it; pickPlan = false }, onClear = {}, onDismiss = { pickPlan = false }, title = "¿El plan de quién?")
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
