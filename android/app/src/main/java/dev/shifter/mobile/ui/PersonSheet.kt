package dev.shifter.mobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shifter.mobile.Person
import dev.shifter.mobile.ShifterState
import java.text.Normalizer
import java.time.LocalDate

/**
 * Persona activa: la misma pastilla en todas las pestañas (la de Mes), con su color, avatar y
 * nombre. Al tocarla se elige otra.
 */
@Composable
fun PersonButton(person: Person, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = person.color.toColor()
    Surface(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(16.dp),
        color = c.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, c.copy(alpha = 0.55f)),
    ) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(person, 32)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    person.display + if (person.emoji.isNotEmpty()) " ${person.emoji}" else "",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (person.nick.isNotBlank() && person.nick != person.name) {
                    Text(person.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
            Icon(Icons.Filled.KeyboardArrowDown, "Cambiar persona", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun norm(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()

/**
 * Elegir persona con buscador, recientes y fijados.
 * [multi] = elegir a quién comparar (casillas); si no, un toque cambia la persona activa y cierra.
 */
@Composable
fun PersonSheet(
    data: ShifterState,
    activeId: Int?,
    recents: List<Int>,
    multi: Boolean,
    selected: Set<Int>,
    onPick: (Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    title: String? = null,
) {
    var query by remember { mutableStateOf("") }
    val today = LocalDate.now().toString()
    val all = remember(data, multi, activeId) {
        data.people.filter { !multi || it.id != activeId }
            .sortedWith(compareBy({ !it.isPrimary }, { !it.pinned }, { it.pinOrder }, { norm(it.display) }))
    }
    val q = norm(query.trim())
    val shown = if (q.isEmpty()) all else all.filter { norm(it.display).contains(q) || norm(it.name).contains(q) }
    val recentPeople = recents.mapNotNull { id -> all.firstOrNull { it.id == id } }.filter { multi || it.id != activeId }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title ?: if (multi) "Comparar con…" else "Ver calendario de…", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (multi && selected.isNotEmpty()) TextButton(onClick = onClear) { Text("Quitar todos") }
                if (multi) TextButton(onClick = onDismiss) { Text("Listo") }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                placeholder = { Text("Buscar por nombre o apodo") },
                singleLine = true,
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        if (q.isEmpty() && recentPeople.isNotEmpty()) {
            Text(
                "RECIENTES",
                Modifier.padding(start = 20.dp, top = 16.dp, bottom = 8.dp),
                style = captionStyle,
                color = MaterialTheme.colorScheme.primary,
            )
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(recentPeople, key = { it.id }) { p ->
                    val on = if (multi) p.id in selected else p.id == activeId
                    Column(
                        Modifier.width(64.dp).clip(RoundedCornerShape(12.dp)).clickable { onPick(p.id) }.padding(4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box {
                            Avatar(p, 44)
                            if (on) {
                                Box(
                                    Modifier.align(Alignment.BottomEnd).size(18.dp).clip(RoundedCornerShape(50))
                                        .background(MaterialTheme.colorScheme.primary),
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Filled.Check, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onPrimary) }
                            }
                        }
                        Text(p.display, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        LazyColumn(Modifier.heightIn(max = 520.dp), contentPadding = PaddingValues(bottom = 24.dp, top = 8.dp)) {
            items(shown, key = { it.id }) { p ->
                val on = if (multi) p.id in selected else p.id == activeId
                val todayShift = data.of(p.id, today).mapNotNull { data.shift(it.shiftId) }.sortedBy { it.isOff }.firstOrNull()
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(p.id) }.padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(p, 36)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            p.display + if (p.emoji.isNotEmpty()) " ${p.emoji}" else "",
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                        val sub = listOfNotNull(
                            p.name.takeIf { it != p.display },
                            "principal".takeIf { p.isPrimary },
                            "fijado".takeIf { p.pinned && !p.isPrimary },
                        ).joinToString(" · ")
                        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (todayShift != null && dev.shifter.mobile.LocalTurnoHoy.current) {
                        val bg = todayShift.color.toColor()
                        Text(
                            "Hoy ${todayShift.abbr}",
                            Modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
                            color = contrastOn(bg),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    if (multi) Checkbox(checked = on, onCheckedChange = { onPick(p.id) })
                    else if (on) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (shown.isEmpty()) {
                item { Text("Nadie coincide con “$query”", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
