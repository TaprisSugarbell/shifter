package dev.shifter.mobile

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shifter.mobile.ui.readPlanText
import dev.shifter.mobile.ui.rememberOpenPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.BackHandler
import dev.shifter.mobile.ui.BarsIcon
import dev.shifter.mobile.ui.MoneyIcon
import dev.shifter.mobile.ui.SwapIcon
import dev.shifter.mobile.ui.ContractIcon
import dev.shifter.mobile.ui.CalendarScreen
import dev.shifter.mobile.ui.ManageScreen
import dev.shifter.mobile.ui.StatsScreen
import dev.shifter.mobile.ui.SettingsScreen
import dev.shifter.mobile.ui.ShifterTheme
import dev.shifter.mobile.ui.SwapsScreen
import dev.shifter.mobile.ui.TeamScreen
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // si la app se cierra sola, el error queda anotado para poder verlo en Más
        dev.shifter.mobile.Crash.install(this) { "Cambios sin enviar: ${vm.ui.value.pending}" }
        enableEdgeToEdge()
        // Sincroniza cada tanto con la app visible, sin trabajo en segundo plano. Ni al entrar ni al
        // salir: eso enviaba a la PC cada vez que se abría o se cerraba. Para enviar ya: deslizar.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { vm.syncLoop() } }
        if (savedInstanceState == null) handlePlanIntent(intent)
        setContent {
            val ui by vm.ui.collectAsStateWithLifecycle()
            ShifterTheme(ui.theme) {
                ui.planOffer?.let { offer -> PlanOfferDialog(offer, ui, vm) }
                // aviso de versión nueva al abrir la app (una vez por arranque; el enlace vive en Más)
                var avisoVisto by rememberSaveable { mutableStateOf(false) }
                ui.update?.let { v -> if (!avisoVisto) UpdateDialog(v, ui.receptor) { avisoVisto = true } }
                ui.monthOffer?.let { plan -> MonthOfferDialog(plan, vm) }
                ui.planCodeOffer?.let { plan -> PlanCodeOfferDialog(plan, vm) }
                dev.shifter.mobile.ui.SharePreviewDialog() // vista previa antes de compartir una imagen
                if (ui.askAsueto != null) AsuetoKindDialog(vm)
                // mientras se lee la base del disco (al volver, si el sistema mató la app) se pinta el
                // fondo del tema: antes no se pintaba nada y se veía una pantalla gris, como colgada
                if (!ui.ready) {
                    androidx.compose.material3.Surface(Modifier.fillMaxSize()) {}
                    return@ShifterTheme
                }
                var tab by rememberSaveable { mutableIntStateOf(0) }
                val snack = remember { SnackbarHostState() }
                // el aviso se borra DESPUÉS de enseñarlo: borrarlo antes cambiaba la clave del efecto,
                // se cancelaba la corrutina y el mensaje no llegaba a verse
                val msg = ui.message
                // un fallo (una regla que no deja, la PC que no responde) se queda en rojo el doble
                // de tiempo: si dura lo mismo que un «hecho», se pierde y parece que la app no hizo nada
                var msgError by remember { mutableStateOf(false) }
                LaunchedEffect(msg) {
                    if (msg != null) {
                        msgError = ui.messageError
                        // 1,6 s: lo justo para leerlo. Los 4 s de serie se hacían eternos tapando
                        // la barra de edición (al rellenar el mes, al pintar…)
                        withTimeoutOrNull(if (msgError) 4000 else 1600) { snack.showSnackbar(msg, duration = SnackbarDuration.Indefinite) }
                        vm.consumeMessage()
                    }
                }
                // Atrás vuelve a la pestaña Mes. Ya en Mes no se atrapa: lo lleva Android, que así puede
                // enseñar su animación de salida (el gesto predictivo) en vez de pedir un segundo toque.
                // Con la barra de edición abierta la atrapa ella.
                BackHandler(enabled = tab != 0) { tab = 0 }
                val pending = ui.data?.swaps?.count { it.pending && it.hasReceiver } ?: 0
                val finance = ui.data?.flag("finance_enabled", false) == true && !ui.receptor
                val interinatos = ui.data?.flag("interinatos_beta", false) == true && !ui.receptor
                // un móvil que ha sido receptor no lleva cambios: los intercambios los organiza el original
                val cambios = !ui.receptor
                // la pestaña de los planes entregados solo existe si se encendió en los ajustes ocultos
                val entregas = ui.entregasOn && !ui.receptor
                val porMandar = if (entregas) dev.shifter.mobile.Entregas.pendientes(ui.entregas, java.time.LocalDate.now()).size else 0
                if (tab == 5 && !finance) tab = 0
                if (tab == 6 && !interinatos) tab = 0
                if (tab == 2 && !cambios) tab = 0
                if (tab == 7 && !entregas) tab = 0
                // con muchas pestañas las etiquetas se escriben más pequeñas para que quepan enteras
                val pestanas = 4 + (if (cambios) 1 else 0) + (if (finance) 1 else 0) + (if (interinatos) 1 else 0) +
                    (if (entregas) 1 else 0)
                androidx.compose.runtime.CompositionLocalProvider(
                    // nadie comparte ni exporta mientras no se encienda en los ajustes ocultos: al
                    // reinstalar (o al borrar los datos) vuelve a quedar apagado, no se activa solo
                    LocalReceptor provides !ui.shareUnlocked,
                    LocalTurnoHoy provides !ui.hideTodayShift,
                ) {
                Scaffold(
                    // con la barra de edición abierta el aviso sube por encima de ella, no la tapa
                    snackbarHost = {
                        SnackbarHost(snack, Modifier.padding(bottom = if (ui.editing) 140.dp else 0.dp)) { d ->
                            Snackbar(
                                d,
                                containerColor = if (msgError) MaterialTheme.colorScheme.errorContainer else SnackbarDefaults.color,
                                contentColor = if (msgError) MaterialTheme.colorScheme.onErrorContainer else SnackbarDefaults.contentColor,
                            )
                        }
                    },
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                            NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.DateRange, null) }, label = { NavLabel("Mes", pestanas) })
                            NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.Person, null) }, label = { NavLabel("Equipo", pestanas) })
                            NavigationBarItem(tab == 4, { tab = 4 }, { Icon(BarsIcon, null) }, label = { NavLabel("Resumen", pestanas) })
                            if (interinatos) NavigationBarItem(
                                tab == 6, { tab = 6 }, { Icon(ContractIcon, null) },
                                label = { NavLabel("Contratos", pestanas) },
                            )
                            if (cambios) NavigationBarItem(
                                tab == 2, { tab = 2 },
                                {
                                    BadgedBox(badge = { if (pending > 0) Badge { Text("$pending") } }) {
                                        Icon(SwapIcon, null)
                                    }
                                },
                                label = { NavLabel("Cambios", pestanas) },
                            )
                            if (finance) NavigationBarItem(tab == 5, { tab = 5 }, { Icon(MoneyIcon, null) }, label = { NavLabel("Finanzas", pestanas) })
                            if (entregas) NavigationBarItem(
                                tab == 7, { tab = 7 },
                                {
                                    BadgedBox(badge = { if (porMandar > 0) Badge { Text("$porMandar") } }) {
                                        Icon(Icons.Filled.Send, null)
                                    }
                                },
                                label = { NavLabel("Planes", pestanas) },
                            )
                            NavigationBarItem(tab == 3, { tab = 3 }, { Icon(Icons.Filled.Settings, null) }, label = { NavLabel("Más", pestanas) })
                        }
                    },
                ) { pad ->
                    Box(Modifier.padding(pad)) {
                        when (tab) {
                            0 -> CalendarScreen(ui, vm)
                            1 -> TeamScreen(ui, vm)
                            2 -> SwapsScreen(ui, vm)
                            4 -> StatsScreen(ui, vm)
                            6 -> dev.shifter.mobile.ui.InterinatosScreen(ui, vm)
                            5 -> dev.shifter.mobile.ui.FinanceScreen(ui, vm)
                            7 -> dev.shifter.mobile.ui.EntregasScreen(ui, vm)
                            else -> ManageScreen(ui, vm)
                        }
                    }
                }
                }
            }
        }
    }

    /** Lo que quedara por guardar se guarda al irse al fondo: el sistema puede matar la app ahí. */
    override fun onStop() {
        super.onStop()
        vm.flushSave()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePlanIntent(intent)
    }

    /** Tocar un archivo .shifter (o compartirlo con la app) lo ofrece para abrir. */
    private fun handlePlanIntent(intent: Intent?) {
        // QR de un mes: shifter://m/SHF1;… (lo abre la cámara del móvil)
        val link = intent?.data
        if (intent?.action == Intent.ACTION_VIEW && link?.scheme == "shifter" && link.host in setOf("m", "p")) {
            val text = Uri.decode(link.toString())
            if (link.host == "p") vm.offerPlanCode(text) else vm.offerMonthCode(text)
            return
        }
        val uri: Uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        } ?: return
        // solo archivos que otra app comparte (content://): un file:// podría apuntar a los datos privados de esta app
        if (uri.scheme != "content") return
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) { readPlanText(this@MainActivity, uri) }
            vm.offerPlan(text)
        }
    }
}

