package dev.shifter.mobile

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle

/**
 * Atajo «Añadir widget» (mantener pulsado el icono, o desde Más): pide al launcher que coloque el widget
 * Semana. Algunos launchers (Xiaomi) no muestran los widgets de la app al mantener pulsado el icono;
 * así se añade sin buscarlo en la lista. Si el launcher no lo permite, explica cómo hacerlo a mano.
 */
class PinWidgetActivity : Activity() {
    private var receiver: BroadcastReceiver? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return finish()
        // espera el aviso de WidgetPinnedReceiver para decir dónde quedó (los Toast se bloquean si la app no
        // tiene notificaciones, como pasa en Xiaomi)
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = showAdded(i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
        }
        val filter = android.content.IntentFilter(ACTION_PINNED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(receiver, filter)
        if (!requestPin(this)) {
            dialog("No se puede añadir desde aquí", "Tu pantalla de inicio no lo permite: mantén pulsado un hueco de la pantalla de inicio > Widgets > Shifter.")
            return
        }
        // si en 2 min no llega nada (se canceló), se cierra sola
        handler.postDelayed({ if (!isFinishing) finish() }, 120_000)
    }

    private fun showAdded(widgetId: Int) {
        handler.removeCallbacksAndMessages(null)
        val who = WidgetPrefs.person(this, widgetId)?.let { p -> WidgetData.load(this)?.person(p)?.display }
        val d = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Widget añadido")
            .setMessage(
                "Muestra " + (who ?: "un perfil") + ". Si no lo ves en esta página, está en la última página de la pantalla " +
                    "de inicio (Xiaomi lo pone en el primer hueco libre). Puedes moverlo manteniéndolo pulsado.",
            )
            .setPositiveButton("Listo") { _, _ -> finish() }
            .setOnCancelListener { finish() }
        if (widgetId != -1) d.setNeutralButton("Elegir perfil") { _, _ ->
            startActivity(Intent(this, WidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
            finish()
        }
        d.show()
    }

    private fun dialog(title: String, msg: String) {
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setMessage(msg)
            .setPositiveButton("Entendido") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        receiver?.let { runCatching { unregisterReceiver(it) } }
        super.onDestroy()
    }

    companion object {
        const val ACTION_PINNED = "dev.shifter.mobile.WIDGET_PINNED"

        /** true si el launcher aceptó la petición (luego pregunta al usuario y abre la elección de perfil). */
        fun requestPin(activity: Activity): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
            val mgr = activity.getSystemService(AppWidgetManager::class.java) ?: return false
            if (!mgr.isRequestPinAppWidgetSupported) return false
            // al quedar puesto, el sistema avisa a WidgetPinnedReceiver con el id del widget nuevo
            val cb = PendingIntent.getBroadcast(
                activity, 0, Intent(activity, WidgetPinnedReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
            )
            return runCatching { mgr.requestPinAppWidget(ComponentName(activity, WeekWidget::class.java), null, cb) }.getOrDefault(false)
        }
    }
}

/**
 * Widget añadido con el atajo. Xiaomi (HyperOS) lo pone sin preguntar en el primer hueco libre, a veces en la
 * última página, y sin pasar por la elección de perfil: se le asigna el perfil que se ve en la app (o el principal)
 * para que no quede vacío, y la pantalla del atajo dice dónde buscarlo. Con ⚙ se cambia el perfil.
 */
class WidgetPinnedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        if (WidgetPrefs.person(context, id) == null) {
            val data = WidgetData.load(context)
            val pid = Store(context).personId.takeIf { p -> data?.people?.any { it.id == p } == true } ?: data?.primary?.id
            if (pid != null) WidgetPrefs.setPerson(context, id, pid)
        }
        WeekWidget.update(context, AppWidgetManager.getInstance(context), intArrayOf(id))
        context.sendBroadcast(Intent(PinWidgetActivity.ACTION_PINNED).setPackage(context.packageName)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
    }
}
