package dev.shifter.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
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
import dev.shifter.mobile.ui.BarsIcon
import dev.shifter.mobile.ui.CalendarScreen
import dev.shifter.mobile.ui.ManageScreen
import dev.shifter.mobile.ui.StatsScreen
import dev.shifter.mobile.ui.SettingsScreen
import dev.shifter.mobile.ui.ShifterTheme
import dev.shifter.mobile.ui.SwapsScreen
import dev.shifter.mobile.ui.TeamScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Sincroniza solo con la app visible (sin trabajo en segundo plano) y una última vez al salir.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { vm.syncLoop() } }
        lifecycle.addObserver(androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vm.syncNow() })
        setContent {
            val ui by vm.ui.collectAsStateWithLifecycle()
            ShifterTheme(ui.theme) {
                if (ui.serverUrl.isEmpty()) {
                    Scaffold { pad -> Box(Modifier.padding(pad)) { SettingsScreen(ui, vm, onboarding = true) } }
                    return@ShifterTheme
                }
                var tab by rememberSaveable { mutableIntStateOf(0) }
                val snack = remember { SnackbarHostState() }
                LaunchedEffect(ui.message) {
                    ui.message?.let {
                        vm.consumeMessage()
                        snack.showSnackbar(it)
                    }
                }
                val pending = ui.data?.swaps?.count { it.pending && it.hasReceiver } ?: 0
                Scaffold(
                    snackbarHost = { SnackbarHost(snack) },
                    bottomBar = {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                            NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.DateRange, null) }, label = { Text("Mes") })
                            NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.Person, null) }, label = { Text("Equipo") })
                            NavigationBarItem(tab == 4, { tab = 4 }, { Icon(BarsIcon, null) }, label = { Text("Resumen") })
                            NavigationBarItem(
                                tab == 2, { tab = 2 },
                                {
                                    BadgedBox(badge = { if (pending > 0) Badge { Text("$pending") } }) {
                                        Icon(Icons.Filled.Refresh, null)
                                    }
                                },
                                label = { Text("Cambios") },
                            )
                            NavigationBarItem(tab == 3, { tab = 3 }, { Icon(Icons.Filled.Settings, null) }, label = { Text("Más") })
                        }
                    },
                ) { pad ->
                    Box(Modifier.padding(pad)) {
                        when (tab) {
                            0 -> CalendarScreen(ui, vm)
                            1 -> TeamScreen(ui, vm)
                            2 -> SwapsScreen(ui, vm)
                            4 -> StatsScreen(ui, vm)
                            else -> ManageScreen(ui, vm)
                        }
                    }
                }
            }
        }
    }
}
