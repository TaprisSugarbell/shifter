package dev.shifter.mobile

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Guarda el informe de un cierre inesperado para poder verlo después.
 *
 * Android no deja ver el error de una app que se cierra sola (no hay consola en el móvil), así que
 * se anota en un archivo: fecha, versión, cuántos cambios había sin enviar y el rastro del fallo.
 * Al volver a abrir, la app avisa y el informe se ve y se comparte en Más → «La app se cerró sola».
 */
object Crash {
    private const val FILE = "ultimo_fallo.txt"

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** Se llama una vez al arrancar. [estado] añade lo que se sepa en ese momento (cambios en cola…). */
    fun install(context: Context, estado: () -> String) {
        val app = context.applicationContext
        val previo = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { hilo, error ->
            runCatching {
                val cuando = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"))
                val cabecera = buildString {
                    append("Shifter ").append(BuildConfig.VERSION_NAME)
                    append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
                    append(cuando).append('\n')
                    append("Android ").append(android.os.Build.VERSION.RELEASE)
                    append(" · ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL).append('\n')
                    append("Hilo: ").append(hilo.name).append('\n')
                    append(runCatching(estado).getOrDefault("")).append("\n\n")
                }
                val rastro = java.io.StringWriter().also { error.printStackTrace(java.io.PrintWriter(it)) }.toString()
                file(app).writeText(cabecera + rastro.take(12_000))
            }
            previo?.uncaughtException(hilo, error)
        }
    }

    /** El informe guardado, o null si la app nunca se ha cerrado sola (o ya se borró). */
    fun read(context: Context): String? =
        runCatching { file(context).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() } }.getOrNull()

    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
