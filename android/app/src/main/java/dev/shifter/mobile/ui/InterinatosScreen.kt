package dev.shifter.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.shifter.mobile.Interinatos
import dev.shifter.mobile.Interinatos.Interinato
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.UiState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import java.time.LocalDate

/** Icono de la pestaña: una hoja de contrato con la esquina doblada y sus renglones. */
val ContractIcon: ImageVector by lazy {
    ImageVector.Builder("contract", 24.dp, 24.dp, 24f, 24f).path(
        stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ) {
        moveTo(6f, 2.9f); horizontalLineTo(14f); lineTo(18.6f, 7.5f); verticalLineTo(21.1f)
        horizontalLineTo(6f); close()
        moveTo(13.8f, 3.1f); verticalLineTo(7.7f); horizontalLineTo(18.4f)
        moveTo(8.8f, 12.2f); horizontalLineTo(15.6f)
        moveTo(8.8f, 15.4f); horizontalLineTo(15.6f)
        moveTo(8.8f, 18.1f); horizontalLineTo(12.6f)
    }.build()
}

/**
 * Interinatos (beta): pestaña propia, al lado de Resumen y Cambios. De cuándo a cuándo estuvo
 * contratada cada persona, a quién cubre y qué días faltan por pintar. Lo mismo que la pestaña
 * Interinatos de la web (interinatos.js). No toca el calendario ni las cuentas de Finanzas.
 */
