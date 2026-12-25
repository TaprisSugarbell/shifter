package dev.shifter.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.shifter.mobile.Entrega
import dev.shifter.mobile.Entregas
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.Person
import dev.shifter.mobile.UiState
import java.time.LocalDate
import java.time.YearMonth

/** «2027-06» → «junio de 2027»; vacío → «sin fecha». */
private fun mesLargo(iso: String): String = runCatching {
    val m = YearMonth.parse(iso)
    "${monthName(m.month).lowercase()} de ${m.year}"
}.getOrDefault(iso)

/** «6 planes · hasta junio de 2027», «sin fecha» o «se le acabaron». */
private fun resumen(e: Entrega, ym: YearMonth): String {
    val quedan = Entregas.quedan(e, ym) ?: return "Sin fecha · se le manda siempre"
    if (quedan == 0) return "Ya recibió el último (${mesLargo(e.hasta)})"
    return "${if (quedan == 1) "1 plan" else "$quedan planes"} · hasta ${mesLargo(e.hasta)}"
}

/**
 * Pestaña «Planes»: a quién se le pasa el plan, cuántos le quedan y a quién le toca este mes. La
 * lista vive solo en este móvil (ajustes ocultos) y no viaja a la PC ni a ningún plan.
 */
@Composable
fun EntregasScreen(ui: UiState, vm: MainViewModel) {
    val data = ui.data ?: return
    val hoy = LocalDate.now()
    val ym = YearMonth.from(hoy)
    val mes = ym.toString()
    val lista = ui.entregas
    val pendientes = remember(lista, hoy) { Entregas.pendientes(lista, hoy) }
    var editar by remember { mutableStateOf<Int?>(null) }
    var elegir by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            "Planes entregados",
            Modifier.padding(start = 20.dp, top = 16.dp),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            "El plan de cada mes se manda el mes anterior: el aviso llega el día " +
                "${Entregas.diaAviso(ym)} y lo que toca ahora es el de ${monthName(Entregas.mesQueToca(ym).month).lowercase()}.",
            Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (pendientes.isNotEmpty()) {
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Toca mandar ${if (pendientes.size == 1) "1 plan" else "${pendientes.size} planes"}",
                            style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            pendientes.mapNotNull { data.person(it.personId)?.display }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                    TextButton(onClick = {
                        val quienes = pendientes.map { it.personId }.toSet()
                        vm.setEntregas(lista.map { if (it.personId in quienes) it.copy(enviado = mes) else it })
                    }) { Text("Todos hechos") }
                }
            }
        } else {
            Spacer(Modifier.height(8.dp))
        }

        if (lista.isEmpty()) {
            Text(
                "Aquí no hay nadie todavía. Añade a quien le pasas el plan y apunta cuántos ha pagado; " +
                    "el día del aviso te saldrá a quién le toca, aquí y en el calendario.",
                Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        lista.forEachIndexed { i, e ->
            val persona = data.person(e.personId)
            val pendiente = e in pendientes
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clickable { editar = i },
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (persona != null) Avatar(persona, 40) else Spacer(Modifier.width(40.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(persona?.display ?: "Alguien que ya no está", style = MaterialTheme.typography.titleMedium)
                        Text(
                            resumen(e, ym) + if (e.enviado == mes) " · mandado" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (pendiente) FilledTonalButton(onClick = {
                        vm.setEntregas(lista.toMutableList().also { it[i] = e.copy(enviado = mes) })
                    }) { Text("Mandado") }
                    else if (e.enviado == mes) Text("✓", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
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
                    vm.setEntregas(lista + Entrega(id))
                    editar = lista.size
                }
            },
            onClear = {}, onDismiss = { elegir = false },
            title = "¿A quién le pasas el plan?",
        )
    }

    editar?.let { i ->
        val e = lista.getOrNull(i)
        if (e == null) editar = null
        else EntregaDialog(
            persona = data.person(e.personId),
            entrega = e,
            ym = ym,
            onPlanes = { n -> vm.setEntregas(lista.toMutableList().also { it[i] = e.copy(hasta = Entregas.alargar(e, ym, n)) }) },
            onSinFecha = { vm.setEntregas(lista.toMutableList().also { it[i] = e.copy(hasta = "") }) },
            onQuitar = { vm.setEntregas(lista.filterIndexed { k, _ -> k != i }); editar = null },
            onCerrar = { editar = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntregaDialog(
    persona: Person?,
    entrega: Entrega,
    ym: YearMonth,
    onPlanes: (Int) -> Unit,
    onSinFecha: () -> Unit,
    onQuitar: () -> Unit,
    onCerrar: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCerrar,
        title = { Text(persona?.display ?: "Plan entregado") },
        text = {
            Column {
                Text(resumen(entrega, ym), style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Suma los planes que te haya pagado. Se cuentan desde el de " +
                        "${monthName(Entregas.mesQueToca(ym).month).lowercase()}, que es el que toca mandar ahora.",
                    Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in listOf(1, 3, 6, 12)) {
                        AssistChip(onClick = { onPlanes(n) }, label = { Text(if (n == 1) "+1 plan" else "+$n planes") })
                    }
                    AssistChip(onClick = onSinFecha, label = { Text("Sin fecha") })
                }
            }
        },
        confirmButton = { TextButton(onClick = onCerrar) { Text("Listo") } },
        dismissButton = { TextButton(onClick = onQuitar) { Text("Quitar") } },
    )
}

/** Banda sobre el calendario el día del aviso: a quién le falta su plan. Tocar «Hechos» la quita. */
@Composable
fun EntregasAviso(ui: UiState, vm: MainViewModel) {
    val data = ui.data
    if (!ui.entregasOn || data == null) return
    val hoy = LocalDate.now()
    val pendientes = remember(ui.entregas, hoy) { Entregas.pendientes(ui.entregas, hoy) }
    if (pendientes.isEmpty()) return
    val ym = YearMonth.from(hoy)
    val mes = ym.toString()
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Toca mandar los planes de ${monthName(Entregas.mesQueToca(ym).month).lowercase()}",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    pendientes.mapNotNull { data.person(it.personId)?.display }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            TextButton(onClick = {
                val quienes = pendientes.map { it.personId }.toSet()
                vm.setEntregas(ui.entregas.map { if (it.personId in quienes) it.copy(enviado = mes) else it })
            }) { Text("Hechos") }
        }
    }
}
