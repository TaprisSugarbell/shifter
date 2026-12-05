package dev.shifter.mobile

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import dev.shifter.mobile.ui.dayName
import org.json.JSONArray
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.concurrent.thread

/** Perfil que muestra cada widget (se elige al añadirlo y con ⚙). */
object WidgetPrefs {
    private fun prefs(c: Context) = c.getSharedPreferences("shifter_widgets", Context.MODE_PRIVATE)
    fun person(c: Context, widgetId: Int): Int? = prefs(c).getInt("person_$widgetId", -1).takeIf { it >= 0 }
    fun setPerson(c: Context, widgetId: Int, personId: Int) = prefs(c).edit().putInt("person_$widgetId", personId).apply()
    fun clear(c: Context, widgetId: Int) = prefs(c).edit().remove("person_$widgetId").apply()
}

/** La misma base que ve la app: la última copia (de la PC o del archivo) + los cambios del móvil aún no enviados. */
object WidgetData {
    fun load(c: Context): ShifterState? {
        val store = Store(c)
        var st = store.loadBase()?.let { runCatching { ShifterState.parse(it) }.getOrNull() } ?: return null
        val ops = store.loadOutbox()?.let { t ->
            runCatching { JSONArray(t).let { a -> (0 until a.length()).map { Op.fromJson(a.getJSONObject(it)) } } }.getOrNull()
        }.orEmpty()
        for (op in ops) st = runCatching { Engine.run(st, op.method, op.path, op.body).first }.getOrElse { st }
        return st
    }
}

/**
 * Widget "Semana": 7 días desde hoy, o la semana del calendario si se desactiva en Más → Apariencia. Hoy va resaltado.
 * 4x1 por defecto; si se agranda muestra también la asignación y, en días con cambio aplicado, el turno de antes abajo.
 */
class WeekWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        thread {
            try { update(context, manager, appWidgetIds) } finally { pending.finish() }
        }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        val pending = goAsync()
        thread {
            try { update(context, manager, intArrayOf(appWidgetId)) } finally { pending.finish() }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WidgetPrefs.clear(context, it) }
    }

    companion object {
        private val DAY_IDS = listOf(R.id.d0, R.id.d1, R.id.d2, R.id.d3, R.id.d4, R.id.d5, R.id.d6)
        private val HEAD_IDS = listOf(R.id.d0_head, R.id.d1_head, R.id.d2_head, R.id.d3_head, R.id.d4_head, R.id.d5_head, R.id.d6_head)
        private val B1 = listOf(R.id.d0_b1, R.id.d1_b1, R.id.d2_b1, R.id.d3_b1, R.id.d4_b1, R.id.d5_b1, R.id.d6_b1)
        private val B1BG = listOf(R.id.d0_b1bg, R.id.d1_b1bg, R.id.d2_b1bg, R.id.d3_b1bg, R.id.d4_b1bg, R.id.d5_b1bg, R.id.d6_b1bg)
        private val S1 = listOf(R.id.d0_s1, R.id.d1_s1, R.id.d2_s1, R.id.d3_s1, R.id.d4_s1, R.id.d5_s1, R.id.d6_s1)
        private val B2 = listOf(R.id.d0_b2, R.id.d1_b2, R.id.d2_b2, R.id.d3_b2, R.id.d4_b2, R.id.d5_b2, R.id.d6_b2)
        private val B2BG = listOf(R.id.d0_b2bg, R.id.d1_b2bg, R.id.d2_b2bg, R.id.d3_b2bg, R.id.d4_b2bg, R.id.d5_b2bg, R.id.d6_b2bg)
        private val S2 = listOf(R.id.d0_s2, R.id.d1_s2, R.id.d2_s2, R.id.d3_s2, R.id.d4_s2, R.id.d5_s2, R.id.d6_s2)
        private const val MUTED = 0xFF9AA0A8.toInt()
        private const val EMPTY = 0xFF2A2E36.toInt()
        /** Inicial del día en español: L M X J V S D. */
        private val INITIAL = mapOf(
            DayOfWeek.MONDAY to "L", DayOfWeek.TUESDAY to "M", DayOfWeek.WEDNESDAY to "X", DayOfWeek.THURSDAY to "J",
            DayOfWeek.FRIDAY to "V", DayOfWeek.SATURDAY to "S", DayOfWeek.SUNDAY to "D",
        )

        /** Redibuja todos los widgets (la app lo llama al cambiar la base). */
        fun refreshAll(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, WeekWidget::class.java))
            if (ids.isNotEmpty()) thread { update(app, manager, ids) }
        }

        fun update(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val data = runCatching { WidgetData.load(context) }.getOrNull()
            ids.forEach { id ->
                val opts = manager.getAppWidgetOptions(id)
                val minH = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
                val maxH = opts?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0
                manager.updateAppWidget(id, build(context, data, id, if (minH > 0) minH else maxH))
            }
        }

        private fun contrast(color: Int): Int {
            val r = (color shr 16) and 0xFF; val g = (color shr 8) and 0xFF; val b = color and 0xFF
            return if ((0.299 * r + 0.587 * g + 0.114 * b) / 255 > 0.6) 0xFF1A1A1A.toInt() else 0xFFFFFFFF.toInt()
        }

        private fun RemoteViews.block(frame: Int, bg: Int, text: Int, label: String, color: Int, textColor: Int, sizeSp: Float) {
            setViewVisibility(frame, View.VISIBLE)
            setInt(bg, "setColorFilter", color) // tiñe la pastilla redondeada
            setTextViewText(text, label)
            setTextColor(text, textColor)
            setTextViewTextSize(text, TypedValue.COMPLEX_UNIT_SP, sizeSp)
        }

        private fun build(context: Context, data: ShifterState?, widgetId: Int, minHeightDp: Int): RemoteViews {
            val v = RemoteViews(context.packageName, R.layout.widget_week)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            v.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, widgetId, open, flags))
            val config = Intent(context, WidgetConfigActivity::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .setData(Uri.parse("shifter://widget/$widgetId")) // un PendingIntent distinto por widget
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            v.setOnClickPendingIntent(R.id.w_config, PendingIntent.getActivity(context, widgetId, config, flags))

            // El alto que informa el lanzador cambia mucho entre móviles (en HyperOS un 4x1 es más bajo que en
            // el Pixel), así que todo se mide con ese alto en vez de con dos tamaños fijos: así cabe en los dos.
            val h = if (minHeightDp > 0) minHeightDp else 72
            val tiny = h < 52            // tan bajo que la cabecera no cabe
            val compact = h < 88         // 4x1: letras más pequeñas y menos aire
            val tall = h >= 110          // 4x2 o más: nombre del día, tarea y turno de antes
            val dens = context.resources.displayMetrics.density
            fun px(dp: Float) = (dp * dens + 0.5f).toInt()
            v.setViewVisibility(R.id.w_header, if (tiny) View.GONE else View.VISIBLE)
            v.setViewPadding(R.id.widget_root, px(8f), px(if (compact) 3f else 6f), px(8f), px(if (compact) 4f else 8f))
            v.setViewPadding(R.id.w_header, px(4f), 0, px(2f), px(if (compact) 0f else 3f))
            v.setTextViewTextSize(R.id.w_title, TypedValue.COMPLEX_UNIT_SP, if (compact) 10f else 12f)
            v.setTextViewTextSize(R.id.w_sub, TypedValue.COMPLEX_UNIT_SP, if (compact) 9f else 11f)
            v.setTextViewTextSize(R.id.w_config, TypedValue.COMPLEX_UNIT_SP, if (compact) 11f else 13f)
            if (Build.VERSION.SDK_INT >= 31) {
                for (b in B1 + B2) v.setViewLayoutMargin(b, RemoteViews.MARGIN_TOP, if (compact) 1f else 3f, TypedValue.COMPLEX_UNIT_DIP)
            }

            val person = WidgetPrefs.person(context, widgetId)?.let { data?.person(it) }
            if (data == null || person == null) {
                v.setViewVisibility(R.id.w_header, View.VISIBLE)
                v.setTextViewText(R.id.w_title, "Shifter")
                v.setTextViewText(R.id.w_sub, "")
                v.setViewVisibility(R.id.w_week, View.GONE)
                v.setViewVisibility(R.id.w_empty, View.VISIBLE)
                v.setTextViewText(R.id.w_empty, if (data == null) "Abre Shifter para cargar un plan" else "Toca ⚙ para elegir el perfil")
                return v
            }
            v.setViewVisibility(R.id.w_week, View.VISIBLE)
            v.setViewVisibility(R.id.w_empty, View.GONE)

            val today = LocalDate.now()
            val start = if (Store(context).widgetFromToday) today else {
                val first = if (data.firstDayMonday) DayOfWeek.MONDAY else DayOfWeek.SUNDAY
                today.minusDays(((today.dayOfWeek.value - first.value + 7) % 7).toLong())
            }
            val end = start.plusDays(6)
            val weekendColor = ShifterState.parseColor(data.setting("weekend_letter_color", "#e74c3c"), 0xFFE74C3C).toInt()
            fun mon(d: LocalDate) = d.month.getDisplayName(TextStyle.SHORT, Locale("es")).trimEnd('.')
            v.setTextViewText(R.id.w_title, person.display)
            v.setTextViewText(
                R.id.w_sub,
                if (start.month == end.month) "${start.dayOfMonth}–${end.dayOfMonth} ${mon(end)}"
                else "${start.dayOfMonth} ${mon(start)} – ${end.dayOfMonth} ${mon(end)}",
            )

            val before = if (tall) data.appliedBefore(person.id) else emptyMap() // cambio aplicado: el turno de antes abajo
            for (i in 0 until 7) {
                val date = start.plusDays(i.toLong())
                val isToday = date == today
                val head = if (tall) "${dayName(date.dayOfWeek, short = true).take(3).trimEnd('.').uppercase()} ${date.dayOfMonth}"
                else "${INITIAL[date.dayOfWeek]} ${date.dayOfMonth}"
                v.setTextViewText(HEAD_IDS[i], head)
                v.setTextViewTextSize(HEAD_IDS[i], TypedValue.COMPLEX_UNIT_SP, if (compact) 9f else 11f)
                v.setViewPadding(HEAD_IDS[i], 0, px(if (compact) 0f else 2f), 0, px(if (compact) 1f else 2f))
                val weekend = date.dayOfWeek.value >= 6
                v.setTextColor(HEAD_IDS[i], if (weekend) weekendColor else if (isToday) 0xFFFFFFFF.toInt() else MUTED)
                v.setInt(HEAD_IDS[i], "setBackgroundResource", if (isToday) R.drawable.widget_today else R.drawable.widget_none)

                val list = data.of(person.id, date.toString())
                    .filter { data.shift(it.shiftId) != null }
                    .sortedWith(ShifterState.cellOrder(data))
                    .take(2)
                val size = if (tall) 16f else if (compact) 13f else 14f
                if (list.isEmpty()) {
                    v.block(B1[i], B1BG[i], S1[i], "–", EMPTY, MUTED, size)
                    v.setViewVisibility(B2[i], View.GONE)
                    continue
                }
                list.forEachIndexed { k, a ->
                    val s = data.shift(a.shiftId)!!
                    val color = s.color.toInt()
                    val task = a.task.trim()
                    val label = s.abbr + (if (a.isLead) "▲" else "") + (if (tall && task.isNotEmpty()) "\n$task" else "")
                    if (k == 0) v.block(B1[i], B1BG[i], S1[i], label, color, contrast(color), if (list.size == 2) size - 2 else size)
                    else v.block(B2[i], B2BG[i], S2[i], label, color, contrast(color), size - 2)
                }
                val old = before[date.toString()]?.firstOrNull()
                when {
                    list.size == 2 -> Unit
                    old != null -> {
                        val oc = old.color.toInt()
                        v.block(B2[i], B2BG[i], S2[i], old.abbr, oc, contrast(oc), size - 2)
                    }
                    else -> v.setViewVisibility(B2[i], View.GONE)
                }
            }
            return v
        }
    }
}
