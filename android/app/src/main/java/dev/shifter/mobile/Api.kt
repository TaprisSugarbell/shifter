package dev.shifter.mobile

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ApiException(message: String, val offline: Boolean = false) : Exception(message)

/** Cliente mínimo sobre HttpURLConnection: sin OkHttp/Retrofit para que el APK sea ligero. */
class Api(private val baseUrl: String) {

    sealed interface SyncResult {
        data class Changed(val body: String, val etag: String?, val serverTime: Long?) : SyncResult
        data class NotModified(val serverTime: Long?) : SyncResult
    }

    /** Base completa de la PC (ETag: 304 sin cuerpo si nada cambió). Reintenta una vez si llega cortada. */
    suspend fun snapshot(etag: String?): SyncResult =
        try { checkBody(snapshotOnce(etag)) } catch (e: ApiException) { if (e.offline) checkBody(snapshotOnce(etag)) else throw e }

    /**
     * La base tiene que llegar entera y ser de Shifter. Si viene cortada (Wi-Fi flojo, la PC se durmió
     * a medias) se marca como «ofline» para que se reintente sola, sin avisos raros; si lo que contesta
     * esa dirección no es Shifter, eso sí se dice, que es cosa de la dirección guardada.
     */
    private fun checkBody(r: SyncResult): SyncResult {
        if (r is SyncResult.Changed) {
            val t = r.body.trim()
            if (!t.startsWith("{")) throw ApiException("En esa dirección no responde Shifter: revísala en Más → Conexión con la PC")
            if (!t.endsWith("}")) throw ApiException("La PC mandó la base cortada", offline = true)
        }
        return r
    }

    private suspend fun snapshotOnce(etag: String?): SyncResult = withContext(Dispatchers.IO) {
        val conn = open("/api/sync", "GET")
        try {
            conn.readTimeout = 30000
            if (etag != null) conn.setRequestProperty("If-None-Match", etag)
            val time = conn.getHeaderField("X-Server-Time")?.toLongOrNull()
            when (val code = conn.responseCode) {
                304 -> SyncResult.NotModified(time)
                200 -> SyncResult.Changed(conn.inputStream.bufferedReader().use { it.readText() }, conn.getHeaderField("ETag"), time)
                404 -> throw ApiException("La PC tiene una versión antigua de Shifter: actualízala a la 1.2")
                else -> throw ApiException("El servidor respondió $code")
            }
        } catch (e: IOException) {
            android.util.Log.w("Shifter", "snapshot", e)
            throw ApiException("PC no disponible", offline = true)
        } finally {
            conn.disconnect()
        }
    }

    sealed interface StateResult {
        data class Changed(val body: String, val etag: String?) : StateResult
        data object NotModified : StateResult
    }

    suspend fun state(year: Int, month: Int, etag: String?): StateResult = withContext(Dispatchers.IO) {
        val conn = open("/api/state?year=$year&month=$month&adjacent=1", "GET")
        try {
            if (etag != null) conn.setRequestProperty("If-None-Match", etag)
            when (val code = conn.responseCode) {
                304 -> StateResult.NotModified
                200 -> StateResult.Changed(conn.inputStream.bufferedReader().use { it.readText() }, conn.getHeaderField("ETag"))
                else -> throw ApiException("El servidor respondió $code")
            }
        } catch (e: IOException) {
            throw ApiException("Sin conexión con el servidor", offline = true)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        val conn = open(path, "GET")
        try {
            if (conn.responseCode != 200) throw ApiException("El servidor respondió ${conn.responseCode}")
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            throw ApiException("Sin conexión con el servidor", offline = true)
        } finally {
            conn.disconnect()
        }
    }

    /** Descarga binaria (exportar JSON/CSV/SQLite). */
    suspend fun download(path: String, target: File): Unit = withContext(Dispatchers.IO) {
        val conn = open(path, "GET")
        try {
            if (conn.responseCode != 200) throw ApiException("El servidor respondió ${conn.responseCode}")
            conn.inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
        } catch (e: IOException) {
            throw ApiException("Sin conexión con el servidor", offline = true)
        } finally {
            conn.disconnect()
        }
    }

    /** Subida multipart de un archivo (importar). */
    suspend fun upload(path: String, fileName: String, bytes: ByteArray): Unit = withContext(Dispatchers.IO) {
        val boundary = "----shifter" + System.nanoTime()
        val conn = open(path, "POST")
        try {
            conn.doOutput = true
            conn.readTimeout = 60000
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.outputStream.use { out ->
                val safeName = fileName.replace("\"", "")
                val crlf = "\r\n"
                val head = "--$boundary$crlf" +
                    "Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"$crlf" +
                    "Content-Type: application/octet-stream$crlf$crlf"
                out.write(head.toByteArray())
                out.write(bytes)
                out.write("$crlf--$boundary--$crlf".toByteArray())
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw ApiException(runCatching { JSONObject(text).optString("error") }.getOrNull()?.ifEmpty { null } ?: "Error $code")
            }
            conn.inputStream.close()
        } catch (e: IOException) {
            throw ApiException("Sin conexión con el servidor", offline = true)
        } finally {
            conn.disconnect()
        }
    }

    /** POST que devuelve el cuerpo JSON (sugerencias de cambio, vista previa). */
    suspend fun post(path: String, body: JSONObject): String = withContext(Dispatchers.IO) {
        val conn = open(path, "POST")
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw ApiException(runCatching { JSONObject(text).optString("error") }.getOrNull()?.ifEmpty { null } ?: "Error $code")
            text
        } catch (e: IOException) {
            throw ApiException("Sin conexión con el servidor", offline = true)
        } finally {
            conn.disconnect()
        }
    }