/** Mes recibido por QR: se dice a quién y qué días se ponen antes de tocar nada. */
@Composable
private fun MonthOfferDialog(plan: dev.shifter.mobile.MonthCode.Plan, vm: MainViewModel) {
    val nl2 = "\n\n"
    val target = vm.monthCodeTarget(plan)
    val mes = dev.shifter.mobile.ui.monthName(plan.month.month)
    AlertDialog(
        onDismissRequest = vm::dismissMonthCode,
        title = { Text("Mes de ${plan.name}") },
        text = {
            Text(
                buildString {
                    append("$mes ${plan.month.year} · ${plan.painted} días con turno." + nl2)
                    if (target == null) append("Abre un plan o sincroniza antes: este móvil todavía no tiene a nadie.")
                    else {
                        append("Se escribe en ${target.display}: cada día de ese mes queda como viene en el código y los demás se vacían. ")
                        append("Las asignaciones, el saldo y los cambios no se tocan.")
                        if (!target.name.equals(plan.name, ignoreCase = true)) append(nl2 + "⚠ Aquí no hay nadie llamado ${plan.name}: se aplicaría a ${target.display}.")
                    }
                },
            )
        },
        confirmButton = {
            if (target != null) TextButton(onClick = { vm.applyMonthCode() }) { Text("Poner el mes") }
        },
        dismissButton = { TextButton(onClick = vm::dismissMonthCode) { Text("Cancelar") } },
    )
}

