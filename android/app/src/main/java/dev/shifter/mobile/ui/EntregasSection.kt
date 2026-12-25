package dev.shifter.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.shifter.mobile.Entrega
import dev.shifter.mobile.Entregas
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.UiState
import java.time.LocalDate
import java.time.YearMonth

/** «2027-06-30» → «30 de junio de 2027». */
private fun fechaLarga(iso: String): String = runCatching {
    val d = LocalDate.parse(iso)
    "${d.dayOfMonth} de ${monthName(d.month).lowercase()} de ${d.year}"
}.getOrDefault(iso)

/** «2027-06-30» → «30 de junio». */
private fun fechaCorta(iso: String): String = runCatching {
    val d = LocalDate.parse(iso)
    "${d.dayOfMonth} de ${monthName(d.month).lowercase()}"
}.getOrDefault(iso)

private fun resumen(e: Entrega, mes: String) = listOfNotNull(
    e.hasta.takeIf { it.isNotEmpty() }?.let { "hasta el ${fechaLarga(it)}" },
    e.nota.takeIf { it.isNotEmpty() },
    "mandado este mes".takeIf { e.enviado == mes },
).joinToString(" · ")

/** A quién se le ha pasado el plan y hasta cuándo lo tiene pagado. Solo en este móvil. */
@Composable
fun EntregasSection(ui: UiState, vm: MainViewModel) {
    var editar by remember { mutableStateOf<Int?>(null) }
    val lista = ui.entregas
    val mes = YearMonth.now().toString()
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
        Text(
            "Apunta a quién le pasas el plan y hasta cuándo lo tiene pagado. El día 25 de cada mes (el 24 en " +
                "febrero) la app te recuerda a quién le toca. Esta lista no sale de este móvil.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        lista.forEachIndexed { i, e ->
            Row(
                Modifier.fillMaxWidth().clickable { editar = i }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(e.nombre, fontWeight = FontWeight.SemiBold)
                    val sub = resumen(e, mes)
                    if (sub.isNotEmpty()) {
                        Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (e.enviado != mes) {
                    TextButton(onClick = { vm.setEntregas(lista.toMutableList().also { it[i] = e.copy(enviado = mes) }) }) {
                        Text("Mandado")
                    }
                }
            }
        }
        OutlinedButton(onClick = { editar = -1 }, modifier = Modifier.padding(top = 8.dp)) { Text("Añadir") }
    }
    editar?.let { i ->
        EntregaDialog(
            inicial = lista.getOrNull(i) ?: Entrega(""),
            puedeBorrar = i >= 0,
            onGuardar = { e ->
                vm.setEntregas(if (i >= 0) lista.toMutableList().also { it[i] = e } else lista + e)
                editar = null
            },
            onBorrar = {
                vm.setEntregas(lista.filterIndexed { k, _ -> k != i })
                editar = null
            },
            onDismiss = { editar = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntregaDialog(
    inicial: Entrega,
    puedeBorrar: Boolean,
    onGuardar: (Entrega) -> Unit,
    onBorrar: () -> Unit,
    onDismiss: () -> Unit,
) {
    var nombre by remember { mutableStateOf(inicial.nombre) }
    var hasta by remember { mutableStateOf(inicial.hasta) }
    var nota by remember { mutableStateOf(inicial.nota) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (puedeBorrar) "Plan entregado" else "Nuevo plan entregado") },
        text = {
            Column {
                OutlinedTextField(
                    value = nombre, onValueChange = { nombre = it }, singleLine = true,
                    label = { Text("Nombre") }, modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Lo tiene pagado hasta: " + if (hasta.isEmpty()) "sin fecha" else fechaLarga(hasta),
                    Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelLarge,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((texto, meses) in listOf("1 mes" to 1L, "6 meses" to 6L, "1 año" to 12L)) {
                        TextButton(onClick = { hasta = LocalDate.now().plusMonths(meses).toString() }) { Text(texto) }
                    }
                    TextButton(onClick = { hasta = "" }) { Text("Sin fecha") }
                }
                OutlinedTextField(
                    value = nota, onValueChange = { nota = it }, singleLine = true,
                    label = { Text("Lo que paga") }, placeholder = { Text("\$15 el semestre") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = nombre.isNotBlank(),
                onClick = { onGuardar(inicial.copy(nombre = nombre.trim(), hasta = hasta, nota = nota.trim())) },
            ) { Text("Guardar") }
        },
        dismissButton = {
            if (puedeBorrar) TextButton(onClick = onBorrar) { Text("Borrar") }
            else TextButton(onClick = onDismiss) { Text("Cancelar") }
        },
    )
}

/** Banda del día 25 (24 en febrero) sobre el calendario: a quién le falta su plan del mes. */
@Composable
fun EntregasAviso(ui: UiState, vm: MainViewModel) {
    if (!ui.entregasOn) return
    val hoy = LocalDate.now()
    val pendientes = remember(ui.entregas, hoy) { Entregas.pendientes(ui.entregas, hoy) }
    if (pendientes.isEmpty()) return
    val mes = YearMonth.from(hoy).toString()
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Toca mandar los planes",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    pendientes.joinToString(" · ") {
                        it.nombre + if (it.hasta.isNotEmpty()) " (hasta el ${fechaCorta(it.hasta)})" else ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            TextButton(onClick = {
                val nombres = pendientes.map { it.nombre }.toSet()
                vm.setEntregas(ui.entregas.map { if (it.nombre in nombres) it.copy(enviado = mes) else it })
            }) { Text("Hecho") }
        }
    }
}
