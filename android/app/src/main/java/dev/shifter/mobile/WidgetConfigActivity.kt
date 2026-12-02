package dev.shifter.mobile

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.shifter.mobile.ui.Avatar
import dev.shifter.mobile.ui.ShifterTheme

/** Se abre al añadir el widget "Semana" (y con su ⚙): pide qué perfil mostrar. */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // si se sale sin elegir, el sistema no añade el widget
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()

        val data = WidgetData.load(this)
        val current = WidgetPrefs.person(this, widgetId)
        val people = data?.people.orEmpty().sortedWith(
            compareBy({ !it.isPrimary }, { !it.pinned }, { it.pinOrder }, { it.display.lowercase() }),
        )
        setContent {
            ShifterTheme(Store(this).theme) {
                Scaffold { pad ->
                    Column(Modifier.fillMaxSize().padding(pad).padding(16.dp)) {
                        Text("Widget Semana", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "¿Qué perfil muestra el widget?",
                            Modifier.padding(top = 4.dp, bottom = 12.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (data == null) {
                            Text("Primero abre Shifter y sincroniza con la PC una vez.")
                            Button(onClick = { finish() }, modifier = Modifier.padding(top = 16.dp)) { Text("Cerrar") }
                            return@Column
                        }
                        LazyColumn {
                            items(people, key = { it.id }) { p ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { choose(widgetId, p.id) }.padding(vertical = 12.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Avatar(p, 32)
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        p.display + if (p.display != p.name) " (${p.name})" else "",
                                        Modifier.weight(1f),
                                        fontWeight = if (p.id == current) FontWeight.Bold else FontWeight.Normal,
                                    )
                                    if (p.id == current) Text("✓", color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun choose(widgetId: Int, personId: Int) {
        WidgetPrefs.setPerson(this, widgetId, personId)
        WeekWidget.update(this, AppWidgetManager.getInstance(this), intArrayOf(widgetId))
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }
}