/** Año o equipo recibido (QR, archivo o pegado): dice a quién, cuántos días y qué no se puede poner. */
@Composable
private fun PlanCodeOfferDialog(plan: dev.shifter.mobile.PlanCode.Plan, vm: MainViewModel) {
    val preview = remember(plan) { vm.planCodePreview(plan) }
    fun d(x: java.time.LocalDate) = "${x.dayOfMonth}/${x.monthValue}/${x.year}"
    AlertDialog(
        onDismissRequest = vm::dismissPlanCode,
        title = { Text(if (plan.people.size == 1) "Turnos de ${plan.people[0].name}" else "Turnos de ${plan.people.size} personas") },
        text = {
            androidx.compose.foundation.layout.Column(
                androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
            ) {
                Text("${d(plan.from)} – ${d(plan.to)} · ${plan.days} días")
                Spacer8()
                if (preview.total == 0 && preview.missing.isEmpty()) Text("Todo eso ya está igual en este móvil.")
                else {
                    Text("Se escribirían:")
                    preview.byPerson.filter { it.second > 0 }.forEach { (name, n) -> Text("· $name: $n días") }
                    preview.byPerson.filter { it.second == 0 }.forEach { (name, _) -> Text("· $name: ya está igual") }
                }
                if (preview.missing.isNotEmpty()) {
                    Spacer8()
                    Text("Se saltan (no están en este móvil): ${preview.missing.joinToString(", ")}")
                }
                if (preview.unknownShifts.isNotEmpty()) {
                    Spacer8()
                    Text("Turnos que este móvil no tiene: ${preview.unknownShifts.joinToString(", ")}")
                }
                Spacer8()
                Text("Cada día de ese tramo queda como viene en el código; los días sin turno se vacían. Las asignaciones, el saldo y los cambios no se tocan.")
            }
        },
        confirmButton = {
            if (preview.total > 0) TextButton(onClick = { vm.applyPlanCode() }) { Text("Poner ${preview.total} días") }
        },
        dismissButton = { TextButton(onClick = vm::dismissPlanCode) { Text("Cancelar") } },
    )
}

@Composable
private fun Spacer8() = androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(8.dp))

