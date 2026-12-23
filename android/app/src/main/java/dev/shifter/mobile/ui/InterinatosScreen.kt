package dev.shifter.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import dev.shifter.mobile.Finance
import dev.shifter.mobile.Interinatos
import dev.shifter.mobile.Interinatos.Interinato
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.UiState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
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
    // la persona es la misma de Mes y Resumen: se elige con la misma barra y queda elegida en toda la app
    val person = ui.person ?: data.people.firstOrNull()
    val personId = person?.id ?: 0
    var pickPerson by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<Int, Interinato>?>(null) } // índice (-1 = nuevo) y datos
    var borrar by remember { mutableStateOf(-1) }
    var tab by rememberSaveable { mutableStateOf(0) } // 0 los suyos, 1 sugerencias, 2 equipo
    var filtro by rememberSaveable { mutableStateOf(0) } // equipo: 0 todos, 1 sin plaza, 2 internos
    var orden by rememberSaveable { mutableStateOf(0) }  // 0 plaza, 1 ritmo, 2 días, 3 nombre, 4 entrada, 5 ganancias
    var anio by rememberSaveable { mutableStateOf<Int?>(LocalDate.now().year) }

    val hoy = LocalDate.now().toString()
    val anios = remember(data) { Interinatos.years(data, data.settings) }
    // el año elegido, o todos: así una pantalla con veinte periodos y diez personas no se hace larga
    val year = anio?.takeIf { it in anios }
    val desde = Interinatos.yearStart(year)
    val hasta = Interinatos.yearEnd(year)
    val enRango = { a: String, b: String -> a <= hasta && (b.ifEmpty { "9999-12-31" }) >= desde }

    val list = Interinatos.of(data.settings, personId)
    val visibles = list.withIndex().filter { (_, i) -> enRango(i.start, Interinatos.endOr(i, hoy)) }
    // lo ya guardado no se vuelve a proponer, y a quien tiene vacaciones no se le propone nada:
    // un interino no tiene vacaciones, así que se asume que es de planilla
    val libres = Interinatos.freeRuns(data, personId, list).filter { (a, b) -> enRango(a, b) }
    val conVacacion = libres.filter { (a, b) -> Interinatos.hasVacation(data, personId, a, b) }
    val proponer = libres - conVacacion.toSet()
    // se cuenta hasta donde llega lo registrado (si hay interinatos apuntados para más adelante,
    // mirar ese año tiene que enseñarlos), nunca más allá del año que se está viendo
    val tope = minOf(hasta, Interinatos.horizonte(data.settings, hoy))
    val tabla = remember(data, desde, tope) {
        Interinatos.ranking(data, data.settings, tope, desde)
    }
    val puesto = tabla.indexOfFirst { it.personId == personId }
    val resumen = Interinatos.summary(data, data.settings, personId, desde, hasta, hoy)
    val avisos = Interinatos.issues(data, personId, list, hoy)
        .mapNotNull { a -> recortar(a, desde, hasta) }
    val vigente = list.firstOrNull { Interinatos.covers(it, hoy) }
    val siguiente = list.firstOrNull { it.start > hoy }

    fun guardar(nueva: List<Interinato>) =
        vm.saveSettings(mapOf("interinatos" to Interinatos.with(data.settings, personId, nueva.sortedBy { it.start })))

    fun nuevo() {
        val primero = Interinatos.paintedDates(data, personId).firstOrNull().orEmpty()
        editing = -1 to Interinato(start = list.lastOrNull()?.end?.let(Interinatos::dayAfter) ?: primero, end = "")
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        // la misma barra de Mes y Resumen: se elige el recurso aquí y queda elegido en toda la app
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (person != null) PersonButton(person, { pickPerson = true }, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            Text(
                "BETA", Modifier.padding(start = 8.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
        if (puesto >= 0) {
            val fila = tabla[puesto]
            Text(
                "Interinatos · ${puesto + 1}.º de ${tabla.size} · ${if (fila.internal) "recurso interno" else "${fila.days} días"}",
                Modifier.padding(start = 20.dp, top = 2.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // tres apartados, como el Resumen: así no hay que bajar hasta el final para añadir uno
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
            listOf("Los suyos" to visibles.size, "Sugerencias" to proponer.size, "Equipo" to tabla.size)
                .forEachIndexed { k, (texto, n) ->
                    SegmentedButton(
                        selected = tab == k, onClick = { tab = k }, icon = {},
                        shape = SegmentedButtonDefaults.itemShape(k, 3),
                    ) { Text(if (n > 0) "$texto ($n)" else texto, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelMedium) }
                }
        }
        // y el año: solo lo de ese año, o todo junto
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(selected = year == null, onClick = { anio = null }, label = { Text("Todo") })
            anios.forEach { y ->
                FilterChip(selected = year == y, onClick = { anio = y }, label = { Text(y.toString()) })
            }
        }

        when (tab) {
            0 -> {
                // dónde está hoy: con contrato (y cuánto le queda) o sin él
                InterCard(MaterialTheme.colorScheme.secondaryContainer) {
                    when {
                        vigente != null && vigente.end.isEmpty() -> {
                            Text(Interinatos.TIPOS.firstOrNull { it.first == vigente.kind }?.second ?: "Contrato",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            Text("Recurso interno", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("Desde el ${Interinatos.fmtDate(vigente.start)}, sin fecha de fin",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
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
                            Text("El último terminó el ${Interinatos.fmtDate(list.maxOf { it.end })}",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        else -> {
                            Text("Todavía ningún interinato", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("Añade uno aquí abajo o mira las sugerencias",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                    }
                }
                // el botón va arriba: con veinte periodos no hay que bajar hasta el final
                Button(
                    onClick = { nuevo() }, enabled = ui.canEdit,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                ) { Text("Añadir interinato") }

                if (resumen.periodos > 0 || resumen.pintados > 0) {
                    InterCard(MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Text(if (year == null) "Todo" else year.toString(),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Dato("${resumen.dias}", "días", Modifier.weight(1f))
                            Dato("${resumen.periodos}", if (resumen.periodos == 1) "periodo" else "periodos", Modifier.weight(1f))
                            Dato("${resumen.pintados}", "pintados", Modifier.weight(1f))
                            Dato("${resumen.sinRegistrar}", "sin registrar", Modifier.weight(1f))
                        }
                        // sus números: cuántos interinatos, cuánto duran y cuál fue el más largo
                        val mios = remember(data, personId, desde, hasta) {
                            Interinatos.numeros(visibles.map { (_, i) -> personId to i }, hoy)
                        }
                        if (mios.cuantos > 0) {
                            Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                                Dato("${mios.cuantos}", if (mios.cuantos == 1) "interinato" else "interinatos", Modifier.weight(1f))
                                Dato("${mios.media}", "días de media", Modifier.weight(1f))
                                Dato("${mios.masLargo?.let { Interinatos.length(it.second, hoy) } ?: 0}", "el más largo", Modifier.weight(1f))
                            }
                            mios.masLargo?.let { (_, i) ->
                                Nota("El más largo fue del ${Interinatos.fmtDate(i.start)} al ${Interinatos.fmtDate(Interinatos.endOr(i, hoy))} (${Interinatos.duration(i.start, i.end)}).")
                            }
                        }
                        if (resumen.motivos.isNotEmpty()) {
                            Nota(resumen.motivos.joinToString(" · ") { (r, n) ->
                                "${Interinatos.MOTIVOS.firstOrNull { it.first == r }?.second?.lowercase() ?: "sin decir"} $n"
                            })
                        }
                        Nota("«Pintados», los días de contrato del calendario; «sin registrar», los que no caen en ninguno.")
                    }
                }

                visibles.forEach { (k, i) ->
                    InterCard(MaterialTheme.colorScheme.surfaceContainer) {
                        InterinatoRow(i, data, hoy, onEdit = { editing = k to i }, onDelete = { borrar = k }, puedeEditar = ui.canEdit)
                    }
                }
                if (visibles.isEmpty() && list.isNotEmpty()) {
                    Nota("No hay ninguno en ${year ?: "esas fechas"}. Toca «Todo» para verlos todos.", 16.dp)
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
                Nota("Solo guarda de cuándo a cuándo estuviste contratada o contratado. No toca el calendario ni Finanzas.", 16.dp)
            }

            1 -> {
                if (proponer.isEmpty() && conVacacion.isEmpty()) {
                    Nota("Nada que proponer: todos los días pintados de ${if (year == null) "siempre" else year.toString()} ya están registrados.", 16.dp)
                }
                if (proponer.isNotEmpty()) {
                    InterCard(MaterialTheme.colorScheme.surfaceContainer) {
                        proponer.forEachIndexed { k, (s, e) ->
                            if (k > 0) HorizontalDivider(Modifier.padding(vertical = 2.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.weight(1f)) {
                                    Text("${Interinatos.fmtDate(s)} → ${Interinatos.fmtDate(e)}", style = MaterialTheme.typography.bodyMedium)
                                    Text(Interinatos.duration(s, e), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { editing = -1 to Interinatos.guess(data, personId, s, e) }, enabled = ui.canEdit) { Text("Usar") }
                            }
                        }
                        Nota("Cada racha de días pintados seguidos es un interinato posible. Los «No trabajado» la cortan.", 0.dp)
                    }
                }
                if (conVacacion.isNotEmpty()) {
                    Nota(
                        "Sin proponer, por llevar vacaciones: " +
                            conVacacion.joinToString(", ") { (a, b) -> "${Interinatos.fmtDate(a)} → ${Interinatos.fmtDate(b)}" } + ".",
                        16.dp,
                    )
                }
                Button(
                    onClick = { nuevo() }, enabled = ui.canEdit,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                ) { Text("Añadir a mano") }
                // ya tiene plaza pero no se sabe desde cuándo: se marca a mano, con su prioridad
                val marcados = Interinatos.internos(data.settings)
                val marcado = marcados[personId]
                val contrato = list.filter { it.kind == "contrato" }.minByOrNull { it.start }
                InterCard(MaterialTheme.colorScheme.surfaceContainerHigh) {
                    if (contrato != null) {
                        // sí se sabe el día: el contrato lo dice y no hace falta marcarlo a mano
                        Text("Ya tiene plaza", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Recurso interno desde el ${Interinatos.fmtDate(contrato.start)}. Los días de antes le siguen contando.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (marcado != null) {
                            Nota("También está marcado a mano, y con la fecha ya no hace falta.", 0.dp)
                            TextButton(
                                onClick = { vm.saveSettings(mapOf("interinos_internos" to Interinatos.withInterno(data.settings, personId, false))) },
                                enabled = ui.canEdit,
                            ) { Text("Quitar la marca a mano") }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Ya es recurso interno", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Cuando no se sabe la fecha de la plaza. No le quita días: solo le da la prioridad.",
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = marcado != null, enabled = ui.canEdit,
                                onCheckedChange = { on -> vm.saveSettings(mapOf("interinos_internos" to Interinatos.withInterno(data.settings, personId, on, marcado ?: 0))) },
                            )
                        }
                        // y para el caso contrario: se sabe el mes en que tomó la plaza
                        TextButton(
                            onClick = { editing = -1 to Interinato(start = hoy, end = "", kind = "contrato", reason = "contrato") },
                            enabled = ui.canEdit,
                        ) { Text("Sé desde cuándo") }
                        Nota("Se guarda como contrato: desde ese día es interno y dejó de ser interino.", 0.dp)
                        if (marcado != null) {
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Prioridad", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                                IconButton(onClick = { vm.saveSettings(mapOf("interinos_internos" to Interinatos.withInterno(data.settings, personId, true, (marcado - 1).coerceAtLeast(0)))) },
                                    enabled = ui.canEdit && marcado > 0) { Text("−") }
                                Text(if (marcado > 0) "$marcado.º" else "sin número", Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleSmall)
                                IconButton(onClick = { vm.saveSettings(mapOf("interinos_internos" to Interinatos.withInterno(data.settings, personId, true, marcado + 1))) },
                                    enabled = ui.canEdit) { Text("+") }
                            }
                            Nota("1 es el primero en la fila para la plaza. Sin número va detrás de los que sí lo tienen.", 0.dp)
                        }
                    }
                }
            }

            else -> {
                if (tabla.isEmpty()) {
                    Nota("Todavía nadie tiene interinatos en ${if (year == null) "el historial" else year.toString()}.", 16.dp)
                } else {
                    val numeros = remember(data, desde, hasta) {
                        Interinatos.numeros(Interinatos.all(data, data.settings, desde, hasta, hoy), hoy)
                    }
                    InterCard(MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Row(Modifier.fillMaxWidth()) {
                            Dato("${tabla.size}", "personas", Modifier.weight(1f))
                            Dato("${tabla.count { it.internal }}", "internos", Modifier.weight(1f))
                            Dato("${tabla.sumOf { it.days }}", "días", Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth()) {
                            Dato("${numeros.cuantos}", "interinatos", Modifier.weight(1f))
                            Dato("${numeros.media}", "días de media", Modifier.weight(1f))
                            Dato("${numeros.masLargo?.let { Interinatos.length(it.second, hoy) } ?: 0}", "el más largo", Modifier.weight(1f))
                        }
                        numeros.masLargo?.let { (pid, i) ->
                            val quien = data.people.firstOrNull { it.id == pid }?.display ?: "?"
                            Nota(
                                "El más largo: $quien, ${Interinatos.duration(i.start, i.end)} (del ${Interinatos.fmtDate(i.start)} al ${Interinatos.fmtDate(Interinatos.endOr(i, hoy))})." +
                                    (numeros.masCorto?.let { (pid2, c) ->
                                        " El más corto: ${data.people.firstOrNull { it.id == pid2 }?.display ?: "?"}, ${Interinatos.length(c, hoy)} días."
                                    } ?: ""),
                                0.dp,
                            )
                        }
                    }
                    EquidadInterinatos(data, tope, desde) { vm.setPerson(it); tab = 0 }
                    // quiénes se ven y en qué orden
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("Todos", "Sin plaza", "Internos").forEachIndexed { k, texto ->
                            FilterChip(selected = filtro == k, onClick = { filtro = k }, label = { Text(texto) })
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("Orden", Modifier.padding(end = 2.dp, top = 8.dp), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf("Plaza", "Ritmo", "Días", "Nombre", "Entrada", "Ganancias").forEachIndexed { k, texto ->
                            FilterChip(selected = orden == k, onClick = { orden = k }, label = { Text(texto) })
                        }
                    }
                    val filtrada = tabla
                        .filter { when (filtro) { 1 -> !it.internal; 2 -> it.internal; else -> true } }
                        .let { l ->
                            when (orden) {
                                1 -> l.sortedByDescending { it.rate }
                                2 -> l.sortedByDescending { it.days }
                                3 -> l.sortedBy { f -> data.people.firstOrNull { it.id == f.personId }?.display?.lowercase().orEmpty() }
                                4 -> l.sortedBy { it.since.ifEmpty { "9999-12-31" } }
                                5 -> l.sortedByDescending { it.pago }
                                else -> l
                            }
                        }
                    InterCard(MaterialTheme.colorScheme.surfaceContainer) {
                        if (filtrada.isEmpty()) Nota("Nadie con ese filtro.", 0.dp)
                        filtrada.forEachIndexed { k, fila ->
                            if (k > 0) HorizontalDivider(Modifier.padding(vertical = 2.dp))
                            val p = data.people.firstOrNull { it.id == fila.personId }
                            Row(Modifier.fillMaxWidth().clickable { vm.setPerson(fila.personId); tab = 0 }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("${k + 1}.", Modifier.width(26.dp), style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f)) {
                                    Text(p?.display ?: "?", fontWeight = if (fila.personId == personId) FontWeight.Bold else FontWeight.Normal)
                                    Text(
                                        when {
                                            fila.internal && fila.since.isEmpty() ->
                                                "Recurso interno" + if (fila.orden > 0) " · prioridad ${fila.orden}" else " · sin fecha"
                                            // con contrato se sabe el día de la plaza y se dice seguido
                                            fila.plaza.isNotEmpty() -> "Recurso interno desde el ${Interinatos.fmtDate(fila.plaza)}"
                                            // marcado a mano: el punto separa las dos cosas, que esa fecha es la de su
                                            // entrada (su primer día pintado), no la de su plaza, que no se sabe
                                            fila.internal -> "Recurso interno. Desde el ${Interinatos.fmtDate(fila.since)}" +
                                                if (fila.orden > 0) " · prioridad ${fila.orden}" else ""
                                            else -> "Desde el ${Interinatos.fmtDate(fila.since)}"
                                        },
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    // ordenando por ganancias se enseña lo cobrado, que es por lo que se ordena
                                    if (orden == 5) Finance.money(fila.pago)
                                    else if (fila.days > 0) "${fila.days} días" else "—",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (fila.internal) FontWeight.Normal else FontWeight.SemiBold,
                                )
                            }
                        }
                        Nota(
                            (if (orden == 5) {
                                (if (year == null) "Lo cobrado por esos interinatos hasta hoy. " else "Lo cobrado en $year. ") +
                                    "Sale de Finanzas: los ingresos de cada mes por la parte que cubre el interinato. "
                            } else if (year == null) "Días hasta hoy. " else "Días en $year. ") +
                                "Los internos van primero. Con punto, el marcado a mano: esa fecha es su entrada, no su plaza.",
                            0.dp,
                        )
                    }
                }
            }
        }
    }

    if (pickPerson) {
        PersonSheet(data, personId, ui.recents, multi = false, selected = emptySet(),
            onPick = { vm.setPerson(it); pickPerson = false }, onClear = {}, onDismiss = { pickPerson = false })
    }
    if (borrar >= 0) {
        val i = list.getOrNull(borrar)
        ConfirmDialog(
            "Quitar interinato",
            if (i == null) "" else if (i.end.isEmpty()) "Desde el ${Interinatos.fmtDate(i.start)}"
            else "${Interinatos.fmtDate(i.start)} → ${Interinatos.fmtDate(i.end)}",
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

/** Un aviso recortado al año que se está viendo (si no queda nada dentro, se calla). */
private fun recortar(a: Interinatos.Issue, desde: String, hasta: String): Interinatos.Issue? = when (a) {
    is Interinatos.Issue.Falta -> a.days.filter { it in desde..hasta }.takeIf { it.isNotEmpty() }?.let { a.copy(days = it) }
    is Interinatos.Issue.NoTrabajado -> a.days.filter { it in desde..hasta }.takeIf { it.isNotEmpty() }?.let { a.copy(days = it) }
    is Interinatos.Issue.Fuera -> a.days.filter { it in desde..hasta }.takeIf { it.isNotEmpty() }?.let { a.copy(days = it) }
    is Interinatos.Issue.Pisa -> a
}

/** Un número grande con su palabra debajo. */
/**
 * Cómo va el reparto de interinatos: los días de cada quien, la media y a quién le tocaría el
 * siguiente. Ojo: los contratos no se parten. Cada uno dura lo que dura y puede alargarse, así que
 * esto no reparte tiempo, solo enseña la cuenta.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EquidadInterinatos(data: ShifterState, hasta: String, desde: String = "", onPerson: ((Int) -> Unit)? = null) {
    val eq = remember(data, desde, hasta) { Interinatos.equidad(data, data.settings, hasta, desde) }
    if (eq.filas.isEmpty()) return
    val max = eq.filas.maxOf { it.rate }.coerceAtLeast(0.1)
    var verCola by remember { mutableStateOf(false) }
    fun n1(v: Double) = String.format(java.util.Locale.getDefault(), "%.1f", v)
    // la cola va por la nota, que mezcla días y dinero; la lista de arriba sigue por ritmo de días
    val cola = eq.filas.filter { !it.internal && it.meses >= 0.33 }.sortedBy { eq.mezcla[it.personId] ?: 0.0 }
    fun dinero(x: Double) = "$" + String.format(java.util.Locale.US, "%,.0f", x)
    val primary = MaterialTheme.colorScheme.primary
    InterCard(MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Equidad de interinatos", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text(
                "${eq.score}/100", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = if (eq.score >= 80) Color(0xFF34D399) else if (eq.score >= 55) Color(0xFFF6A92B) else MaterialTheme.colorScheme.error,
            )
        }
        Text(
            "Ritmo medio: ${n1(eq.media)} días de interinato por mes · la nota mezcla eso con lo cobrado " +
                "(${dinero(eq.mediaPago)} por mes de media) entre ${eq.cuentan} sin plaza" +
                (eq.filas.size - eq.cuentan).let { if (it > 0) " (otros $it no cuentan)" else "" },
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        eq.filas.forEach { fila ->
            val p = data.people.firstOrNull { it.id == fila.personId }
            // quien ya tiene plaza o acaba de entrar se ve, pero en pálido: no entra en la nota
            val cuenta = !fila.internal && fila.meses >= 0.33
            Row(
                Modifier.fillMaxWidth().let { m -> if (onPerson == null) m else m.clickable { onPerson(fila.personId) } }.padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.width(104.dp)) {
                    Text(
                        (p?.display ?: "?") + if (fila.internal) " ·interno" else if (!cuenta) " ·nuevo" else "",
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                    Text(
                        "${fila.days} d en ${n1(fila.meses)} m",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                Box(Modifier.weight(1f).height(12.dp)) {
                    Box(Modifier.fillMaxWidth().fillMaxHeight().clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant))
                    Box(Modifier.fillMaxWidth((fila.rate / max).toFloat().coerceIn(0f, 1f)).fillMaxHeight().clip(MaterialTheme.shapes.small)
                        .background(if (cuenta) primary else primary.copy(alpha = 0.3f)))
                }
                Text(n1(fila.rate), Modifier.width(44.dp).padding(start = 6.dp), style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold)
            }
        }
        // fuera, la pastilla con el primero en su color; dentro, la lista entera
        val primero = cola.firstOrNull()?.let { f -> data.people.firstOrNull { it.id == f.personId } }
        if (primero != null) {
            val c = primero.color.toColor()
            Surface(
                onClick = { verCola = true },
                modifier = Modifier.padding(top = 10.dp),
                shape = RoundedCornerShape(50),
                color = c.copy(alpha = 0.18f),
                border = BorderStroke(1.dp, c),
            ) {
                Row(
                    Modifier.padding(start = 5.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(primero, 26)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text("Le tocaría a ${primero.display}", style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold)
                        Text("Ver la cola de ${cola.size}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Nota(
            "La barra es el ritmo: días de interinato por mes desde el primer interinato de cada quien. " +
                "En «Todo» cuentan además los meses que esperó con «No trabajado», nunca antes de su " +
                "fecha de entrada. La nota y la cola mezclan ese ritmo con lo cobrado; el dinero no " +
                "mueve la barra. En pálido, quien no entra en la nota.",
            0.dp,
        )
    }
    if (verCola) {
        ColaDialog(cola, data, eq.mezcla, n1 = { n1(it) }, onPerson = onPerson) { verCola = false }
    }
}

/** La cola entera: en qué orden les tocarían los siguientes interinatos y con qué ritmo. */
@Composable
private fun ColaDialog(
    cola: List<Interinatos.Rank>,
    data: ShifterState,
    mezcla: Map<Int, Double>,
    n1: (Double) -> String,
    onPerson: ((Int) -> Unit)?,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("A quién le toca") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "Del que va más por detrás al que menos, mezclando días y dinero: el primero es a " +
                        "quien le tocaría el siguiente interinato. El índice es 1 cuando lleva justo lo que toca.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                cola.forEachIndexed { k, fila ->
                    val p = data.people.firstOrNull { it.id == fila.personId } ?: return@forEachIndexed
                    if (k > 0) HorizontalDivider(Modifier.padding(vertical = 2.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .let { m -> if (onPerson == null) m else m.clickable { onPerson(p.id); onDismiss() } }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${k + 1}.", Modifier.width(26.dp), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Avatar(p, 26)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.display, style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (k == 0) FontWeight.SemiBold else FontWeight.Normal)
                            Text(
                                "${fila.days} d · $" + String.format(java.util.Locale.US, "%,.0f", fila.pago) +
                                    " en ${n1(fila.meses)} m · ritmo ${n1(fila.rate)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(n1(mezcla[fila.personId] ?: 0.0), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun Dato(valor: String, texto: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(valor, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text(texto, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, softWrap = false)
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
        Interinatos.covers(i, hoy) -> "ahora"
        i.start > hoy -> "por venir"
        else -> "terminado"
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(tipo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.weight(1f))
        Text(estado, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(
        if (i.end.isEmpty()) "Desde el ${Interinatos.fmtDate(i.start)}"
        else "${Interinatos.fmtDate(i.start)} → ${Interinatos.fmtDate(i.end)}",
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
    )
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
    val abierto = kind == "contrato" // un contrato no termina: la fecha de «hasta» no hace falta
    val ok = fecha.matches(start) && (abierto || (fecha.matches(end) && end >= start))
    // a quién se puede estar cubriendo: quien esté de vacación, permiso, incapacidad o no trabajado
    val ausentes = if (ok && !abierto) Interinatos.coverCandidates(data, personId, start, end, salvo = base.coversId) else emptyList()

    AlertDialog(
        onDismissRequest = onDismiss,
        // un contrato no es un interinato: es la plaza, y el título lo dice
        title = {
            Text(
                if (abierto) (if (editando) "Editar la plaza" else "Nueva plaza")
                else (if (editando) "Editar interinato" else "Nuevo interinato"),
            )
        },
        text = {
            // el alto va antes del scroll: al revés el diálogo se corta y no se puede desplazar
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                FechaCampo("Desde", start) { start = it }
                if (kind == "contrato") {
                    Nota("Sin fecha de fin: desde ese día es recurso interno.")
                } else {
                    Spacer(Modifier.height(8.dp))
                    FechaCampo("Hasta", end) { end = it }
                }
                if (ok) Nota(Interinatos.duration(start, if (abierto) "" else end))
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
                if (ausentes.isNotEmpty()) Nota("Con · quienes faltan esos días.")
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
                    onSave(Interinato(start, if (abierto) "" else end, kind, reason, coversId, coversName.trim(), note.trim()))
                },
            ) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/**
 * Una fecha en tres trozos: el día, el mes por su nombre y el año. Escribir «2026-05-01» a mano
 * era engorroso y fácil de equivocar.
 */
@Composable
internal fun FechaCampo(label: String, iso: String, onChange: (String) -> Unit) {
    val hoy = LocalDate.now()
    val d = runCatching { LocalDate.parse(iso) }.getOrNull()
    var dia by remember(iso) { mutableStateOf(d?.dayOfMonth?.toString() ?: "") }
    var anio by remember(iso) { mutableStateOf((d?.year ?: hoy.year).toString()) }
    var mes by remember(iso) { mutableStateOf(d?.monthValue ?: 0) }
    var abrirMes by remember { mutableStateOf(false) }

    fun avisar() {
        val dd = dia.toIntOrNull() ?: return
        val aa = anio.toIntOrNull() ?: return
        if (mes !in 1..12 || aa !in 1900..2999) return
        val max = java.time.YearMonth.of(aa, mes).lengthOfMonth()
        if (dd !in 1..max) return
        onChange(LocalDate.of(aa, mes, dd).toString())
    }

    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            dia, { dia = it.filter(Char::isDigit).take(2); avisar() },
            label = { Text("Día") }, singleLine = true, modifier = Modifier.width(74.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        // el mes cabe en el medio si se escribe corto; la lista sí lo pone entero
        Box(Modifier.weight(1f)) {
            OutlinedButton(
                onClick = { abrirMes = true }, modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text(if (mes in 1..12) MESES_CORTOS[mes - 1] else "Mes", maxLines = 1, softWrap = false)
                Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(18.dp))
            }
            DropdownMenu(abrirMes, onDismissRequest = { abrirMes = false }) {
                MESES_LARGOS.forEachIndexed { k, nombre ->
                    DropdownMenuItem(text = { Text(nombre) }, onClick = { mes = k + 1; abrirMes = false; avisar() })
                }
            }
        }
        OutlinedTextField(
            anio, { anio = it.filter(Char::isDigit).take(4); avisar() },
            label = { Text("Año") }, singleLine = true, modifier = Modifier.width(92.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
}

private val MESES_CORTOS = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep",
    "oct", "nov", "dic")

private val MESES_LARGOS = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio",
    "agosto", "septiembre", "octubre", "noviembre", "diciembre")
