package dev.shifter.mobile.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import dev.shifter.mobile.MainViewModel
import dev.shifter.mobile.MonthCode
import dev.shifter.mobile.Qr
import kotlinx.coroutines.launch
import java.time.YearMonth

/** Dibuja la matriz del QR en blanco y negro, con su margen (sin margen no se lee). */
fun qrBitmap(matrix: Array<BooleanArray>, scale: Int = 10, quiet: Int = 4): Bitmap {
    val n = matrix.size + quiet * 2
    val bmp = Bitmap.createBitmap(n * scale, n * scale, Bitmap.Config.ARGB_8888)
    val pixels = IntArray(n * scale * n * scale)
    for (y in 0 until n * scale) for (x in 0 until n * scale) {
        val r = y / scale - quiet
        val c = x / scale - quiet
        val dark = r in matrix.indices && c in matrix.indices && matrix[r][c]
        pixels[y * n * scale + x] = if (dark) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }
    bmp.setPixels(pixels, 0, n * scale, 0, 0, n * scale, n * scale)
    return bmp
}

/**
 * QR del mes de una persona: el otro móvil lo lee con su cámara y Shifter le ofrece ponerlo.
 * Va aparte del plan .shifter: esto es solo «qué turno toca cada día» de un mes.
 */
@Composable
fun MonthQrDialog(vm: MainViewModel, code: String, link: String, title: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bitmap = remember(link) { runCatching { qrBitmap(Qr.encode(link), scale = if (link.length > 300) 6 else 10) }.getOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                if (bitmap == null) {
                    Text("Eso no cabe en un QR. Usa el archivo o comparte el plan (.shifter) en su lugar.")
                } else {
                    Image(bitmap.asImageBitmap(), "QR del mes", Modifier.size(260.dp))
                    Text(
                        "Con la cámara del otro móvil: al leerlo, Shifter pregunta si pone ese mes. " +
                            "Si la cámara no abre la app, copia el código y pégalo allí en «Pegar un código».",
                        Modifier.padding(top = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        code,
                        Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (bitmap != null) TextButton(onClick = {
                scope.launch { sharePng(context, bitmap, title.replace(" ", "_")) }
            }) { Text("Compartir imagen") }
        },
        dismissButton = {
            Row {
                if (bitmap != null) TextButton(onClick = {
                    val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("Shifter", code))
                    vm.toast("Código copiado")
                }) { Text("Copiar código") }
                TextButton(onClick = onDismiss) { Text("Cerrar") }
            }
        },
    )
}

/** Diálogo de «Pegar un código»: se escribe o pega el texto del QR. */
@Composable
fun PasteCodeDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pegar un código") },
        text = {
            Column {
                Text(
                    "El texto que acompaña a un QR: un mes (${MonthCode.PREFIX}) o un año o equipo (${dev.shifter.mobile.PlanCode.PREFIX}).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                androidx.compose.material3.OutlinedTextField(
                    text, { text = it }, label = { Text("Código") },
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank(), onClick = {
                val ok = if (dev.shifter.mobile.PlanCode.looksLike(text)) vm.offerPlanCode(text) else vm.offerMonthCode(text)
                if (ok) onDismiss()
            }) { Text("Ver") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Elegir el mes del QR: ‹ diciembre 2026 ›. */
@Composable
fun MonthPicker(month: YearMonth, onChange: (YearMonth) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        OutlinedButton(onClick = { onChange(month.minusMonths(1)) }, modifier = Modifier.height(40.dp)) { Text("‹") }
        Spacer(Modifier.size(10.dp))
        Text("${monthName(month.month)} ${month.year}", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.size(10.dp))
        OutlinedButton(onClick = { onChange(month.plusMonths(1)) }, modifier = Modifier.height(40.dp)) { Text("›") }
    }
}

/** Elegir el año: ‹ 2027 ›. */
@Composable
fun YearPicker(year: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        OutlinedButton(onClick = { onChange(year - 1) }, modifier = Modifier.height(40.dp)) { Text("‹") }
        Spacer(Modifier.size(10.dp))
        Text("$year", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.size(10.dp))
        OutlinedButton(onClick = { onChange(year + 1) }, modifier = Modifier.height(40.dp)) { Text("›") }
    }
}