    /** POST/DELETE de una acción; el servidor valida las reglas y devuelve el estado o {"error": ...}. */
    suspend fun send(method: String, path: String, body: JSONObject? = null): Unit = withContext(Dispatchers.IO) {
        val conn = open(path, method)
        try {
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val msg = runCatching { JSONObject(text).optString("error") }.getOrNull()
                throw ApiException(msg?.ifEmpty { null } ?: "Error $code")
            }
            conn.inputStream.close()
        } catch (e: IOException) {
            throw ApiException("Sin conexión: el cambio no se guardó", offline = true)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(path: String, method: String): HttpURLConnection =
        (URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 4000
            readTimeout = 10000
            useCaches = false
            setRequestProperty("Accept", "application/json")
        }

    companion object {
        /** Acepta "192.168.1.10", "192.168.1.10:5050" o una URL completa. */
        fun normalize(input: String): String {
            var s = input.trim().trimEnd('/')
            if (s.isEmpty()) return s
            if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
            val hostPart = s.substringAfter("://")
            if (!hostPart.contains(':')) s += ":5050"
            return s
        }

        /** Las direcciones IPv4 del propio móvil (wifi, datos compartidos…), sin la de loopback. */
        private fun misDirecciones(): List<String> =
            runCatching {
                java.net.NetworkInterface.getNetworkInterfaces().toList()
                    .filter { it.isUp && !it.isLoopback }
                    .flatMap { it.inetAddresses.toList() }
                    .filterIsInstance<java.net.Inet4Address>()
                    .mapNotNull { it.hostAddress }
            }.getOrElse { emptyList() }

        /** ¿En esa dirección hay un Shifter? Se mira solo el principio de la página, no se baja entera. */
        private fun esShifter(host: String, port: Int): Boolean = try {
            java.net.Socket().use { sock ->
                sock.connect(java.net.InetSocketAddress(host, port), 400)
            }
            val conn = (URL("http://$host:$port/").openConnection() as HttpURLConnection).apply {
                connectTimeout = 1500; readTimeout = 1500; requestMethod = "GET"
            }
            try {
                conn.responseCode == 200 && CharArray(300).let { buf ->
                    val n = conn.inputStream.reader().read(buf)
                    n > 0 && String(buf, 0, n).contains("<title>Shifter")
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            false
        }

        /**
         * Busca la PC en la red en la que esté el móvil: prueba todas las direcciones del tramo con
         * ese puerto y se queda con la primera que conteste como Shifter. Al compartir datos desde el
         * teléfono la PC cae en un tramo distinto cada vez, así que escribirla a mano no sirve.
         */
        suspend fun findServer(port: Int = 5050): String? = withContext(Dispatchers.IO) {
            for (mia in misDirecciones()) {
                val tramo = mia.substringBeforeLast('.')
                val encontrada = coroutineScope {
                    val pruebas = (1..254).map { n ->
                        val host = "$tramo.$n"
                        async { if (host != mia && esShifter(host, port)) host else null }
                    }
                    pruebas.mapNotNull { it.await() }.firstOrNull()
                }
                if (encontrada != null) return@withContext "http://$encontrada:$port"
            }
            null
        }
    }
}

/** Ajustes y copia offline por mes (un archivo JSON por mes). */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("shifter", Context.MODE_PRIVATE)
    private val dir = File(context.filesDir, "cache").apply { mkdirs() }

    var serverUrl: String
        get() = prefs.getString("server", "").orEmpty()
        set(v) = prefs.edit().putString("server", v).apply()

    var personId: Int
        get() = prefs.getInt("person", -1)
        set(v) = prefs.edit().putInt("person", v).apply()

    /** "system", "dark" o "light" */
    var theme: String
        get() = prefs.getString("theme", "system").orEmpty()
        set(v) = prefs.edit().putString("theme", v).apply()

    /** Ajustes avanzados → «Nuevas estadísticas» (experimental). */
    var statsV2: Boolean
        get() = prefs.getBoolean("stats_v2", false)
        set(v) = prefs.edit().putBoolean("stats_v2", v).apply()

    /** Ajustes avanzados → «Pintar con patrones» (beta). */
    var patternsBeta: Boolean
        get() = prefs.getBoolean("patterns_beta", false)
        set(v) = prefs.edit().putBoolean("patterns_beta", v).apply()

    /** Los bloques más repetidos del equipo, para tenerlos también en un mes vacío. */
    var patternsAll: String
        get() = prefs.getString("patterns_all", "").orEmpty()
        set(v) = prefs.edit().putString("patterns_all", v).apply()

    /** Imagen del calendario al compartir: true = como se ve en la app, false = diseño de la web. */
    var shareAppLook: Boolean
        get() {
            // 1.50: pasa a ser lo de serie. Quien ya lo tenía elegido también estrena el nuevo
            // valor una sola vez; a partir de ahí manda lo que diga el interruptor.
            if (!prefs.getBoolean("share_look_1_50", false)) {
                prefs.edit().putBoolean("share_look_1_50", true).remove("share_app_look").apply()
            }
            return prefs.getBoolean("share_app_look", true)
        }
        set(v) = prefs.edit().putBoolean("share_app_look", v).apply()

    /** Este móvil ha sido receptor alguna vez: ya no vuelve a tener cambios, contratos ni exportar. */
    var wasReceptor: Boolean
        get() = prefs.getBoolean("was_receptor", false)
        set(v) = prefs.edit().putBoolean("was_receptor", v).apply()

    /** Cuándo se preguntó por última vez a GitHub si hay versión nueva. */
    var updateChecked: Long
        get() = prefs.getLong("update_checked", 0)
        set(v) = prefs.edit().putLong("update_checked", v).apply()

    /** La última versión vista en GitHub (vacío = ninguna). */
    var updateLatest: String
        get() = prefs.getString("update_latest", "") ?: ""
        set(v) = prefs.edit().putString("update_latest", v).apply()

    /** Un plan marcado «solo lectura» dejó este móvil sin editar. Solo lo quita otro plan del original. */
    var lockedByPlan: Boolean
        get() = prefs.getBoolean("locked_by_plan", false)
        set(v) = prefs.edit().putBoolean("locked_by_plan", v).apply()

    /** Equipo → Día: true = no se enseña la asignación (A, B, CD…) al lado de cada persona. */
    var hideDayTasks: Boolean
        get() {
            // 1.52: la asignación pasa a verse de serie, también en los móviles que ya la tenían
            // escondida; a partir de ahí manda lo que diga el interruptor.
            if (!prefs.getBoolean("day_tasks_1_52", false)) {
                prefs.edit().putBoolean("day_tasks_1_52", true).remove("hide_day_tasks").apply()
            }
            return prefs.getBoolean("hide_day_tasks", false)
        }
        set(v) = prefs.edit().putBoolean("hide_day_tasks", v).apply()

    /** Lista de planes entregados: se enciende manteniendo pulsada la versión, al final de Más. */
    var entregasOn: Boolean
        get() = prefs.getBoolean("entregas_on", false)
        set(v) = prefs.edit().putBoolean("entregas_on", v).apply()

    /** Ajustes ocultos: devolver compartir y exportar a un móvil que recibió un plan «solo mirar». */
    var shareUnlocked: Boolean
        get() = prefs.getBoolean("share_unlocked", false)
        set(v) = prefs.edit().putBoolean("share_unlocked", v).apply()

    /** Los planes entregados, en JSON (ver Entregas). Nunca sale de este móvil. */
    var entregas: String
        get() = prefs.getString("entregas", "") ?: ""
        set(v) = prefs.edit().putString("entregas", v).apply()

    /** Cambiar de persona: true = sin la pastilla «Hoy M» con el turno que tiene hoy cada una. */
    var hideTodayShift: Boolean
        get() = prefs.getBoolean("hide_today_shift", false)
        set(v) = prefs.edit().putBoolean("hide_today_shift", v).apply()

    /** Widget: true = empieza hoy y siguen los 6 días siguientes; false = la semana del calendario. */
    var widgetFromToday: Boolean
        get() = prefs.getBoolean("widget_from_today", true)
        set(v) = prefs.edit().putBoolean("widget_from_today", v).apply()

    var compareIds: Set<Int>
        get() = prefs.getString("compare", "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }.toSet()
        set(v) = prefs.edit().putString("compare", v.joinToString(",")).apply()

    var compareFree: Boolean
        get() = prefs.getBoolean("compareFree", false)
        set(v) = prefs.edit().putBoolean("compareFree", v).apply()

    var recents: List<Int>
        get() = prefs.getString("recents", "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }
        set(v) = prefs.edit().putString("recents", v.joinToString(",")).apply()

    /** Intervalo de Estadísticas (inicio, fin exclusivo); vacío = trimestre actual. */
    var statsInterval: Pair<String, String>?
        get() = prefs.getString("interval", null)?.split(",")?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
        set(v) = prefs.edit().putString("interval", v?.let { "${it.first},${it.second}" }).apply()

    // --- base propia del móvil ---
    private val db = File(context.filesDir, "db").apply { mkdirs() }

    fun loadBase(): String? = File(db, "base.json").takeIf { it.exists() }?.readText()
    fun saveBase(body: String) = atomic(File(db, "base.json"), body)
    fun loadOutbox(): String? = File(db, "outbox.json").takeIf { it.exists() }?.readText()
    fun saveOutbox(body: String) = atomic(File(db, "outbox.json"), body)
    fun clearBase() { File(db, "base.json").delete(); baseEtag = null }

    // --- copias de seguridad del móvil (sin PC): una cada 24 h, se guardan las últimas 14 ---
    private val snaps = File(db, "snapshots").apply { mkdirs() }

    fun snapshots(): List<File> = snaps.listFiles { f -> f.name.endsWith(".json") }?.sortedByDescending { it.lastModified() }.orEmpty()

    fun saveSnapshot(body: String, tag: String = "") {
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))
        atomic(File(snaps, "base_$stamp$tag.json"), body)
        snapshots().filter { !it.name.contains("_") || it.name.count { c -> c == '_' } <= 2 }.drop(14).forEach { it.delete() }
        snapshots().filter { it.name.count { c -> c == '_' } > 2 }.drop(10).forEach { it.delete() }
    }

    private fun atomic(f: File, body: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(body)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    var baseEtag: String?
        get() = prefs.getString("baseEtag", null)
        set(v) = prefs.edit().putString("baseEtag", v).apply()

    /** Diferencia hora PC − hora móvil (ms), para fechar los cambios con la hora de la PC. */
    var clockOffset: Long
        get() = prefs.getLong("clockOffset", 0)
        set(v) = prefs.edit().putLong("clockOffset", v).apply()

    var lastSync: Long
        get() = prefs.getLong("lastSync", 0)
        set(v) = prefs.edit().putLong("lastSync", v).apply()

    /** Cada cuánto sincronizar con la PC (segundos). */
    var syncEvery: Int
        get() = prefs.getInt("syncEvery", 60)
        set(v) = prefs.edit().putInt("syncEvery", v).apply()

    fun saveStats(body: String) = File(dir, "stats.json").writeText(body)
    fun loadStats(): String? = File(dir, "stats.json").takeIf { it.exists() }?.readText()

    private fun file(year: Int, month: Int) = File(dir, "state_%04d_%02d.json".format(year, month))

    fun load(year: Int, month: Int): Pair<String, Long>? {
        val f = file(year, month)
        return if (f.exists()) runCatching { f.readText() to f.lastModified() }.getOrNull() else null
    }

    fun save(year: Int, month: Int, body: String) {
        val f = file(year, month)
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(body)
        tmp.renameTo(f) || run { f.delete(); tmp.renameTo(f) }
    }

    fun clear() = dir.listFiles()?.forEach { it.delete() }
}
