package dev.shifter.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shifter.mobile.awayDates
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.SwapItem
import dev.shifter.mobile.Tool
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.runtime.LaunchedEffect
import androidx.activity.compose.BackHandler
import dev.shifter.mobile.UiState
import dev.shifter.mobile.fmtSaldo
import dev.shifter.mobile.ownAdjustDelta
import dev.shifter.mobile.saldoPhrase
import java.time.LocalDate
import java.time.YearMonth

/** Barra de edición rápida (como la de la web). Se abre con el lápiz y se cierra con ▼. */
@Composable
fun QuickBar(ui: UiState, data: ShifterState, vm: MainViewModel) {
    var tab by rememberSaveable { mutableStateOf(0) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    var taskGroup by rememberSaveable { mutableStateOf<String?>(null) } // Asignac.: turno elegido (mañana/noche)
    // los huecos grandes al rellenar: se guardan en texto para que girar el móvil no cierre el diálogo
    var huecoTxt by rememberSaveable { mutableStateOf<String?>(null) }
    var vacDesde by rememberSaveable { mutableStateOf<String?>(null) }   // vacación: día en que empieza
    val person = ui.person
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = 12.dp,
        tonalElevation = 3.dp,
    ) {
        if (ui.tool == Tool.Swap && ui.swap != null) {
            SwapPanel(ui, data, vm)
            return@Surface
        }
        // Atrás con la barra abierta: en Asignaciones vuelve de una vez a elegir el turno
        // (no se queda solo soltando la asignación); si no, suelta la herramienta y luego cierra la barra
        BackHandler {
            when {
                tab == 1 && (taskGroup != null || ui.tool != null) -> { taskGroup = null; vm.pickTool(null) }
                // en Turnos siempre hay un turno elegido (la Mañana al entrar): atrás cierra la barra
                tab != 0 && ui.tool != null -> vm.pickTool(null)
                else -> vm.setEditing(false)
            }
        }
        if (tab == 3 && !ui.patternsBeta) tab = 0 // se apagó la beta con la pestaña abierta
        // volver a Turnos deja elegida la Mañana, igual que al abrir la barra (lo hace setEditing)
        val manana = remember(data) { data.pickerShifts.firstOrNull { it.group == "mañana" && !it.isOff } }
        Column(Modifier.padding(top = 6.dp, bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.setEditing(false) }) { Icon(Icons.Filled.KeyboardArrowDown, "Cerrar edición") }
                // con la beta de patrones hay una pestaña más (va la última para no mover las de siempre)
                val tabs = if (ui.patternsBeta) listOf("Turnos", "Asignar", "Más", "Patrones") else listOf("Turnos", "Asignar", "Más")
                SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                    tabs.forEachIndexed { i, label ->
                        SegmentedButton(
                            selected = tab == i,
                            // volver a tocar la pestaña abierta no hace nada: cada cambio de estado
                            // vuelve a componer el mes entero y se notaba al abrir y cerrar la barra
                            onClick = {
                                if (tab != i) {
                                    tab = i
                                    taskGroup = null
                                    vm.setTool(if (i == 0) manana?.let { Tool.ShiftTool(it.id) } else null)
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(i, tabs.size),
                            icon = {},
                        ) { Text(label, fontSize = if (ui.patternsBeta) 11.sp else 13.sp, maxLines = 1) }
                    }
                }
                Spacer(Modifier.width(12.dp))
            }
            val armado = ui.tool != null
            Text(
                when (val t = ui.tool) {
                    null -> when {
                        tab == 3 -> "Elige un bloque y toca el día en que empieza · ${person?.display ?: ""}"
                    tab == 2 -> "Acciones para ${person?.display ?: ""} en ${monthName(ui.month.month).lowercase()}"
                        tab == 1 && taskGroup != null -> "Elige la asignación de ${if (taskGroup == "noche") "Noche" else "Mañana"} y toca los días"
                        tab == 1 -> "Elige Jefe o el turno para ver sus asignaciones · ${person?.display ?: ""}"
                        else -> "Elige una herramienta y toca los días · ${person?.display ?: ""}"
                    }
                    Tool.Clear -> "Toca los días que quieres borrar"
                    Tool.Lead -> "Toca un día para marcar o quitar jefe de turno"
                    Tool.Swap -> ""
                    is Tool.ShiftTool -> "Toca días para poner ${data.shift(t.shiftId)?.name ?: ""} (otra vez = quitar)"
                    is Tool.TaskTool -> "Toca días para poner la asignación ${t.code}"
                    is Tool.PatternTool -> "Toca el día en que empieza ${t.codes.joinToString("·")} (${t.codes.size} días)"
                },
                // con herramienta elegida es una banda: se ve que un toque en el calendario pinta.
                // Antes iba en el azul de los enlaces, como si el texto se pudiera tocar.
                Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (armado) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = if (armado) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val barScroll = rememberScrollState()
            var pickedAt by remember { mutableStateOf<Int?>(null) }
            // al desplegar, la barra se mueve hasta la asignación elegida para verla con sus variantes
            LaunchedEffect(pickedAt) { pickedAt?.let { barScroll.animateScrollTo((it - 120).coerceAtLeast(0)) } }
            Row(
                // «Más» son solo tres botones: se reparten el ancho y no hace falta desplazar la barra
                Modifier.fillMaxWidth().then(if (tab == 2) Modifier else Modifier.horizontalScroll(barScroll))
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (tab) {
                    0 -> {
                        data.pickerShifts.forEach { s ->
                            ToolChip(s.abbr, s.color.toColor(), ui.tool == Tool.ShiftTool(s.id)) { vm.pickTool(Tool.ShiftTool(s.id)) }
                        }
                        // «Borrar» va al final, separada y en rojo: estaba la primera, justo donde cae
                        // el pulgar al abrir la barra, y con la misma pinta que un turno
                        Spacer(Modifier.width(12.dp))
                        ToolChip(
                            "Borrar", MaterialTheme.colorScheme.errorContainer, ui.tool == Tool.Clear,
                            outline = MaterialTheme.colorScheme.error,
                        ) { vm.pickTool(Tool.Clear) }
                    }
                    1 -> {
                        // primero el turno (Mañana, Tarde, Noche) y al tocarlo sus asignaciones; Tarde es siempre REL
                        val current = (ui.tool as? Tool.TaskTool)?.code?.let { c -> ShifterState.TASK_GROUPS.firstOrNull { c in it.third }?.second }
                        val group = taskGroup ?: current
                        if (group == null) {
                            ToolChip("Jefe ▲", null, ui.tool == Tool.Lead) { vm.pickTool(Tool.Lead) }
                            listOf("mañana" to "Mañana", "tarde" to "Tarde", "noche" to "Noche").forEach { (g, label) ->
                                val color = data.shifts.firstOrNull { it.group == g && !it.isOff }?.color?.toColor()
                                ToolChip(label, color, false) {
                                    // Tarde solo tiene REL; en Noche queda elegida la J y en Mañana la A
                                    if (g == "tarde") {
                                        vm.pickTool(Tool.TaskTool("REL"))
                                    } else {
                                        taskGroup = g
                                        val primera = if (g == "noche") "J"
                                        else ShifterState.TASK_GROUPS.firstOrNull { it.second == g }?.third?.firstOrNull()
                                        primera?.let { vm.pickTool(Tool.TaskTool(it)) }
                                    }
                                }
                            }
                        } else {
                            ToolChip("‹", null, false) { taskGroup = null; vm.pickTool(null) }
                            val color = data.shifts.firstOrNull { it.group == group && !it.isOff }?.color?.toColor()
                            val picked = (ui.tool as? Tool.TaskTool)?.code
                            // al tocar CD, H o F aparecen al lado sus variantes (CE, HD, G/FG) y la barra se mueve hasta ellas
                            val shown = ShifterState.TASK_GROUPS.filter { it.second == group }.flatMap { it.third }.flatMap { code ->
                                val extra = ShifterState.TASK_EXPAND[code].orEmpty()
                                if (picked == code || picked in extra) listOf(code) + extra else listOf(code)
                            }
                            shown.forEach { code ->
                                val isPicked = picked == code
                                Box(if (isPicked) Modifier.onGloballyPositioned { c -> pickedAt = c.positionInParent().x.toInt() } else Modifier) {
                                    ToolChip(code, color, isPicked) { vm.pickTool(Tool.TaskTool(code)) }
                                }
                            }
                        }
                    }
                    3 -> {
                        // los mismos para todos: los bloques que más repite el equipo
                        val patterns = remember(data) { vm.patterns() }
                        patterns.forEach { pat ->
                            val color = data.shifts.firstOrNull { it.abbr.uppercase() == pat.codes.first() }?.color?.toColor()
                            ToolChip(pat.label, color, ui.tool == Tool.PatternTool(pat.codes)) { vm.pickTool(Tool.PatternTool(pat.codes)) }
                        }
                    }
                    else -> {
                        ActionChip("Crear cambio", ui.tool == Tool.Swap, Modifier.weight(1f)) { vm.pickTool(Tool.Swap) }
                        ActionChip("Rellenar mes", false, Modifier.weight(1f)) {
                            // un hueco grande casi nunca son Libres de verdad: se pregunta qué pasó
                            val vacios = person?.let { huecoLargo(data, it.id, ui.month) }.orEmpty()
                            if (vacios.size > 10) huecoTxt = vacios.joinToString(",") else confirm = "fill"
                        }
                        ActionChip("Borrar mes", false, Modifier.weight(1f), danger = true) { confirm = "clear" }
                    }
                }
            }
        }
    }

    confirm?.let { what ->
        ConfirmDialog(
            title = if (what == "fill") "Rellenar mes" else "Borrar mes",
            text = if (what == "fill") "Los días vacíos de ${person?.display} se ponen en Libre y el día siguiente a cada Noche en Descanso."
            else "Se borran todas las asignaciones de ${person?.display} en ${monthName(ui.month.month).lowercase()}. No se puede deshacer.",
            confirmText = if (what == "fill") "Rellenar" else "Borrar",
            danger = what == "clear",
            onConfirm = { if (what == "fill") vm.fillMonth() else vm.clearMonth(); confirm = null },
            onDismiss = { confirm = null },
        )
    }

    // --- el hueco grande: qué pasó esos días ---
    huecoTxt?.let { txt ->
        val vacios = txt.split(",").mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }
        val todoElMes = vacios.size == ui.month.lengthOfMonth()
        AlertDialog(
            onDismissRequest = { huecoTxt = null },
            title = { Text("¿Qué pasó esos ${vacios.size} días?") },
            text = {
                // con el móvil acostado no caben las cinco: la lista se desplaza
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "${person?.display ?: ""} tiene ${vacios.size} días seguidos sin turno en ${monthName(ui.month.month).lowercase()}" +
                            if (todoElMes) " (el mes entero)." else ", del ${vacios.first().dayOfMonth} al ${vacios.last().dayOfMonth}.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                    HUECOS.forEach { (grupo, texto) ->
                        val s = data.shifts.firstOrNull { it.group == grupo }
                        if (s != null) OutlinedButton(
                            onClick = {
                                if (grupo == "vacacion") {
                                    vacDesde = vacios.first().toString()
                                } else {
                                    person?.let { p -> vm.paintDays(p.id, vacios, s.id, "$texto puesto en ${vacios.size} días") }
                                    vm.fillMonth()
                                }
                                huecoTxt = null
                            },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        ) { Text(if (grupo == "vacacion") "$texto (21 días)" else texto) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { huecoTxt = null; confirm = "fill" }) { Text("Nada: rellenar normal") } },
            dismissButton = { TextButton(onClick = { huecoTxt = null }) { Text("Cancelar") } },
        )
    }

    // --- la vacación: desde qué día, y se ponen 21 días seguidos ---
    vacDesde?.let { iso ->
        val d0 = runCatching { LocalDate.parse(iso) }.getOrNull()
        val vac = data.shifts.firstOrNull { it.group == "vacacion" }
        AlertDialog(
            onDismissRequest = { vacDesde = null },
            title = { Text("Vacación de 21 días") },
            text = {
                Column {
                    Text("¿Desde qué día empieza? Se ponen 21 días seguidos; lo que ya esté pintado con un turno se respeta.",
                        style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(10.dp))
                    FechaCampo("Desde", iso) { vacDesde = it }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = d0 != null && vac != null && person != null,
                    onClick = {
                        val p = person
                        if (d0 != null && vac != null && p != null) {
                            // los 21 días, saltándose lo que ya tiene turno (un Libre o un Descanso sí se tapa)
                            val dias = (0 until 21).map { d0.plusDays(it.toLong()) }.filter { d ->
                                val rows = data.of(p.id, d.toString())
                                rows.isEmpty() || rows.all { data.shift(it.shiftId)?.group in setOf("libre", "descanso", "asueto") }
                            }
                            vm.paintDays(p.id, dias, vac.id, "Vacación de ${dias.size} días")
                            vm.fillMonth()
                        }
                        vacDesde = null
                    },
                ) { Text("Poner 21 días") }
            },
            dismissButton = { TextButton(onClick = { vacDesde = null }) { Text("Cancelar") } },
        )
    }
}

