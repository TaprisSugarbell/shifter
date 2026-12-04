package dev.shifter.mobile.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import dev.shifter.mobile.CompareMode
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.appliedBefore
import dev.shifter.mobile.hoursOf
import dev.shifter.mobile.matchScore
import dev.shifter.mobile.meetingDay
import dev.shifter.mobile.payDay
import java.time.DayOfWeek
import java.time.YearMonth

private fun col(hex: String, fallback: Long = 0xFF888888) = ShifterState.parseColor(hex, fallback).toInt()

private fun contrast(color: Int): Int {
    val r = (color shr 16) and 0xFF
    val g = (color shr 8) and 0xFF
    val b = color and 0xFF
    return if ((0.299 * r + 0.587 * g + 0.114 * b) / 255 > 0.6) col("#1a1a1a") else col("#ffffff")
}

private fun capName(name: String) = name.trim().replaceFirstChar { it.uppercase() }

/** Nombre del archivo como exportName()/exportSuffix() de la web: dueño + personas comparadas. */
fun calendarFileName(data: ShifterState, month: YearMonth, personId: Int, compareIds: Set<Int>): String {
    val owner = data.person(personId)?.name.orEmpty()
    val names = listOf(owner) + compareIds.mapNotNull { data.person(it)?.name }.filter { it.isNotEmpty() && it != owner }
    val suffix = names.filter { it.isNotEmpty() }.joinToString("-").replace(Regex("[^\\p{L}\\p{N}]+"), "_").trim('_').take(60)
    return "shifter_calendar_%04d-%02d".format(month.year, month.monthValue) + if (suffix.isNotEmpty()) "_$suffix" else ""
}

/**
 * Imagen del mes con el mismo diseño que buildCalendarCanvas() de la web: título, dueño centrado,
 * "Buscar turno/libres con: …", columna S1/horas, bloques de turno con asignación, contorno de fin de semana,
 * borde verde/amarillo/rojo de comparación, $ y ⚑, ⇄ de cambios.
 */
