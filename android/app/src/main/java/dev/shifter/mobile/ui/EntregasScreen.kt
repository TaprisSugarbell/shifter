package dev.shifter.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.shifter.mobile.Entrega
import dev.shifter.mobile.Entregas
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.Person
import dev.shifter.mobile.UiState
import java.time.LocalDate
import java.time.YearMonth

/** «2027-06» → «junio de 2027». */
private fun mesLargo(m: YearMonth) = "${monthName(m.month).lowercase()} de ${m.year}"

/** Lo único que hace falta saber de un vistazo: lo que se le debe, o lo que le queda. */
private fun resumen(e: Entrega, hoy: LocalDate): String {
    val debe = Entregas.pendientes(e, hoy).size
    if (debe > 0) return if (debe == 1) "Falta 1 por mandar" else "Faltan $debe por mandar"
    val quedan = Entregas.quedan(e, hoy) ?: return "Sin fecha"
    val hasta = Entregas.ym(e.hasta)
    return when {
        quedan == 0 || hasta == null -> "Se le acabaron los planes"
        quedan == 1 -> "Queda 1, el de ${mesLargo(hasta)}"
        else -> "Quedan $quedan, hasta ${mesLargo(hasta)}"
    }
}

/**
 * Pestaña «Planes»: a quién se le pasa el plan, cuántos le quedan y cuáles están sin mandar. La
 * lista vive solo en este móvil (ajustes ocultos) y no viaja a la PC ni a ningún plan.
 */