/**
 * La racha más larga de días sin turno de verdad de ese mes: los vacíos y también los Libres y
 * Descansos, que son relleno. Un mes normal nunca encadena más de tres, así que una racha larga es
 * que esa persona no estuvo: una vacación, un permiso, una promoción…
 */
private fun huecoLargo(data: ShifterState, personId: Int, mes: YearMonth): List<LocalDate> {
    // el asueto suelto también es relleno: si no trabajó el mes, ese día tampoco estuvo
    val relleno = setOf("libre", "descanso", "asueto")
    var mejor = emptyList<LocalDate>()
    var actual = mutableListOf<LocalDate>()
    for (d in 1..mes.lengthOfMonth()) {
        val day = mes.atDay(d)
        val rows = data.of(personId, day.toString())
        if (rows.isEmpty() || rows.all { data.shift(it.shiftId)?.group in relleno }) {
            actual += day
        } else {
            if (actual.size > mejor.size) mejor = actual.toList()
            actual = mutableListOf()
        }
    }
    return if (actual.size > mejor.size) actual.toList() else mejor
}

/** Lo que suele haber detrás de un hueco grande en el mes. */
private val HUECOS = listOf(
    "vacacion" to "Vacación",
    "promocion" to "Promoción",
    "notrabajado" to "No trabajado",
    "incapacidad" to "Incapacidad",
    "permiso" to "Permiso",
)