@Composable
fun InterinatosScreen(ui: UiState, vm: MainViewModel) {
    val data = ui.data ?: return
    var personId by rememberSaveable(ui.personId) { mutableStateOf(ui.personId ?: data.people.firstOrNull()?.id ?: 0) }
    var pickPerson by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<Int, Interinato>?>(null) } // índice (-1 = nuevo) y datos
    var borrar by remember { mutableStateOf(-1) }

    val person = data.people.firstOrNull { it.id == personId }
    val list = Interinatos.of(data.settings, personId)
    val libres = Interinatos.runs(data, personId).filter { (s, e) -> list.none { it.start == s && it.end == e } }
    val avisos = Interinatos.issues(data, personId, list)
    val hoy = LocalDate.now().toString()
    val vigente = list.firstOrNull { it.start <= hoy && it.end >= hoy }
    val siguiente = list.firstOrNull { it.start > hoy }

    fun guardar(nueva: List<Interinato>) =
        vm.saveSettings(mapOf("interinatos" to Interinatos.with(data.settings, personId, nueva.sortedBy { it.start })))

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Interinatos", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Text(
                "BETA", Modifier
                    .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        // de quién son: se elige aquí mismo, sin salir de la pestaña
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            AssistChip(onClick = { pickPerson = true }, label = { Text(person?.display ?: "Elegir persona") },
                trailingIcon = { Icon(Icons.Filled.KeyboardArrowDown, null) })
            Spacer(Modifier.weight(1f))
            if (list.isNotEmpty()) {
                val total = list.sumOf { Interinatos.days(it.start, it.end).size }
                Text("${list.size} · $total días", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // dónde está hoy: con contrato (y cuánto le queda) o sin él
        InterCard(MaterialTheme.colorScheme.secondaryContainer) {
            when {
                vigente != null -> {
                    val quedan = Interinatos.days(hoy, vigente.end).size - 1
                    Text(Interinatos.TIPOS.firstOrNull { it.first == vigente.kind }?.second ?: "Interinato",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text("Hasta el ${Interinatos.fmtDate(vigente.end)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(if (quedan > 0) "Quedan $quedan días" else "Termina hoy",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                siguiente != null -> {
                    Text("Sin contrato hoy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("El siguiente empieza el ${Interinatos.fmtDate(siguiente.start)}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                list.isNotEmpty() -> {
                    Text("Sin contrato hoy", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("El último terminó el ${Interinatos.fmtDate(list.last().end)}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                else -> {
                    Text("Todavía ningún interinato", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Añádelo abajo o usa una de las sugerencias",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }

        list.forEachIndexed { k, i ->
            InterCard(MaterialTheme.colorScheme.surfaceContainer) {
                InterinatoRow(i, data, hoy, onEdit = { editing = k to i }, onDelete = { borrar = k }, puedeEditar = ui.canEdit)
            }
        }

        Button(
            onClick = {
                val primero = Interinatos.paintedDates(data, personId).firstOrNull().orEmpty()
                editing = -1 to Interinato(start = list.lastOrNull()?.end?.let(Interinatos::dayAfter) ?: primero, end = "")
            },
            enabled = ui.canEdit,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        ) { Text("Añadir interinato") }
        Nota("Esto no cambia el calendario ni las cuentas de Finanzas: solo guarda de cuándo a cuándo estuviste contratada o contratado, y se lo pasa a tu app de finanzas.", 16.dp)

        if (libres.isNotEmpty()) {
            SectionTitleP("Sugerencias")
            InterCard(MaterialTheme.colorScheme.surfaceContainer) {
                libres.forEachIndexed { k, (s, e) ->
                    if (k > 0) HorizontalDivider(Modifier.padding(vertical = 2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("${Interinatos.fmtDate(s)} → ${Interinatos.fmtDate(e)}", style = MaterialTheme.typography.bodyMedium)
                            Text(Interinatos.duration(s, e), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { editing = -1 to Interinato(start = s, end = e) }, enabled = ui.canEdit) { Text("Usar") }
                    }
                }
                Nota("Cada racha de días seguidos con turno (o libre, vacación, permiso o incapacidad) es un interinato posible. Los días «No trabajado» la cortan, y los que solo son asueto no cuentan: ese se le pone a todo el equipo.", 0.dp)
            }
        }

        if (avisos.isNotEmpty()) {
            SectionTitleP("Lo que no cuadra")
            InterCard(MaterialTheme.colorScheme.errorContainer) {
                avisos.forEach { a ->
                    val texto = when (a) {
                        is Interinatos.Issue.Falta ->
                            "Del ${Interinatos.fmtDate(list[a.index].start)} al ${Interinatos.fmtDate(list[a.index].end)} faltan días por pintar: ${Interinatos.dayList(a.days)}."
                        is Interinatos.Issue.NoTrabajado ->
                            "Del ${Interinatos.fmtDate(list[a.index].start)} al ${Interinatos.fmtDate(list[a.index].end)} hay días como «No trabajado»: ${Interinatos.dayList(a.days)}."
                        is Interinatos.Issue.Pisa ->
                            "El interinato que empieza el ${Interinatos.fmtDate(list[a.index].start)} se pisa con el anterior."
                        is Interinatos.Issue.Fuera ->
                            "Hay días con turno fuera de todo interinato: ${Interinatos.rangeList(a.days, Interinatos.neutralDates(data, personId))}."
                    }
                    Text("• $texto", Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
    }

    if (pickPerson) {
        PersonSheet(data, personId, ui.recents, multi = false, selected = emptySet(),
            onPick = { personId = it; pickPerson = false }, onClear = {}, onDismiss = { pickPerson = false })
    }
    if (borrar >= 0) {
        val i = list.getOrNull(borrar)
        ConfirmDialog(
            "Quitar interinato", if (i == null) "" else "${Interinatos.fmtDate(i.start)} → ${Interinatos.fmtDate(i.end)}",
            "Quitar", danger = true,
            onConfirm = { guardar(list.filterIndexed { k, _ -> k != borrar }); borrar = -1 },
            onDismiss = { borrar = -1 },
        )
    }
    editing?.let { (k, base) ->
        InterinatoDialog(base, k >= 0, data, personId,
            onDismiss = { editing = null },
            onSave = { nuevo ->
                val nueva = list.toMutableList()
                if (k >= 0) nueva[k] = nuevo else nueva += nuevo
                guardar(nueva)
                editing = null
            },
        )
    }
}

@Composable
private fun InterCard(color: Color, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = color),
    ) { Column(Modifier.padding(14.dp)) { content() } }
}

@Composable
private fun SectionTitleP(text: String) =
    Text(text.uppercase(), Modifier.padding(start = 16.dp, top = 16.dp, bottom = 2.dp),
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Nota(text: String, lado: androidx.compose.ui.unit.Dp = 0.dp) = Text(
    text, Modifier.padding(start = lado, end = lado, top = 4.dp),
    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun InterinatoRow(i: Interinato, data: ShifterState, hoy: String, onEdit: () -> Unit, onDelete: () -> Unit, puedeEditar: Boolean) {
    val tipo = Interinatos.TIPOS.firstOrNull { it.first == i.kind }?.second ?: "Interinato"
    val quien = i.coversId?.let { id -> data.people.firstOrNull { it.id == id }?.display } ?: i.coversName
    val motivo = Interinatos.MOTIVOS.firstOrNull { it.first == i.reason }?.second?.lowercase().orEmpty()
    val cubre = when {
        quien.isNotEmpty() && motivo.isNotEmpty() && i.reason.isNotEmpty() -> "$motivo de $quien"
        quien.isNotEmpty() -> "cubre a $quien"
        i.reason.isNotEmpty() -> motivo
        else -> ""
    }
    val estado = when {
        i.start <= hoy && i.end >= hoy -> "ahora"
        i.end < hoy -> "terminado"
        else -> "por venir"
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(tipo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.weight(1f))
        Text(estado, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text("${Interinatos.fmtDate(i.start)} → ${Interinatos.fmtDate(i.end)}",
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
    Text(
        listOf(Interinatos.duration(i.start, i.end), cubre).filter { it.isNotEmpty() }.joinToString(" · "),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (i.note.isNotEmpty()) {
        Text(i.note, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onEdit, enabled = puedeEditar) { Text("Editar") }
        TextButton(onClick = onDelete, enabled = puedeEditar) { Text("Quitar") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InterinatoDialog(base: Interinato, editando: Boolean, data: ShifterState, personId: Int, onDismiss: () -> Unit, onSave: (Interinato) -> Unit) {
    var start by remember { mutableStateOf(base.start) }
    var end by remember { mutableStateOf(base.end) }
    var kind by remember { mutableStateOf(base.kind) }
    var reason by remember { mutableStateOf(base.reason) }
    var coversId by remember { mutableStateOf(base.coversId) }
    var coversName by remember { mutableStateOf(base.coversName) }
    var note by remember { mutableStateOf(base.note) }
    val fecha = Regex("""^\d{4}-\d{2}-\d{2}$""")
    val ok = fecha.matches(start) && fecha.matches(end) && end >= start
    // a quién se puede estar cubriendo: quien esté de vacación, permiso, incapacidad o no trabajado
    val ausentes = if (ok) Interinatos.coverCandidates(data, personId, start, end) else emptyList()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editando) "Editar interinato" else "Nuevo interinato") },
        text = {
            // el alto va antes del scroll: al revés el diálogo se corta y no se puede desplazar
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(start, { start = it.filter { c -> c.isDigit() || c == '-' }.take(10) },
                        label = { Text("Desde") }, placeholder = { Text("2026-09-01") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(end, { end = it.filter { c -> c.isDigit() || c == '-' }.take(10) },
                        label = { Text("Hasta") }, placeholder = { Text("2026-12-31") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                if (ok) Nota(Interinatos.duration(start, end))
                SectionTitle("Qué es")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Interinatos.TIPOS.forEach { (k, l) ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(l) })
                    }
                }
                SectionTitle("Motivo")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Interinatos.MOTIVOS.forEach { (k, l) ->
                        FilterChip(selected = reason == k, onClick = { reason = k }, label = { Text(l) })
                    }
                }
                SectionTitle("Cubre a")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = coversId == null, onClick = { coversId = null }, label = { Text("Nadie") })
                    data.people.filter { it.id != personId }.forEach { p ->
                        val fuera = ausentes.any { it.personId == p.id }
                        FilterChip(selected = coversId == p.id, onClick = { coversId = p.id },
                            label = { Text(if (fuera) "${p.display} ·" else p.display) })
                    }
                }
                if (ausentes.isNotEmpty()) Nota("Con · están quienes tienen vacación, permiso, incapacidad o días no trabajados en esas fechas.")
                OutlinedTextField(coversName, { coversName = it.take(40) }, label = { Text("Si no está en la lista") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                OutlinedTextField(note, { note = it.take(120) }, label = { Text("Nota") },
                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        },
        confirmButton = {
            TextButton(
                enabled = ok,
                onClick = {
                    onSave(Interinato(start, end, kind, reason, coversId, coversName.trim(), note.trim()))
                },
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}