fun buildCalendarBitmap(
    data: ShifterState,
    month: YearMonth,
    personId: Int,
    compareIds: Set<Int>,
    compareMode: CompareMode,
    scale: Float = 2f,
): Bitmap {
    val first = if (data.firstDayMonday) DayOfWeek.MONDAY else DayOfWeek.SUNDAY
    val off = (month.atDay(1).dayOfWeek.value - first.value + 7) % 7
    val dim = month.lengthOfMonth()
    val rows = (off + dim + 6) / 7
    val cw = 130f; val ch = 84f; val hw = 30f; val margin = 20f; val weekw = 62f; val gap = 4f
    val dark = data.setting("theme", "dark") != "light"
    val bg = col(if (dark) "#14161a" else "#f4f5f7")
    val bg2 = col(if (dark) "#1d2026" else "#ffffff")
    val fg = col(if (dark) "#e8eaed" else "#20242c")
    val muted = col(if (dark) "#9aa0a8" else "#6a7078")
    val showTasks = data.setting("export_tasks") == "1"
    val compared = compareIds.filter { it != personId }.mapNotNull { data.person(it) }
    val titleH = if (compared.isNotEmpty()) 88f else 64f
    val width = margin * 2 + weekw + gap + 7 * cw + 6 * gap
    val height = margin * 2 + titleH + hw + gap + rows * (ch + gap)

    val bmp = Bitmap.createBitmap((width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.scale(scale, scale)
    c.drawColor(bg)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun text(s: String, x: Float, y: Float, size: Float, color: Int, weight: Int = Typeface.BOLD, align: Paint.Align = Paint.Align.LEFT) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size
        p.typeface = Typeface.create(Typeface.SANS_SERIF, weight)
        p.textAlign = align
        c.drawText(s, x, y, p)
    }

    text("${monthName(month.month)} ${month.year}", margin, margin + 24, 20f, fg)
    data.person(personId)?.let { text(capName(it.name), width / 2, margin + 44, 15f, fg, align = Paint.Align.CENTER) }
    if (compared.isNotEmpty()) {
        p.color = muted; p.strokeWidth = 1f; p.style = Paint.Style.STROKE
        c.drawLine(margin + 40, margin + 56, width - margin - 40, margin + 56, p)
        text(
            "${if (compareMode == CompareMode.Free) "Buscar libres con" else "Buscar turno con"}: ${compared.joinToString(", ") { capName(it.name) }}",
            width / 2, margin + 74, 12f, muted, align = Paint.Align.CENTER,
        )
    }

    val gridX = margin + weekw + gap
    val headerY = margin + titleH
    val letterColor = col(data.setting("weekend_letter_color", "#e74c3c"), 0xFFE74C3C)
    for (i in 0 until 7) {
        val dow = first.plus(i.toLong())
        val weekend = dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY
        text(dayName(dow, short = true).take(3).replaceFirstChar { it.uppercase() }, gridX + i * (cw + gap) + cw / 2, headerY + hw / 2 + 4, 12f,
            if (weekend) letterColor else muted, align = Paint.Align.CENTER)
    }

    val highlightWknd = data.flag("highlight_weekends")
    val showWeeks = data.flag("show_week_of_month")
    val showHours = data.flag("show_week_hours")
    val pay = data.payDay(month)?.toString()
    val meet = data.meetingDay(month).toString()
    val weekendBorder = col(data.setting("weekend_border_color", "#f1c40f"), 0xFFF1C40F)
    val swapDays = HashMap<String, Boolean>() // fecha -> aplicado
    data.swaps.filter { it.personA == personId || it.personB == personId }.forEach { sw ->
        if (sw.status == "pendiente" || sw.status == "aprobado") (sw.itemsA + sw.itemsB).forEach { swapDays[it.date] = sw.status == "aprobado" && swapDays[it.date] != false }
    }
    val before = data.appliedBefore(personId)
    val cellY = headerY + hw + gap
    for (r in 0 until rows) {
        val y = cellY + r * (ch + gap)
        var minutes = 0.0
        for (k in 0 until 7) {
            val d = r * 7 - off + k + 1
            if (d in 1..dim) minutes += data.of(personId, month.atDay(d).toString()).sumOf { data.hoursOf(it) } * 60
        }
        val lines = buildList {
            if (showWeeks) add("S${r + 1}")
            if (showHours) add("${Math.round(minutes / 60)}h")
        }
        lines.forEachIndexed { li, line -> text(line, margin + weekw / 2, y + ch / 2 - 6 + li * 14, 11f, muted, Typeface.NORMAL, Paint.Align.CENTER) }

        for (k in 0 until 7) {
            val day = r * 7 - off + k + 1
            if (day !in 1..dim) continue
            val x = gridX + k * (cw + gap)
            val date = month.atDay(day)
            val key = date.toString()
            val assigns = data.of(personId, key).filter { data.shift(it.shiftId) != null }
                .sortedWith(ShifterState.cellOrder(data))
            p.style = Paint.Style.FILL; p.color = bg2
            c.drawRect(x, y, x + cw, y + ch, p)
            // turno actual arriba; si hubo un cambio aplicado, el de antes abajo (como la web)
            val now = mtMerge(assigns.take(3).map { a -> data.shift(a.shiftId)!!.let { s -> Triple(s.abbr, s.color.toInt(), a.task) } }, data)
            val old = mtMerge(before[key].orEmpty().map { Triple(it.abbr, it.color.toInt(), "") }, data)
                .take((3 - now.size).coerceAtLeast(1))
            val blocks = now + old
            val bh = if (blocks.isEmpty()) ch else ch / blocks.size
            blocks.forEachIndexed { i, (abbr, sc, task) ->
                p.style = Paint.Style.FILL; p.color = sc
                c.drawRect(x, y + i * bh, x + cw, y + (i + 1) * bh, p)
                val size = when (blocks.size) { 1 -> 20f; 2 -> 15f; else -> 12f }
                text(abbr, x + cw / 2, y + i * bh + bh / 2 + 5, size, contrast(sc), Typeface.BOLD, Paint.Align.CENTER)
                if (showTasks && task.isNotEmpty()) {
                    p.textSize = 9f
                    val tw = p.measureText(task) + 8
                    p.style = Paint.Style.FILL; p.color = 0x38000000
                    c.drawRect(x + cw / 2 - tw / 2, y + i * bh + bh - 14, x + cw / 2 + tw / 2, y + i * bh + bh - 2, p)
                    text(task, x + cw / 2, y + i * bh + bh - 5, 9f, contrast(sc), Typeface.BOLD, Paint.Align.CENTER)
                }
            }
            p.style = Paint.Style.STROKE
            val weekend = date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
            if (highlightWknd && weekend) {
                p.color = weekendBorder; p.strokeWidth = 1.5f
                c.drawRect(x + 0.75f, y + 0.75f, x + cw - 0.75f, y + ch - 0.75f, p)
            }
            when (if (compared.isEmpty()) null else data.matchScore(personId, compareIds, key, compareMode)) {
                3 -> col("#2ecc71")
                2 -> col("#f1c40f")
                1 -> col("#e74c3c")
                else -> null
            }?.let { sc -> p.color = sc; p.strokeWidth = 3f; c.drawRect(x, y, x + cw, y + ch, p) }
            text("$day", x + 6, y + 16, 12f, if (blocks.isNotEmpty()) contrast(blocks[0].second) else fg)
            fun badge(color: String, symbol: String, size: Float) {
                p.style = Paint.Style.FILL; p.color = col(color)
                c.drawCircle(x + cw - 15, y + 15, 10f, p)
                text(symbol, x + cw - 15, y + 19, size, col("#1a1a1a"), Typeface.BOLD, Paint.Align.CENTER)
            }
            if (pay == key) badge("#f1c40f", "$", 12f)
            if (meet == key) badge("#a78bfa", "⚑", 11f)
            swapDays[key]?.let { applied ->
                val onBadge = pay == key || meet == key
                val icoX = if (onBadge) x + 10 else x + cw - 10
                val icoY = y + ch - 10
                p.textSize = 10f
                val pillW = p.measureText("⇄") + 12
                val rect = RectF(icoX - pillW / 2, icoY - 8, icoX + pillW / 2, icoY + 8)
                p.style = Paint.Style.FILL; p.color = col(if (applied) "#4da3ff" else "#ff9500")
                c.drawRoundRect(rect, 8f, 8f, p)
                p.style = Paint.Style.STROKE; p.color = 0x66000000; p.strokeWidth = 1f
                c.drawRoundRect(rect, 8f, 8f, p)
                text("⇄", icoX, icoY + 3.5f, 10f, col("#ffffff"), Typeface.BOLD, Paint.Align.CENTER)
            }
        }
    }
    return bmp
}

/** Mañana y Tarde del mismo día se dibujan como un solo bloque morado «M/T», igual que en el calendario. */
private fun mtMerge(blocks: List<Triple<String, Int, String>>, data: ShifterState): List<Triple<String, Int, String>> {
    val groupOf = { abbr: String -> data.shifts.firstOrNull { it.abbr == abbr }?.group.orEmpty() }
    val i = blocks.indexOfFirst { groupOf(it.first) == "mañana" }
    val j = blocks.indexOfFirst { groupOf(it.first) == "tarde" }
    if (i < 0 || j < 0) return blocks
    val task = listOf(blocks[i].third, blocks[j].third).filter { it.isNotBlank() }.joinToString("/")
    return blocks.filterIndexed { k, _ -> k != j }
        .map { if (groupOf(it.first) == "mañana") Triple("M/T", 0xFF7E57C2.toInt(), task) else it }
}