/** Al poner un asueto: nacional (se repite todos los años) o institucional (solo este año). */
@Composable
private fun AsuetoKindDialog(vm: MainViewModel) {
    AlertDialog(
        onDismissRequest = { vm.pickAsuetoKind(null) },
        title = { Text("¿Qué asueto es?") },
        text = { Text("El nacional se repite todos los años en la misma fecha. El institucional es solo de este año.") },
        confirmButton = { TextButton(onClick = { vm.pickAsuetoKind("NAC") }) { Text("Nacional") } },
        dismissButton = { TextButton(onClick = { vm.pickAsuetoKind("INST") }) { Text("Institucional") } },
    )
}

@Composable
private fun PlanOfferDialog(offer: PlanOffer, ui: UiState, vm: MainViewModel) {
    fun d(s: String?) = s?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }?.let { "${it.dayOfMonth}/${it.monthValue}/${it.year}" } ?: "—"
    // desde la 1.50 también se puede añadir con la PC puesta: los días entran como cambios normales
    val canAdd = !offer.pristine
    AlertDialog(
        onDismissRequest = vm::dismissPlan,
        title = { Text("Plan de ${offer.name}") },
        text = {
            Text(
                buildString {
                    append("${offer.days} días (${d(offer.from)} – ${d(offer.to)})")
                    if (offer.swaps > 0) append(" · ${offer.swaps} cambio${if (offer.swaps != 1) "s" else ""}")
                    if (offer.exportedAt.isNotEmpty()) append("\nCreado el ${offer.exportedAt}")
                    append("\n\n")
                    when {
                        !ui.standalone -> append("«Actualizar» pone estos días en tu calendario y los manda a la PC. «Reemplazar todo» desactiva la PC y sustituye los datos del móvil" + if (ui.pending > 0) " (se pierden ${ui.pending} cambios sin enviar)." else ".")
                        offer.pristine -> append("Se abre en este móvil y se puede ver sin PC" + (if (offer.readOnly == true) ". " else " y editar. ") + "Los asuetos del plan se aplican a todos.")
                        offer.updates -> append("«Actualizar» cambia los días que trae el plan; lo de antes y lo de después se queda como está. Los asuetos del plan se aplican a todos.")
                        else -> append("«Añadir» suma a ${offer.name} a las personas de este móvil; el resto no se toca. Los asuetos del plan se aplican a todos.")
                    }
                    // el plan puede dejar este móvil sin editar (o devolverle el lápiz)
                    if (offer.readOnly == true) append("\n\nViene marcado «solo mirar»: al abrirlo este móvil ve el plan pero ya no lo edita.")
                    if (offer.readOnly == false && ui.locked) append("\n\nEste plan le devuelve el lápiz a este móvil.")
                },
            )
        },
        confirmButton = {
            Row {
                if (!canAdd) {
                    TextButton(onClick = { vm.acceptPlan(replace = true) }) { Text(if (ui.standalone) "Abrir" else "Reemplazar") }
                } else {
                    TextButton(onClick = { vm.acceptPlan(replace = true) }) { Text("Reemplazar todo", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { vm.acceptPlan(replace = false) }) { Text(if (offer.updates) "Actualizar" else "Añadir") }
                }
            }
        },
        dismissButton = { TextButton(onClick = vm::dismissPlan) { Text("Cancelar") } },
    )
}

/** Hay versión nueva en GitHub: se avisa al abrir y se puede ir a descargarla. */
@androidx.compose.runtime.Composable
private fun UpdateDialog(version: String, receptor: Boolean, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Hay una versión nueva") },
        text = {
            Text(
                "Tienes la ${BuildConfig.VERSION_NAME} y está publicada la $version. " +
                    "Se descarga de GitHub y se instala encima de esta: no se pierde nada de lo que tengas.",
            )
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Updates.download(version, receptor))))
                onClose()
            }) { Text("Descargar") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text("Ahora no") } },
    )
}

/** Etiqueta de la barra inferior: con 6 pestañas (Finanzas activado) va más pequeña y en una línea. */
@androidx.compose.runtime.Composable
private fun NavLabel(text: String, pestanas: Int) {
    // con la letra del sistema al 130 % la etiqueta se cortaba a media palabra («Resumer»):
    // aquí crece solo hasta un 15 %, y si aun así no cabe se corta con puntos suspensivos
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale.coerceAtMost(1.15f))) {
        Text(
            text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            style = when {
                pestanas >= 7 -> MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, letterSpacing = 0.sp)
                pestanas == 6 -> MaterialTheme.typography.labelSmall
                else -> MaterialTheme.typography.labelMedium
            },
        )
    }
}
