package dev.shifter.mobile

import org.json.JSONArray
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject

data class Person(
    val id: Int,
    val name: String,
    val nick: String,
    val emoji: String,
    val color: Long,
    val isPrimary: Boolean,
    val pinned: Boolean,
    val pinOrder: Int,
    val profile: Map<String, String> = emptyMap(),
) {
    val display: String get() = nick.trim().ifEmpty { name }
}

data class Shift(
    val id: Int,
    val name: String,
    val abbr: String,
    val color: Long,
    val start: String?,
    val end: String?,
    val isOff: Boolean,
    val group: String,
    val sortOrder: Int,
) {
    val hours: String? get() = if (start != null && end != null && group != "asueto") "$start–$end" else null
}

data class Assignment(
    val id: Int,
    val personId: Int,
    val date: String,
    val shiftId: Int,
    val task: String,
    val customStart: String?,
    val customEnd: String?,
    val isLead: Boolean,
)

data class SwapItem(val date: String, val abbr: String, val color: Long, val shiftName: String)

data class Swap(
    val id: Int,
    val personA: Int,
    val personB: Int,
    val status: String,
    val note: String,
    val createdAt: String,
    val exception: Boolean,
    val itemsA: List<SwapItem>,
    val itemsB: List<SwapItem>,
    /** Justificación escrita al crear el cambio. */
    val reason: String = "",
    /** Saldo de horas que dejó (ajuste propio): + se le deben, − debe. */
    val minutes: Int = 0,
    /** Ajuste propio: lo que había antes en esos días. */
    val prev: List<SwapItem> = emptyList(),
    /** En un plan compartido (.shifter) la otra persona no viene en la lista: solo su nombre. */
    val otherName: String = "",
    /** Nombre guardado de cada lado: si se borra a una persona, el cambio se conserva y se ve su nombre. */
    val nameA: String = "",
    val nameB: String = "",
    /** JSON completo del cambio (ids, targets/prev con turno…): el motor lo usa para deshacer sin la PC. */
    val raw: String = "{}",
) {
    val pending: Boolean get() = status == "pendiente"
    val hasReceiver: Boolean get() = personA != personB
}

/** Anotación del saldo de horas: + se le deben horas a la persona, − la persona debe. */
data class BalanceEntry(
    val id: Int,
    val personId: Int,
    val date: String,
    val minutes: Int,
    val reason: String,
    val swapId: Int?,
)

