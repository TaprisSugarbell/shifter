package dev.shifter.mobile.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Graba lo que dibuja este nodo (con fondo) en [layer] para poder exportarlo como imagen. */
@Composable
fun Modifier.capturable(layer: GraphicsLayer): Modifier {
    val bg = MaterialTheme.colorScheme.background
    return this
        .drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
        .background(bg)
}

/** Exporta la captura de pantalla a PNG y abre el menú de compartir del sistema. */
suspend fun shareCapture(context: Context, layer: GraphicsLayer, name: String) =
    sharePng(context, layer.toImageBitmap().asAndroidBitmap(), name)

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
    context.startActivity(Intent.createChooser(send, "Compartir imagen").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
