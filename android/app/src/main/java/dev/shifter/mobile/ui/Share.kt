package dev.shifter.mobile.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Graba lo que dibuja este nodo (con fondo) en [layer] para poder exportarlo como imagen.
 *
 * Solo mientras [record]: grabarlo siempre dibujaba el mes dos veces en cada fotograma (una en la
 * capa y otra en pantalla), y eso se notaba al abrir y cerrar la barra y al desplazar.
 */
@Composable
fun Modifier.capturable(layer: GraphicsLayer, record: Boolean): Modifier {
    val bg = MaterialTheme.colorScheme.background
    return this
        .drawWithContent {
            if (!record) return@drawWithContent drawContent()
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
        .background(bg)
}

/** Imagen a la espera de confirmarse en la vista previa (la muestra SharePreviewDialog en MainActivity). */
object SharePreview {
    var pending by mutableStateOf<Pair<Bitmap, String>?>(null)
    fun show(bitmap: Bitmap, name: String) { pending = bitmap to name }
}

/**
 * Captura lo que se ve y la ofrece en la vista previa antes de compartir. Con [header] se le pone
 * arriba la misma cabecera que la imagen con el diseño de la web (el mes, el dueño y el modo), que
 * en la app vive fuera de lo que se captura.
 */
suspend fun shareCapture(
    context: Context,
    layer: GraphicsLayer,
    name: String,
    header: ShareHeader? = null,
) {
    val shot = layer.toImageBitmap().asAndroidBitmap()
    val bitmap = if (header == null) shot else withContext(Dispatchers.Default) {
        runCatching { withShareHeader(shot, context.resources.displayMetrics.density, header) }.getOrDefault(shot)
    }
    SharePreview.show(bitmap, name)
}

/** Vista previa antes del menú de compartir: se ve la imagen tal cual y se confirma o se cancela. */
@Composable
fun SharePreviewDialog() {
    val (bitmap, name) = SharePreview.pending ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    AlertDialog(
        onDismissRequest = { SharePreview.pending = null },
        title = { Text("Vista previa") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Image(
                    image, "Imagen a compartir",
                    Modifier.fillMaxWidth().heightIn(max = 560.dp).clip(RoundedCornerShape(8.dp)),
                    contentScale = ContentScale.Fit,
                )
                Text(
                    "${bitmap.width} × ${bitmap.height} px",
                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            // se cierra después de abrir el menú: cerrar antes cancelaría esta corrutina (vive con el diálogo)
            var busy by remember { mutableStateOf(false) }
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { try { sharePng(context, bitmap, name) } finally { SharePreview.pending = null } }
            }) { Text(if (busy) "Abriendo…" else "Compartir") }
        },
        dismissButton = { TextButton(onClick = { SharePreview.pending = null }) { Text("Cancelar") } },
    )
}

/** Guarda el PNG en caché y abre el menú de compartir (WhatsApp, Drive, Galería…). */
suspend fun sharePng(context: Context, bitmap: Bitmap, name: String) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        File(dir, "${name.replace(Regex("[^\\p{L}\\p{N}_.-]+"), "_")}.png").also { f ->
            f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(name, uri) // miniatura también en el menú del sistema
    context.startActivity(Intent.createChooser(send, "Compartir imagen").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
