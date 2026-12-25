package dev.shifter.mobile

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Mira en GitHub si hay una versión más nueva que la instalada. Solo lee la lista de etiquetas del
 * repositorio (unos 2 KB) y no manda nada del móvil: ni quién es, ni sus turnos, ni la dirección de
 * la PC. Funciona desde cualquier red, no hace falta estar en casa.
 */
object Updates {
    private const val TAGS = "https://api.github.com/repos/TaprisSugarbell/shifter/tags?per_page=30"

    /** Página con todas las versiones (por si falla el enlace directo). */
    const val PAGE = "https://github.com/TaprisSugarbell/shifter/releases"

    /**
     * La APK que le toca a ESTE móvil: la de solo mirar si es receptor, la completa si no. Las dos
     * llevan el mismo paquete, así que la que se baje se instala encima de la que hay y el móvil
     * conserva su plan. Los archivos se llaman siempre igual en cada versión publicada.
     */
    fun download(version: String, receptor: Boolean): String {
        val v = version.removePrefix("v")
        val archivo = if (receptor) "Shifter-Receptor-$v.apk" else "Shifter-$v.apk"
        return "https://github.com/TaprisSugarbell/shifter/releases/download/v$v/$archivo"
    }

    /**
     * Baja la APK que le toca a este móvil y abre el instalador de Android, sin pasar por el
     * navegador. Devuelve el aviso que hay que enseñar, o null si todo fue bien. Si falla la
     * descarga abre la página de GitHub para bajarla a mano.
     */
    suspend fun instalar(ctx: Context, version: String, receptor: Boolean, progreso: (Int) -> Unit): String? {
        // desde Android 8 cada app pide por su cuenta el permiso de instalar: sin él no se puede ni empezar
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            abrir(ctx, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")))
            return "Permite instalar desde Shifter y vuelve a tocar «instalar»"
        }
        val destino = File(ctx.cacheDir, "updates/Shifter-${version.removePrefix("v")}.apk")
        val fallo = withContext(Dispatchers.IO) {
            runCatching {
                destino.parentFile?.mkdirs()
                val con = (URL(download(version, receptor)).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", "Shifter-Android")
                }
                try {
                    check(con.responseCode == 200) { "GitHub respondió ${con.responseCode}" }
                    val total = con.contentLength.toLong()
                    var leido = 0L
                    destino.outputStream().use { salida ->
                        con.inputStream.use { entrada ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = entrada.read(buf)
                                if (n < 0) break
                                salida.write(buf, 0, n)
                                leido += n
                                if (total > 0) progreso(((leido * 100) / total).toInt())
                            }
                        }
                    }
                    check(leido > 0) { "archivo vacío" }
                } finally {
                    con.disconnect()
                }
            }.exceptionOrNull()
        }
        if (fallo != null) {
            destino.delete()
            abrir(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(PAGE)))
            return "No se pudo descargar: te abro GitHub"
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", destino)
        abrir(
            ctx,
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
        return null
    }

    private fun abrir(ctx: Context, intent: Intent) {
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Cada cuánto se pregunta (una vez al día basta y no gasta datos). */
    const val EVERY_MS = 24 * 60 * 60 * 1000L

    /** La versión publicada más alta si es mayor que [actual]; null si no hay nada nuevo o falla la red. */
    suspend fun newerThan(actual: String): String? = ultima()?.takeIf { isNewer(it, actual) }

    /** La versión publicada más alta, o null si no se pudo preguntar (sin red, GitHub caído…). */
    suspend fun ultima(): String? = withContext(Dispatchers.IO) {
        val body = runCatching {
            (URL(TAGS).openConnection() as HttpURLConnection).run {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Shifter-Android") // GitHub rechaza las peticiones sin esto
                try {
                    if (responseCode == 200) inputStream.bufferedReader().use { it.readText() } else null
                } finally {
                    disconnect()
                }
            }
        }.getOrNull() ?: return@withContext null
        val tags = runCatching { JSONArray(body) }.getOrNull() ?: return@withContext null
        (0 until tags.length()).mapNotNull { tags.optJSONObject(it)?.optString("name") }
            .filter { it.matches(Regex("v?\\d+(\\.\\d+)*")) }
            .maxByOrNull(::key)
            ?.removePrefix("v")
    }

    /** ¿[nueva] es posterior a [actual]? */
    fun isNewer(nueva: String, actual: String) = key(nueva) > key(actual)

    /** «1.50» → 1_050_000: así 1.9 es menor que 1.10, al revés que comparando letra a letra. */
    private fun key(v: String): Long {
        val p = v.removePrefix("v").split(".", "-").map { it.takeWhile(Char::isDigit).toLongOrNull() ?: 0L }
        return (0..2).fold(0L) { acc, i -> acc * 1000 + (p.getOrNull(i) ?: 0L) }
    }
}
