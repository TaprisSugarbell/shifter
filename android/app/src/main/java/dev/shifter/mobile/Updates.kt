package dev.shifter.mobile

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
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
