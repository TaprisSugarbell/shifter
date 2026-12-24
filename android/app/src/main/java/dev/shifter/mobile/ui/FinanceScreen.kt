package dev.shifter.mobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.shifter.mobile.Finance
import dev.shifter.mobile.FinanceResult
import dev.shifter.mobile.FinanceYear
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.Raise
import dev.shifter.mobile.UiState
import java.time.LocalDate
import java.time.YearMonth

private val MinusColor = Color(0xFFE8753A)

/** Resumen sin desglosar (botón Pago): el neto aproximado y los totales en una línea. */
@Composable
fun FinanceSummary(r: FinanceResult) {
    Column {
        val pay = r.payDate?.let { "${dayName(it.dayOfWeek, short = true).lowercase()} ${it.dayOfMonth} de ${monthName(it.month).lowercase()} ${it.year}" } ?: r.label
        Text("Te pagan aprox. el $pay", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(Finance.money(r.net), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
        Text(
            "Cobras ${Finance.money(r.ingresos)} · descuentos ${Finance.money(r.descuentos)} · base ${Finance.money(r.base)}",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (n in r.notes.filter { "aguinaldo" in it }) {
            Text(n, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Neto aproximado con todo lo que se cobra y lo que se descuenta, línea por línea (pestaña Finanzas). */
@Composable
fun FinanceBreakdown(r: FinanceResult) {
    Column {
        FinanceSummary(r)
        Spacer(Modifier.height(6.dp))
        for (l in r.lines) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(l.label, style = MaterialTheme.typography.bodyMedium, color = if (l.amount == 0.0) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified)
                    Text(l.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(Finance.money(l.amount), style = MaterialTheme.typography.bodyMedium, color = if (l.minus) MinusColor else Color.Unspecified)
            }
        }
        HorizontalDivider(thickness = 2.dp)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text("Neto estimado", Modifier.weight(1f), fontWeight = FontWeight.Bold)
            Text(Finance.money(r.net), fontWeight = FontWeight.Bold)
        }
        for (n in r.notes) Text(n, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Vista anual: cada concepto sumado en los doce pagos y el neto de cada mes. */
@Composable
fun FinanceYearBreakdown(r: FinanceYear, onMonth: (Int) -> Unit) {
    Column {
        Text("Los doce pagos de ${r.year}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(Finance.money(r.net), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
        Text(
            "Cobras ${Finance.money(r.ingresos)} · descuentos ${Finance.money(r.descuentos)}",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        for (l in r.lines) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(l.label, style = MaterialTheme.typography.bodyMedium, color = if (l.amount == 0.0) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified)
                    Text(l.detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(Finance.money(l.amount), style = MaterialTheme.typography.bodyMedium, color = if (l.minus) MinusColor else Color.Unspecified)
            }
        }
        HorizontalDivider(thickness = 2.dp)
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            Text("Neto estimado del año", Modifier.weight(1f), fontWeight = FontWeight.Bold)
            Text(Finance.money(r.net), fontWeight = FontWeight.Bold)
        }
        Text("Mes por mes", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (m in r.months) {
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().clickable { onMonth(m.ym.monthValue) }
                    .heightIn(min = 48.dp).padding(vertical = 4.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(m.label, style = MaterialTheme.typography.bodyMedium)
                    Text("cobras ${Finance.money(m.ingresos)} · descuentos ${Finance.money(m.descuentos)}",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(Finance.money(m.net), style = MaterialTheme.typography.bodyMedium)
            }
        }
        for (n in r.notes) Text(n, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FinCard(content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) { Column(Modifier.padding(14.dp)) { content() } }
}

private fun decimal(v: String) = v.replace(',', '.').filter { it.isDigit() || it == '.' || it == '-' }.take(10)

/** Pestaña Finanzas (solo con la opción activada): pagos mes a mes, base y aumentos de la persona y tarifas. */
@Composable
fun FinanceScreen(ui: UiState, vm: MainViewModel) {
    val data = ui.data ?: return
    val person = ui.person ?: return
    var ymText by rememberSaveable(person.id) { mutableStateOf(Finance.nextPayMonth(data).toString()) }
    var anual by rememberSaveable(person.id) { mutableStateOf(false) }
    var pickPerson by rememberSaveable { mutableStateOf(false) }
    val ym = YearMonth.parse(ymText)
    val result = remember(data, person.id, ym) { Finance.compute(data, person.id, ym) }
    val year = remember(data, person.id, ym.year, anual) { if (anual) Finance.computeYear(data, person.id, ym.year) else null }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        // la misma barra de Mes y Resumen: el recurso elegido es el mismo en toda la app
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            PersonButton(person, { pickPerson = true }, Modifier.weight(1f))
        }
        // el separador Mes / Año: el pago de un mes o el desglose de todo el año
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Finanzas", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            FilterChip(selected = !anual, onClick = { anual = false }, label = { Text("Mes") })
            Spacer(Modifier.width(6.dp))
            FilterChip(selected = anual, onClick = { anual = true }, label = { Text("Año") })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { ymText = (if (anual) ym.minusYears(1) else ym.minusMonths(1)).toString() }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, if (anual) "Año anterior" else "Pago anterior")
            }
            Text(
                if (anual) "${ym.year}" else "Pago de ${result.label.lowercase()}",
                Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            )
            IconButton(onClick = { ymText = (if (anual) ym.plusYears(1) else ym.plusMonths(1)).toString() }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, if (anual) "Año siguiente" else "Pago siguiente")
            }
            if (!anual) TextButton(onClick = { ymText = Finance.nextPayMonth(data).toString() }) { Text("Próximo pago") }
        }
        FinCard {
            if (year != null) FinanceYearBreakdown(year) { m -> ymText = YearMonth.of(ym.year, m).toString(); anual = false }
            else FinanceBreakdown(result)
        }
        FinCard { BaseEditor(ui, vm, person.id, person.display) }
        FinCard { RatesEditor(ui, vm) }
    }
    if (pickPerson) {
        PersonSheet(data, person.id, ui.recents, multi = false, selected = emptySet(),
            onPick = { vm.setPerson(it); pickPerson = false }, onClear = {}, onDismiss = { pickPerson = false })
    }
}

@Composable
private fun BaseEditor(ui: UiState, vm: MainViewModel, pid: Int, name: String) {
    val settings = ui.data?.settings ?: return
    val rates = Finance.rates(settings)
    val raises = Finance.raises(settings, pid)
    val own = Finance.ownBase(settings, pid)
    var baseText by rememberSaveable(pid, own) { mutableStateOf(own?.let(Finance::fmt)?.replace(",", "") ?: "") }
    var from by rememberSaveable(pid) { mutableStateOf(YearMonth.from(LocalDate.now()).toString()) }
    var amount by rememberSaveable(pid) { mutableStateOf("") }
    fun save(base: Double?, list: List<Raise>) = vm.saveSettings(mapOf("finance" to Finance.withPerson(settings, pid, base, list)))

    Text("Sueldo base de $name", style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        OutlinedTextField(
            baseText, { baseText = decimal(it) }, Modifier.weight(1f), singleLine = true,
            label = { Text("Base propia") }, placeholder = { Text("General: ${Finance.fmt(rates.getValue("base"))}") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { save(baseText.toDoubleOrNull()?.let(Finance::r2), raises) }, enabled = ui.canEdit) { Text("Guardar") }
    }
    Text("Vacío = la base general (${Finance.money(rates.getValue("base"))}).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    // fecha de entrada a la empresa: con ella se calculan los días de aguinaldo
    val saved = Finance.since(settings, pid)
    var sinceText by rememberSaveable(pid, saved) { mutableStateOf(saved) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        OutlinedTextField(
            sinceText, { sinceText = it.filter { c -> c.isDigit() || c == '-' }.take(10) }, Modifier.weight(1f), singleLine = true,
            label = { Text("Fecha de entrada") }, placeholder = { Text("AAAA-MM-DD") },
        )
        Spacer(Modifier.width(8.dp))
        OutlinedButton(
            onClick = { vm.saveSettings(mapOf("finance" to Finance.withSince(settings, pid, sinceText))) },
            enabled = ui.canEdit && (sinceText.isBlank() || Regex("""^\d{4}-\d{2}-\d{2}$""").matches(sinceText)),
        ) { Text("Guardar") }
    }
    Text("El día que entró. Para el aguinaldo, la Quincena 25 y los meses que lleva esperando plaza. " +
        "Sin fecha se da por hecho que lleva más de un año.",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    // bono al empleado: solo hay dos porcentajes posibles, 50 % o 60 %
    val bono = Finance.bonoPct(settings, pid)
    Text("Bono al empleado", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium)
    SingleChoiceSegmentedButtonRow(Modifier.padding(top = 4.dp)) {
        listOf(50.0, 60.0).forEachIndexed { i, pct ->
            SegmentedButton(
                selected = bono == pct,
                onClick = { vm.saveSettings(mapOf("finance" to Finance.withBono(settings, pid, pct))) },
                enabled = ui.canEdit,
                shape = SegmentedButtonDefaults.itemShape(i, 2),
            ) { Text("${Finance.num(pct)} %") }
        }
    }
    Text("Se paga el 8 de enero. Se queda sin él quien tenga «No trabajado» el 31 o solo asuetos en diciembre.",
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    // interino: sin fecha de entrada no se le da por hecho el año, se cuenta desde su primer día pintado
    val interino = Finance.interino(settings, pid)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Checkbox(
            interino, { vm.saveSettings(mapOf("finance" to Finance.withInterino(settings, pid, it))) },
            enabled = ui.canEdit,
        )
        Column {
            Text("Interina o interino", style = MaterialTheme.typography.bodyMedium)
            Text("Sin fecha de entrada, se le cuenta desde su primer día pintado (parte proporcional).",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    Spacer(Modifier.height(10.dp))
    if (raises.isEmpty()) Text("Sin aumentos: cobra la base.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    var acc = own ?: rates.getValue("base")
    raises.forEachIndexed { i, r ->
        acc += r.amount
        val (y, m) = r.from.split("-").let { (it.getOrNull(0)?.toIntOrNull() ?: 0) to (it.getOrNull(1)?.toIntOrNull() ?: 1) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Desde ${monthName(java.time.Month.of(m.coerceIn(1, 12))).lowercase()} $y", Modifier.weight(1f))
            Text((if (r.amount >= 0) "+" else "") + Finance.money(r.amount), Modifier.padding(end = 10.dp))
            Text(Finance.money(acc), fontWeight = FontWeight.Bold)
            IconButton(onClick = { save(own, raises.filterIndexed { k, _ -> k != i }) }, enabled = ui.canEdit) { Icon(Icons.Filled.Close, "Quitar") }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            from, { from = it.filter { c -> c.isDigit() || c == '-' }.take(7) }, Modifier.weight(1f), singleLine = true,
            label = { Text("Desde (AAAA-MM)") },
        )
        OutlinedTextField(
            amount, { amount = decimal(it) }, Modifier.weight(1f), singleLine = true, label = { Text("Aumento") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
    }
    val valid = Regex("^\\d{4}-(0[1-9]|1[0-2])$").matches(from) && (amount.toDoubleOrNull() ?: 0.0) != 0.0
    Button(
        onClick = { save(own, raises + Raise(from, Finance.r2(amount.toDouble()))); amount = "" },
        enabled = ui.canEdit && valid, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) { Text("Añadir aumento") }
    Text(
        "Cada aumento se suma a la base desde su mes: cuenta para el sueldo, la hora de nocturnidad y el asueto.",
        Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun RatesEditor(ui: UiState, vm: MainViewModel) {
    val settings = ui.data?.settings ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    val current = Finance.rates(settings)
    val fields = remember(settings["finance"]) { Finance.DEFAULTS.keys.associateWith { mutableStateOf(Finance.fmt(current.getValue(it)).replace(",", "").removeSuffix(".00")) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Tarifas para todos", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = { open = !open }) { Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, if (open) "Ocultar" else "Ver") }
    }
    if (!open) {
        Text("Base ${Finance.money(current.getValue("base"))} · AFP ${Finance.num(current.getValue("afp"))} % · ISSS ${Finance.num(current.getValue("isss"))} % · alimentación + transporte ${Finance.money(current.getValue("alim") + current.getValue("transp"))}/día",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    for ((k, st) in fields) {
        OutlinedTextField(
            st.value, { st.value = decimal(it) }, Modifier.fillMaxWidth().padding(top = 4.dp), singleLine = true,
            label = { Text(Finance.LABELS[k] ?: k) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
    }
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.saveSettings(mapOf("finance" to Finance.withRates(settings, null))) }, enabled = ui.canEdit) { Text("Por defecto") }
        Button(
            onClick = {
                val values = fields.mapNotNull { (k, st) -> st.value.toDoubleOrNull()?.let { k to it } }.toMap()
                vm.saveSettings(mapOf("finance" to Finance.withRates(settings, values)))
            },
            enabled = ui.canEdit, modifier = Modifier.weight(1f),
        ) { Text("Guardar tarifas") }
    }
}
