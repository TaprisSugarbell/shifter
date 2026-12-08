package dev.shifter.mobile.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import dev.shifter.mobile.CompareMode
import dev.shifter.mobile.ShifterState
import dev.shifter.mobile.appliedBefore
import dev.shifter.mobile.dayHours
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

/** En las imágenes va el nombre de verdad: sin apodo y sin emojis. */
private val emojis = Regex("[\\p{So}\\p{Cs}\\uFE0F\\u200D]")
private fun capName(name: String) = emojis.replace(name, "").trim().replaceFirstChar { it.uppercase() }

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
            if (d in 1..dim) minutes += data.dayHours(personId, month.atDay(d).toString()) * 60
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
            val now = mtMerge(assigns.take(3).map { a -> data.shift(a.shiftId)!!.let { s -> Triple(s.abbr, s.color.toInt(), dev.shifter.mobile.shownTask(s.group, a.task)) } }, data)
            val old0 = mtMerge(before[key].orEmpty().map { Triple(it.abbr, it.color.toInt(), "") }, data)
                .take((3 - now.size).coerceAtLeast(1))
            // en un día de un cambio la asignación va en el turno que se dio (el de abajo), no en el Libre
            val esOff = { abbr: String -> data.shifts.firstOrNull { it.abbr == abbr }?.isOff == true }
            val nota = now.firstOrNull { it.third.isNotEmpty() }?.third
            val mover = nota != null && now.all { esOff(it.first) } && old0.firstOrNull()?.let { !esOff(it.first) } == true
            val arriba = if (mover) now.map { it.copy(third = "") } else now
            val old = if (!mover) old0 else old0.mapIndexed { i, b -> if (i == 0) b.copy(third = nota.orEmpty()) else b }
            val blocks = arriba + old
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

/**
 * Mañana y Tarde del mismo día se dibujan como un solo bloque morado «M/T», y Mañana y Noche como
 * un bloque «24» (la Noche entra a las 15:00): igual que en el calendario de la app.
 */
private fun mtMerge(blocks: List<Triple<String, Int, String>>, data: ShifterState): List<Triple<String, Int, String>> {
    val groupOf = { abbr: String -> data.shifts.firstOrNull { it.abbr == abbr }?.group.orEmpty() }
    val i = blocks.indexOfFirst { groupOf(it.first) == "mañana" }
    val j = blocks.indexOfFirst { groupOf(it.first) == "tarde" }
    val n = blocks.indexOfFirst { groupOf(it.first) == "noche" }
    val other = if (j >= 0) j else n
    if (i < 0 || other < 0) return blocks
    val label = if (j >= 0) "M/T" else "24"
    val color = if (j >= 0) 0xFF7E57C2.toInt() else 0xFFBE185D.toInt()
    val task = listOf(blocks[i].third, blocks[other].third).filter { it.isNotBlank() }.joinToString("/")
    return blocks.filterIndexed { k, _ -> k != other }
        .map { if (groupOf(it.first) == "mañana") Triple(label, color, task) else it }
}

/**
 * Lo que va en la cabecera de la imagen «como se ve en la app»: el mes, el dueño y el modo.
 * Los colores llegan del tema (la captura no siempre trae fondo opaco de donde sacarlos).
 */
data class ShareHeader(val title: String, val owner: String?, val note: String?, val bg: Int, val fg: Int)

/** El rótulo de comparación con las mismas palabras que la web: «Buscar libres/turno con: …». */
fun compareNote(data: ShifterState, personId: Int, compareIds: Set<Int>, mode: CompareMode): String? {
    val names = compareIds.filter { it != personId }.mapNotNull { data.person(it)?.name?.takeIf(String::isNotEmpty) }
    if (names.isEmpty()) return null
    val what = if (mode == CompareMode.Free) "Buscar libres con" else "Buscar turno con"
    return "$what: " + names.joinToString(", ") { capName(it) }
}

/**
 * Pone encima de la captura la misma cabecera que la imagen con el diseño de la web: el mes a la
 * izquierda, el dueño del plan centrado y, si hay comparación, una raya y el modo debajo. Los
 * colores los pone el tema (en [header]), así que la banda vale igual en claro y en oscuro.
 */
fun withShareHeader(src: Bitmap, density: Float, header: ShareHeader): Bitmap {
    val dp = if (density > 0f) density else 1f
    // la captura viene en memoria de la GPU y un lienzo normal no la sabe dibujar ni leer
    val base = if (android.os.Build.VERSION.SDK_INT >= 26 && src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) ?: return src else src
    val bg = if (android.graphics.Color.alpha(header.bg) == 0xFF) header.bg else base.getPixel(0, 0) or (0xFF shl 24)
    val fg = header.fg or (0xFF shl 24)
    val muted = android.graphics.Color.argb(
        0xFF,
        ((android.graphics.Color.red(fg) * 0.65f) + (android.graphics.Color.red(bg) * 0.35f)).toInt(),
        ((android.graphics.Color.green(fg) * 0.65f) + (android.graphics.Color.green(bg) * 0.35f)).toInt(),
        ((android.graphics.Color.blue(fg) * 0.65f) + (android.graphics.Color.blue(bg) * 0.35f)).toInt(),
    )
    val pad = 12f * dp
    val bandH = (if (header.note != null) 58f else 38f) * dp
    val out = Bitmap.createBitmap(base.width, base.height + bandH.toInt(), Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    c.drawColor(bg)
    c.drawBitmap(base, 0f, bandH, null)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun text(s: String, x: Float, y: Float, size: Float, color: Int, weight: Int, align: Paint.Align) {
        p.color = color
        p.textSize = size * dp
        p.typeface = Typeface.create(Typeface.SANS_SERIF, weight)
        p.textAlign = align
        p.style = Paint.Style.FILL
        c.drawText(s, x, y, p)
    }
    text(header.title, pad, 20f * dp, 16f, fg, Typeface.BOLD, Paint.Align.LEFT)
    header.owner?.takeIf(String::isNotEmpty)?.let {
        text(capName(it), base.width / 2f, 20f * dp, 14f, fg, Typeface.BOLD, Paint.Align.CENTER)
    }
    header.note?.let { note ->
        p.color = muted
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1f * dp
        c.drawLine(pad * 3, 31f * dp, base.width - pad * 3, 31f * dp, p)
        // si no cabe de una línea, se recorta con puntos suspensivos
        p.style = Paint.Style.FILL
        p.textSize = 11f * dp
        p.typeface = Typeface.SANS_SERIF
        val room = base.width - pad * 2
        var s = note
        while (p.measureText(s) > room && s.length > 8) s = s.dropLast(2)
        if (s != note) s = s.dropLast(1) + "…"
        text(s, base.width / 2f, 47f * dp, 11f, muted, Typeface.NORMAL, Paint.Align.CENTER)
    }
    return out
}