@Composable
private fun ToolChip(label: String, color: Color?, selected: Boolean, outline: Color? = null, onClick: () -> Unit) {
    val bg = color ?: MaterialTheme.colorScheme.surfaceContainer
    val fg = if (color != null) contrastOn(color) else (outline ?: MaterialTheme.colorScheme.onSurface)
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.onSurface else (outline ?: Color.Transparent)),
        modifier = Modifier.height(52.dp).padding(top = if (selected) 0.dp else 6.dp),
    ) {
        Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(label, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        }
    }
}

@Composable
private fun ActionChip(label: String, selected: Boolean, modifier: Modifier = Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val c = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) c.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected || danger) c else MaterialTheme.colorScheme.outline),
        // el mismo alto que ToolChip: así la barra no da un salto al cambiar de pestaña
        modifier = modifier.height(52.dp),
    ) {
        Box(Modifier.padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                fontWeight = FontWeight.SemiBold,
                color = if (danger) c else MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                lineHeight = 16.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirmText: String, danger: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Panel "Cambio de turno": tus turnos ↔ los de otra persona, con búsqueda de sugerencias. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwapPanel(ui: UiState, data: ShifterState, vm: MainViewModel) {
    val sw = ui.swap ?: return
    var pickB by rememberSaveable { mutableStateOf(false) }
    val person = ui.person ?: return
    // Atás en «Cambio de turno»: deshace el último paso y al final suelta el modo cambio
    // (este panel no lo atrapaba nadie, así que el botón cerraba la app)
    BackHandler {
        when {
            pickB -> pickB = false
            sw.suggestions != null -> vm.swapSet { it.copy(suggestions = null) }
            sw.theirs.isNotEmpty() -> vm.swapSet { it.copy(theirs = emptyList()) }
            sw.personB != null -> vm.swapSet { it.copy(personB = null, theirs = emptyList(), suggestions = null) }
            sw.dayShifts.isNotEmpty() -> vm.swapSet { it.copy(dayShifts = emptyMap()) }
            sw.newShiftId != null -> vm.swapSet { it.copy(newShiftId = null) }
            sw.mine.isNotEmpty() -> vm.swapSet { it.copy(mine = emptyList(), suggestions = null) }
            else -> vm.pickTool(null)
        }
    }
    Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cambio de turno", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.pickTool(null) }) { Text("Cancelar") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(sw.past, { v -> vm.swapSet { it.copy(past = v) } })
            Text("Modo pasado", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(12.dp))
            Checkbox(sw.noReceiver, { v -> vm.swapSet { it.copy(noReceiver = v, mine = emptyList(), dayShifts = emptyMap(), suggestions = null) } })
            Text("Solo yo", style = MaterialTheme.typography.bodyMedium)
        }
        if (sw.noReceiver) {
            Text(
                "Elige el turno que queda y toca el día. Lo que sume o reste va al saldo.",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                data.pickerShifts.filter { it.group in setOf("mañana", "tarde", "noche", "libre", "descanso") }.forEach { s ->
                    val on = sw.newShiftId == s.id
                    val bg = s.color.toColor()
                    Surface(
                        onClick = { vm.swapSet { it.copy(newShiftId = s.id) } },
                        shape = RoundedCornerShape(10.dp),
                        color = if (on) bg else bg.copy(alpha = 0.18f),
                        border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.onSurface else bg),
                    ) { Text(s.abbr, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontWeight = FontWeight.Bold, color = if (on) contrastOn(bg) else MaterialTheme.colorScheme.onSurface) }
                }
            }
            Text(
                "Días: " + sw.dayShifts.toSortedMap().entries.joinToString { (d, sid) -> "${LocalDate.parse(d).dayOfMonth} ${data.shift(sid)?.abbr ?: "?"}" }.ifEmpty { "—" },
                Modifier.padding(vertical = 6.dp),
            )
            if (sw.dayShifts.isNotEmpty()) {
                val delta = data.ownAdjustDelta(person.id, sw.dayShifts)
                val palette = LocalPalette.current
                Text(
                    if (delta == 0) "Saldo: 0 h (mismas horas)" else "Saldo: ${fmtSaldo(delta)} · ${person.display} ${saldoPhrase(delta)}",
                    color = when { delta > 0 -> palette.ok; delta < 0 -> palette.danger; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                    fontWeight = FontWeight.Bold,
                )
            }
            ReasonField(sw.reason) { r -> vm.swapSet { it.copy(reason = r) } }
            Button(onClick = { vm.swapPropose() }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp), enabled = sw.dayShifts.isNotEmpty()) {
                Text("Registrar ajuste")
            }
            return@Column
        }
        Text("1. Toca tus turnos en el calendario", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Pills(sw.mine.mapNotNull { a -> data.shift(a.shiftId)?.let { SwapItem(a.date, it.abbr, it.color, it.name) } })
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Text("2. Con: ", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val b = sw.personB?.let(data::person)
            OutlinedButton(onClick = { pickB = true }) { Text(b?.display ?: "Cualquiera") }
            if (b != null) TextButton(onClick = { vm.swapSet { it.copy(personB = null, theirs = emptyList()) } }) { Text("Quitar") }
            Spacer(Modifier.weight(1f))
            Button(onClick = vm::swapSearch, enabled = sw.mine.isNotEmpty() && !sw.searching) { Text("Buscar cambios") }
        }
        // turnos de la otra persona (±15 días) para elegir a mano. Sin turnos míos tocados no hay
        // ventana que mirar: la lista salía vacía y near.min() cerraba la app al elegir a alguien
        sw.personB?.takeIf { sw.mine.isNotEmpty() }?.let { b ->
            val near = sw.mine.flatMap { a -> (-15..15).map { LocalDate.parse(a.date).plusDays(it.toLong()).toString() } }.toSet()
            // solo turnos de verdad, y nada de los días en los que no está (permiso, incapacidad, vacación)
            val fuera = data.awayDates(b, near.min(), near.max())
            val theirs = data.assignments.filter {
                it.personId == b && it.date in near && it.date !in fuera && data.shift(it.shiftId)?.group in dev.shifter.mobile.SWAPPABLE
            }
                .sortedBy { it.date }
            if (theirs.isNotEmpty()) {
                Text("Sus turnos cercanos (toca para elegir):", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    theirs.forEach { a ->
                        val s = data.shift(a.shiftId)!!
                        val on = a.id in sw.theirs
                        val bg = s.color.toColor()
                        Surface(
                            onClick = { vm.swapSet { d -> d.copy(theirs = if (on) d.theirs - a.id else d.theirs + a.id) } },
                            shape = RoundedCornerShape(8.dp),
                            color = if (on) bg else bg.copy(alpha = 0.18f),
                            border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.onSurface else bg),
                        ) {
                            Text("${s.abbr} ${LocalDate.parse(a.date).dayOfMonth}", Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                fontWeight = FontWeight.Bold, color = if (on) contrastOn(bg) else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                if (sw.theirs.isNotEmpty()) {
                    Button(onClick = { vm.swapPropose() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Proponer cambio") }
                }
            }
        }
        ReasonField(sw.reason) { r -> vm.swapSet { it.copy(reason = r) } }
        if (sw.searching) Row(Modifier.padding(12.dp)) { CircularProgressIndicator() }
        sw.suggestions?.forEach { sug ->
            val p = data.person(sug.personId) ?: return@forEach
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                Avatar(p, 22)
                Spacer(Modifier.width(8.dp))
                Text(p.display, style = MaterialTheme.typography.titleSmall)
            }
            sug.combos.forEach { c ->
                Surface(
                    onClick = { vm.swapPropose(sug.personId, c.ids, c.option) },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                ) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Pills(c.items)
                            val extra = listOfNotNull("%.0f h".format(c.hours), c.note.ifEmpty { null }, "⚠ 24 h seguidas".takeIf { c.warn24 })
                            Text(extra.joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        }
                        Text("Proponer", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
    if (pickB) {
        PersonSheet(data, person.id, ui.recents, multi = false, selected = emptySet(),
            onPick = { id -> vm.swapSet { it.copy(personB = id, theirs = emptyList(), suggestions = null) }; pickB = false },
            onClear = {}, onDismiss = { pickB = false }, title = "Cambiar con…")
    }
}

@Composable
private fun ReasonField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.take(300)) },
        label = { Text("Justificación (sale en Cambios)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Pills(items: List<SwapItem>) {
    if (items.isEmpty()) {
        Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach {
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

/** Editar o crear una asignación de cualquier persona (popover del día en la web). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssignmentDialog(
    data: ShifterState,
    date: LocalDate,
    existing: dev.shifter.mobile.Assignment?,
    vm: MainViewModel,
    onDismiss: () -> Unit,
) {
    var personId by rememberSaveable { mutableStateOf(existing?.personId) }
    var shiftId by rememberSaveable { mutableStateOf(existing?.shiftId ?: data.pickerShifts.firstOrNull()?.id) }
    var task by rememberSaveable { mutableStateOf(existing?.task.orEmpty()) }
    var start by rememberSaveable { mutableStateOf(existing?.customStart.orEmpty()) }
    var end by rememberSaveable { mutableStateOf(existing?.customEnd.orEmpty()) }
    var lead by rememberSaveable { mutableStateOf(existing?.isLead ?: false) }
    var pick by rememberSaveable { mutableStateOf(false) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    val timeOk = { t: String -> t.isEmpty() || Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$").matches(t) }
    val shift = shiftId?.let(data::shift)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Añadir al ${date.dayOfMonth}/${date.monthValue}" else "Editar asignación") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val p = personId?.let(data::person)
                if (existing == null) {
                    OutlinedButton(onClick = { pick = true }, modifier = Modifier.fillMaxWidth()) { Text(p?.display ?: "Elegir persona") }
                } else if (p != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Avatar(p, 24); Spacer(Modifier.width(8.dp)); Text(p.display, fontWeight = FontWeight.Bold) }
                }
                Text("Turno", Modifier.padding(top = 12.dp, bottom = 6.dp), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    data.pickerShifts.forEach { s ->
                        val on = shiftId == s.id
                        val bg = s.color.toColor()
                        Surface(
                            onClick = { shiftId = s.id },
                            shape = RoundedCornerShape(10.dp),
                            color = if (on) bg else bg.copy(alpha = 0.18f),
                            border = BorderStroke(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.onSurface else bg),
                        ) { Text(s.abbr, Modifier.padding(horizontal = 10.dp, vertical = 6.dp), fontWeight = FontWeight.Bold, color = if (on) contrastOn(bg) else MaterialTheme.colorScheme.onSurface) }
                    }
                }
                OutlinedTextField(task, { task = it.uppercase().take(6) }, label = { Text("Asignación (A, B, REL…)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedTextField(start, { start = it.take(5) }, label = { Text("Inicio") }, placeholder = { Text(shift?.start ?: "HH:MM") },
                        singleLine = true, isError = !timeOk(start), modifier = Modifier.weight(1f))
                    OutlinedTextField(end, { end = it.take(5) }, label = { Text("Fin") }, placeholder = { Text(shift?.end ?: "HH:MM") },
                        singleLine = true, isError = !timeOk(end), modifier = Modifier.weight(1f))
                }
                Text("Vacío = horario del turno", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (existing != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Checkbox(lead, { lead = it })
                        Text("Jefe de turno ▲")
                    }
                    TextButton(onClick = { askDelete = true }) { Text("Eliminar asignación", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = personId != null && shiftId != null && timeOk(start) && timeOk(end),
                onClick = {
                    val s = shiftId!!
                    if (existing == null) vm.addAssignment(personId!!, date, s, task.trim(), start.ifEmpty { null }, end.ifEmpty { null })
                    else vm.updateAssignment(existing.id, s, task.trim(), start.ifEmpty { null }, end.ifEmpty { null }, lead)
                    onDismiss()
                },
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
    if (pick) {
        PersonSheet(data, null, emptyList(), multi = false, selected = emptySet(),
            onPick = { personId = it; pick = false }, onClear = {}, onDismiss = { pick = false }, title = "¿Quién?")
    }
    if (askDelete && existing != null) {
        ConfirmDialog("Eliminar", "Se elimina esta asignación del día.", "Eliminar", danger = true,
            onConfirm = { vm.deleteAssignment(existing.id); askDelete = false; onDismiss() }, onDismiss = { askDelete = false })
    }
}