data class ShifterState(
    val people: List<Person>,
    val shifts: List<Shift>,
    val assignments: List<Assignment>,
    val swaps: List<Swap>,
    val firstDayMonday: Boolean,
    val settings: Map<String, String> = emptyMap(),
    val manualChanges: Set<Pair<Int, String>> = emptySet(),
    val balance: List<BalanceEntry> = emptyList(),
) {
    private val shiftById = shifts.associateBy { it.id }
    private val byPersonDate = assignments.groupBy { it.personId to it.date }
    // por día lo miran pocas pantallas, y el plan se rehace en cada toque: se agrupa solo si hace falta
    private val byDate by lazy { assignments.groupBy { it.date } }
    private val mesPropio = mutableMapOf<Pair<Int, String>, Boolean>()

    /**
     * Resumen de todo lo que contiene el plan, sin los ids de las filas: dos estados con el mismo
     * resumen tienen exactamente los mismos datos. Sirve para ver si unos cambios se anulan entre sí.
     */
    fun signature(): String = buildString {
        people.sortedBy { it.id }.forEach { p ->
            append("P${p.id}|${p.name}|${p.nick}|${p.emoji}|${p.color}|${p.isPrimary}|${p.pinned}|${p.pinOrder}|")
            append(p.profile.toSortedMap().entries.joinToString(",") { e -> "${e.key}=${e.value}" }).append('\n')
        }
        shifts.sortedBy { it.id }.forEach { t ->
            append("S${t.id}|${t.name}|${t.abbr}|${t.color}|${t.start}|${t.end}|${t.isOff}|${t.group}|${t.sortOrder}").append('\n')
        }
        assignments.groupBy { "${it.personId}|${it.date}" }.toSortedMap().forEach { (k, l) ->
            append("A$k|").append(l.map { "${it.shiftId}/${it.task}/${it.isLead}/${it.customStart}/${it.customEnd}" }.sorted().joinToString(",")).append('\n')
        }
        swaps.map { w -> "W${w.personA}|${w.personB}|${w.status}|${w.note}|${w.reason}|${w.minutes}|${w.exception}|${w.raw}" }.sorted().forEach { append(it).append('\n') }
        balance.map { b -> "B${b.personId}|${b.date}|${b.minutes}|${b.reason}" }.sorted().forEach { append(it).append('\n') }
        settings.toSortedMap().forEach { (k, v) -> append("C$k=$v").append('\n') }
        manualChanges.map { m -> "M${m.first}|${m.second}" }.sorted().forEach { append(it).append('\n') }
    }

    fun shift(id: Int): Shift? = shiftById[id]
    fun person(id: Int): Person? = people.firstOrNull { it.id == id }
    fun of(personId: Int, date: String): List<Assignment> = byPersonDate[personId to date].orEmpty()

    /** ¿Tiene esa persona algo suyo pintado ese mes? El asueto lo lleva todo el equipo, así que no cuenta. */
    fun enElMes(personId: Int, ym: String): Boolean = mesPropio.getOrPut(personId to ym) {
        assignments.any {
            it.personId == personId && it.date.startsWith(ym) &&
                (shift(it.shiftId)?.group ?: "") !in setOf("asueto", "notrabajado")
        }
    }
    fun on(date: String): List<Assignment> = byDate[date].orEmpty()
    val primary: Person? get() = people.firstOrNull { it.isPrimary } ?: people.firstOrNull()

    /** Orden de los turnos en la barra: el mismo que usa la web. */
    val pickerShifts: List<Shift>
        get() = shifts.sortedWith(compareBy({ GROUP_ORDER[it.group] ?: 9 }, { it.sortOrder }))

    /** ¿Falta poner algún asueto nacional en ese año? (el nacional vale para todos los años) */
    fun needsNationalAsuetos(year: Int): Boolean = parseNationalDays(settings["asuetos_nacionales"]).any { day ->
        runCatching { LocalDate.parse("%04d-%s".format(year, day)) }.getOrNull()?.toString()
            ?.let { ds -> on(ds).none { shift(it.shiftId)?.group == "asueto" } } == true
    }

    fun setting(key: String, default: String = "") = settings[key]?.takeIf { it.isNotEmpty() } ?: default
    fun flag(key: String, default: Boolean = true) = settings[key]?.let { it == "1" } ?: default

    companion object {
        /** Campos de ficha de cada persona (tabla users del servidor). */
        val PROFILE_FIELDS = listOf("phone", "email", "telegram", "employee_no", "hired_on", "notes")

        val GROUP_ORDER = mapOf(
            "mañana" to 0, "noche" to 1, "tarde" to 2, "asueto" to 3, "libre" to 4,
            "descanso" to 5, "incapacidad" to 6, "vacacion" to 7, "notrabajado" to 8, "promocion" to 9,
        )

        /** Días «MM-DD» guardados como asueto nacional: se repiten todos los años. */
        fun parseNationalDays(raw: String?): List<String> = runCatching {
            val a = JSONArray(raw.orEmpty().ifEmpty { "[]" })
            (0 until a.length()).map { a.getString(it) }.filter { Regex("^\\d{2}-\\d{2}$").matches(it) }.distinct().sorted()
        }.getOrElse { emptyList() }

        /** Asignaciones que puede tener más de una persona el mismo día (casos excepcionales y CAP = capacitación). */
        val REPEATABLE_TASKS = setOf("PR", "MT", "H", "E", "CAP")

        /** Asignaciones por grupo de turno (igual que TASK_GROUPS_UI de la web). */
        val TASK_GROUPS = listOf(
            Triple("Día", "mañana", listOf("A", "B", "CD", "E", "F", "H")),
            Triple("Extra", "mañana", listOf("PR", "MT", "CAP")),
            Triple("Tarde", "tarde", listOf("REL")),
            Triple("Noche", "noche", listOf("J", "K", "I")),
        )

        /**
         * Asignaciones que aparecen al tocar otra, en vez de ir todas juntas al final de la barra.
         * Así CD y CE (o H y HD) quedan una al lado de otra y no hay dos C seguidas hasta el fondo.
         */
        val TASK_EXPAND = mapOf("CD" to listOf("CE"), "H" to listOf("HD"), "F" to listOf("G", "FG"))

        /** Todas las asignaciones de un grupo, las desplegables incluidas. */
        fun tasksOf(group: String) = TASK_GROUPS.filter { it.second == group }
            .flatMap { it.third }.flatMap { listOf(it) + TASK_EXPAND[it].orEmpty() }

        /** Orden de los bloques de una celda: como la web, asueto/incapacidad/permiso abajo (el NT queda encima del asueto). */
        fun cellOrder(data: ShifterState): Comparator<Assignment> = compareBy(
            { data.shift(it.shiftId)?.group in setOf("asueto", "incapacidad", "permiso") },
            { data.shift(it.shiftId)?.isOff == true },
            { GROUP_ORDER[data.shift(it.shiftId)?.group] ?: 9 },
        )

        fun parse(text: String): ShifterState = parse(JSONObject(text))

        fun parse(o: JSONObject): ShifterState {
            val settings = o.optJSONObject("settings")
            return ShifterState(
                people = o.optJSONArray("people").objects().map {
                    Person(
                        id = it.getInt("id"),
                        name = it.optString("name"),
                        nick = it.optString("nick"),
                        emoji = it.optString("emoji"),
                        color = parseColor(it.optString("color"), 0xFF4DA3FF),
                        isPrimary = it.optInt("is_primary") == 1,
                        pinned = it.optInt("pinned") == 1,
                        pinOrder = it.optInt("pin_order"),
                        profile = PROFILE_FIELDS.associateWith { f -> it.optString(f) },
                    )
                },
                shifts = o.optJSONArray("shifts").objects().map {
                    Shift(
                        id = it.getInt("id"),
                        name = it.optString("name"),
                        abbr = it.optString("abbr"),
                        color = parseColor(it.optString("color"), 0xFF888888),
                        start = it.optStringOrNull("start_time"),
                        end = it.optStringOrNull("end_time"),
                        isOff = it.optInt("is_off") == 1,
                        group = it.optString("shift_group"),
                        sortOrder = it.optInt("sort_order"),
                    )
                },
                assignments = o.optJSONArray("assignments").objects().map {
                    Assignment(
                        id = it.getInt("id"),
                        personId = it.getInt("person_id"),
                        date = it.optString("date"),
                        shiftId = it.getInt("shift_id"),
                        task = it.optString("task"),
                        customStart = it.optStringOrNull("custom_start"),
                        customEnd = it.optStringOrNull("custom_end"),
                        isLead = it.optInt("is_lead") == 1,
                    )
                },
                swaps = o.optJSONArray("swaps").objects().map(::swapFrom),
                balance = o.optJSONArray("balance").objects().map(::balanceFrom),
                firstDayMonday = settings?.optString("first_day", "monday") != "sunday",
                manualChanges = o.optJSONArray("manual_changes").objects().map { it.optInt("person_id") to it.optString("date") }.toSet(),
                settings = settings?.let { st -> st.keys().asSequence().associateWith { st.optString(it) } }.orEmpty(),
            )
        }

        /** Cambio de turno desde su JSON (el de la PC o uno creado en el móvil); [Swap.raw] guarda el original. */
        fun swapFrom(sw: JSONObject): Swap {
            val details = sw.optJSONObject("details")
            fun item(j: JSONObject) = SwapItem(
                date = j.optString("date"),
                abbr = j.optString("abbr"),
                color = parseColor(j.optString("color"), 0xFF888888),
                shiftName = j.optString("shift_name").ifEmpty { j.optString("name") },
            )
            fun items(key: String) = details?.optJSONArray(key).objects().map(::item)
            val own = sw.optInt("person_a") == sw.optInt("person_b")
            // ajuste propio: lo que quedó está en "targets" (los ids nuevos pueden no resolverse)
            val targets = sw.optJSONArray("targets").objects().map(::item)
            return Swap(
                id = sw.getInt("id"),
                personA = sw.optInt("person_a"),
                personB = sw.optInt("person_b"),
                status = sw.optString("status"),
                note = sw.optString("note"),
                createdAt = sw.optString("created_at"),
                exception = sw.optInt("exception") == 1,
                itemsA = if (own && targets.isNotEmpty()) targets else items("a"),
                itemsB = items("b"),
                reason = sw.optString("reason"),
                minutes = sw.optInt("minutes"),
                prev = sw.optJSONArray("prev").objects().map(::item),
                otherName = sw.optString("other_name"),
                nameA = sw.optString("name_a"),
                nameB = sw.optString("name_b"),
                raw = sw.toString(),
            )
        }

        fun balanceFrom(b: JSONObject) = BalanceEntry(
            id = b.getInt("id"),
            personId = b.optInt("person_id"),
            date = b.optString("date"),
            minutes = b.optInt("minutes"),
            reason = b.optString("reason"),
            swapId = if (b.isNull("swap_id")) null else b.optInt("swap_id"),
        )

        fun balanceJson(b: BalanceEntry): JSONObject = JSONObject()
            .put("id", b.id).put("person_id", b.personId).put("date", b.date).put("minutes", b.minutes)
            .put("reason", b.reason).put("swap_id", b.swapId ?: JSONObject.NULL)

        /** Quita datos que no deben quedarse guardados en el móvil (token del bot). */
        fun sanitize(text: String): String {
            val o = JSONObject(text)
            o.optJSONObject("settings")?.remove("telegram_bot_token")
            return o.toString()
        }

        fun parseColor(hex: String, fallback: Long): Long {
            val h = hex.trim().removePrefix("#")
            return when (h.length) {
                6 -> h.toLongOrNull(16)?.let { 0xFF000000 or it } ?: fallback
                3 -> h.map { "$it$it" }.joinToString("").toLongOrNull(16)?.let { 0xFF000000 or it } ?: fallback
                else -> fallback
            }
        }
    }
}

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key)) null else optString(key).ifEmpty { null }