@Composable
fun EntregasScreen(ui: UiState, vm: MainViewModel) {
    val data = ui.data ?: return
    val hoy = LocalDate.now()
    val ym = YearMonth.from(hoy)
    val lista = ui.entregas
    var editar by remember { mutableStateOf<Int?>(null) }
    var elegir by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            "Planes entregados",
            Modifier.padding(start = 16.dp, top = 12.dp),
            style = MaterialTheme.typography.titleLarge,
        )

        val mandados = Entregas.mandados(lista)
        if (mandados > 0) Text(
            "$mandados ${if (mandados == 1) "plan mandado" else "planes mandados"} en total",
            Modifier.padding(start = 16.dp, top = 2.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(4.dp))

        if (lista.isEmpty()) {
            Text(
                "Apunta a quien le pasas el plan y cuántos te ha pagado. El plan de cada mes se manda el " +
                    "anterior, así que cada día ${Entregas.diaAviso(ym)} (el 24 en febrero) te sale aquí y en " +
                    "el calendario a quién le toca.",
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        lista.forEachIndexed { i, e ->
            val persona = data.person(e.personId)
            val debe = Entregas.pendientes(e, hoy)
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { editar = i },
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (persona != null) Avatar(persona, 40) else Spacer(Modifier.width(40.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(persona?.display ?: "Alguien que ya no está", style = MaterialTheme.typography.titleMedium)
                        Text(
                            resumen(e, hoy),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (debe.isNotEmpty()) FilledTonalButton(onClick = {
                        vm.setEntregas(
                            lista.toMutableList().also {
                                it[i] = e.copy(enviados = e.enviados + debe.map(YearMonth::toString))
                            },
                        )
                    }) { Text(if (debe.size == 1) "Mandado" else "Mandados") }
                    else Icon(
                        Icons.Filled.Check, "Nada pendiente",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        OutlinedButton(
            onClick = { elegir = true },
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 24.dp),
        ) { Text("Añadir a alguien") }
    }

    if (elegir) {
        PersonSheet(
            data, null, ui.recents, multi = false, selected = emptySet(),
            onPick = { id ->
                elegir = false
                val ya = lista.indexOfFirst { it.personId == id }
                if (ya >= 0) {
                    editar = ya
                } else {
                    // empieza por el plan que toca mandar ahora; desde la ficha se puede ir hacia atrás
                    vm.setEntregas(lista + Entrega(id, desde = Entregas.mesQueToca(ym).toString()))
                    editar = lista.size
                }
            },
            onClear = {}, onDismiss = { elegir = false },
            title = "¿A quién le pasas el plan?",
        )
    }

    editar?.let { i ->
        val e = lista.getOrNull(i)
        if (e == null) {
            editar = null
        } else {
            EntregaDialog(
                persona = data.person(e.personId),
                entrega = e,
                hoy = hoy,
                onCambio = { nueva -> vm.setEntregas(lista.toMutableList().also { it[i] = nueva }) },
                onQuitar = { vm.setEntregas(lista.filterIndexed { k, _ -> k != i }); editar = null },
                onCerrar = { editar = null },
            )
        }
    }
}

/** Marca como mandados todos los planes que ya tocaban, de todo el mundo. */
private fun marcarTodo(lista: List<Entrega>, hoy: LocalDate) = lista.map { e ->
    val debe = Entregas.pendientes(e, hoy)
    if (debe.isEmpty()) e else e.copy(enviados = e.enviados + debe.map(YearMonth::toString))
}

/**
 * La ficha de una persona: cuántos planes tiene pagados (a mano o sin fecha), desde qué mes, y la
 * lista de meses para ir marcando los que ya se le mandaron.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntregaDialog(
    persona: Person?,
    entrega: Entrega,
    hoy: LocalDate,
    onCambio: (Entrega) -> Unit,
    onQuitar: () -> Unit,
    onCerrar: () -> Unit,
) {
    val total = Entregas.total(entrega)
    // lo que se está escribiendo en la casilla; «» mientras se borra, para poder teclear otro número
    var escrito by remember(entrega.desde, entrega.hasta) { mutableStateOf(if (total == 0) "" else "$total") }
    var askQuitar by rememberSaveable { mutableStateOf(false) }
    val tope = Entregas.ultimoQueTocaba(hoy)
    val desde = Entregas.ym(entrega.desde)
    val hasta = Entregas.ym(entrega.hasta)
    // se abre por el año de lo que toca ahora, o por el del primer mes si todavía no ha empezado
    var ano by rememberSaveable(entrega.personId) { mutableStateOf(maxOf(tope.year, desde?.year ?: tope.year)) }

    AlertDialog(
        onDismissRequest = onCerrar,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (persona != null) {
                    Avatar(persona, 28)
                    Spacer(Modifier.width(10.dp))
                }
                Text(persona?.display ?: "Plan entregado")
            }
        },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = escrito,
                        onValueChange = { tecleado ->
                            val limpio = tecleado.filter(Char::isDigit).take(3)
                            escrito = limpio
                            onCambio(entrega.copy(hasta = Entregas.conPlanes(entrega, limpio.toIntOrNull() ?: 0)))
                        },
                        label = { Text("Planes") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(116.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    FilterChip(
                        selected = hasta == null,
                        onClick = { escrito = ""; onCambio(entrega.copy(hasta = "")) },
                        label = { Text("Sin fecha") },
                    )
                }
                FlowRow(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (n in listOf(1, 3, 6, 12)) AssistChip(
                        onClick = { onCambio(entrega.copy(hasta = Entregas.conPlanes(entrega, total + n))) },
                        label = { Text(if (n == 1) "+1 plan" else "+$n planes") },
                    )
                }

                Text(
                    "Primer mes",
                    Modifier.padding(top = 14.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        desde?.let(::mesLargo) ?: "—",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    IconButton(onClick = {
                        desde?.let { onCambio(entrega.copy(desde = it.minusMonths(1).toString())) }
                    }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Un mes antes") }
                    IconButton(
                        // sin fecha se puede correr siempre; con fecha, hasta donde no se quede en nada
                        enabled = desde != null && (hasta == null || desde < hasta),
                        onClick = { desde?.let { onCambio(entrega.copy(desde = it.plusMonths(1).toString())) } },
                    ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Un mes después") }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { ano-- }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Año anterior")
                    }
                    Text("$ano", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { ano++ }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Año siguiente")
                    }
                }
                for (fila in 0 until 4) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (col in 1..3) {
                            MesCelda(YearMonth.of(ano, fila * 3 + col), entrega, tope, onCambio)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    "${Entregas.mandados(entrega, ano)} mandados en $ano · ${Entregas.mandados(entrega)} en total",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        // los cambios se guardan según se tocan: aquí no hay nada que cancelar
        confirmButton = { TextButton(onClick = onCerrar) { Text("Listo") } },
        dismissButton = {
            TextButton(onClick = { askQuitar = true }) {
                Text("Quitar", color = MaterialTheme.colorScheme.error)
            }
        },
    )

    if (askQuitar) ConfirmDialog(
        "Quitar a ${persona?.display ?: "esta persona"}",
        "Se borra su cuenta de planes y deja de avisarte. Los planes que ya le mandaste no se tocan.",
        "Quitar", danger = true,
        onConfirm = { askQuitar = false; onQuitar() },
        onDismiss = { askQuitar = false },
    )
}

/**
 * Un mes del año: relleno si ya se le mandó, con el color del aviso si toca y sigue sin mandarse, y
 * con borde mientras entre en lo que tiene pagado. Tocarlo marca o desmarca que se le mandó, así
 * que también sirve para apuntar los de años pasados.
 */
@Composable
private fun RowScope.MesCelda(m: YearMonth, entrega: Entrega, tope: YearMonth, onCambio: (Entrega) -> Unit) {
    val mes = m.toString()
    val mandado = mes in entrega.enviados
    val cubierto = Entregas.cubre(entrega, m)
    val toca = cubierto && !mandado && m <= tope
    Surface(
        onClick = { onCambio(Entregas.marcar(entrega, m)) },
        modifier = Modifier.weight(1f),
        shape = RoundedCornerShape(10.dp),
        color = when {
            mandado -> MaterialTheme.colorScheme.primaryContainer
            toca -> MaterialTheme.colorScheme.tertiaryContainer
            else -> Color.Transparent
        },
        border = if (!mandado && !toca && cubierto) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        } else {
            null
        },
    ) {
        Text(
            monthName(m.month).take(3).lowercase(),
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (mandado || toca) FontWeight.Bold else FontWeight.Normal,
            color = when {
                mandado -> MaterialTheme.colorScheme.onPrimaryContainer
                toca -> MaterialTheme.colorScheme.onTertiaryContainer
                cubierto -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            },
        )
    }
}

/** Banda sobre el calendario el día del aviso: a quién le falta su plan. Tocar «Hechos» la quita. */
@Composable
fun EntregasAviso(ui: UiState, vm: MainViewModel) {
    val data = ui.data
    if (!ui.entregasOn || data == null) return
    val hoy = LocalDate.now()
    val pendientes = remember(ui.entregas, hoy) { Entregas.pendientes(ui.entregas, hoy) }
    if (pendientes.isEmpty()) return
    val cuantos = pendientes.sumOf { Entregas.pendientes(it, hoy).size }
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Toca mandar ${if (cuantos == 1) "1 plan" else "$cuantos planes"}",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    pendientes.mapNotNull { data.person(it.personId)?.display }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            TextButton(onClick = { vm.setEntregas(marcarTodo(ui.entregas, hoy)) }) { Text("Hechos") }
        }
    }
}
