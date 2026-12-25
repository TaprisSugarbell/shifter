package dev.shifter.mobile

import java.time.LocalDate

/**
 * Patrones cortos de turnos (N·D·L, M·M·L, M×4…) sacados del historial de TODO el equipo.
 *
 * En la base de la PC las semanas enteras casi nunca se repiten, pero los bloques de 2 a 4 días sí:
 * conociendo el día anterior el siguiente se acierta ~2 de cada 3 veces. Esto no comprime nada
 * (un mes ya son 16 bytes), sirve para pintar: se elige el bloque y se toca el día en que empieza.
 *
 * Dos reglas: un patrón empieza siempre por un turno de trabajo (de día o de noche), nunca por un
 * libre o un descanso, y los bloques se cuentan entre todas las personas, no solo en la que se
 * está pintando (así una persona nueva o un mes vacío también tienen patrones de los que tirar).
 */
object Patterns {
    /** Un patrón: las letras de los turnos en orden y cuántas veces lo ha hecho el equipo. */
    data class Pattern(val codes: List<String>, val count: Int) {
        val label: String get() = codes.joinToString("·")
    }

    /** Patrones por defecto cuando aún no hay historial suficiente (ninguno empieza por libre). */
    private val BASE = listOf(
        listOf("N", "D", "L"),
        listOf("M", "M", "L"),
        listOf("M", "M", "M", "M"),
        listOf("N", "D", "M"),
    )

    private val WORK_GROUPS = setOf("mañana", "tarde", "noche")

    /** Letras de los turnos de trabajo: un patrón tiene que empezar por una de ellas. */
    private fun workAbbrs(st: ShifterState): Set<String> =
        st.shifts.filter { it.group in WORK_GROUPS }.map { it.abbr.uppercase() }.filter { it.isNotEmpty() }.toSet()
            .ifEmpty { setOf("M", "T", "N") }

    private fun nightAbbrs(st: ShifterState): Set<String> =
        st.shifts.filter { it.group == "noche" }.map { it.abbr.uppercase() }.filter { it.isNotEmpty() }.toSet()
            .ifEmpty { setOf("N") }

    /**
     * Los bloques que más repite el equipo, de 2 a 4 días, ordenados por lo que se usan.
     * Solo cuenta días seguidos de una misma persona y un turno por día; descarta los que ya están
     * dentro de otro mejor, los que no empiezan por un turno de trabajo y los «no trabajado».
     * Salen primero los de día y al final los de noche, pero se eligen mitad y mitad.
     */
    fun suggest(st: ShifterState, max: Int = 8): List<Pattern> {
        val work = workAbbrs(st)
        val night = nightAbbrs(st)
        val noJob = HashSet<String>() // "no trabajado": no se pinta a mano, no vale como patrón
        val byPerson = HashMap<Int, HashMap<String, String>>()
        for (a in st.assignments) {
            val shift = st.shift(a.shiftId) ?: continue
            val abbr = shift.abbr.uppercase()
            if (abbr.isEmpty()) continue
            if (shift.group == "notrabajado" || shift.group == "promocion") noJob += abbr
            // un día con dos turnos cuenta solo con el primero
            byPerson.getOrPut(a.personId) { HashMap() }.putIfAbsent(a.date, abbr)
        }
        if (byPerson.values.sumOf { it.size } < 20) return emptyList()
        val count = HashMap<List<String>, Int>()
        for (byDate in byPerson.values) {
            val days = byDate.keys.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.sorted()
            // tramos de días seguidos de esa persona
            val runs = mutableListOf<MutableList<String>>()
            var prev: LocalDate? = null
            for (d in days) {
                if (prev == null || prev.plusDays(1) != d) runs.add(mutableListOf())
                runs.last() += byDate[d.toString()]!!
                prev = d
            }
            for (run in runs) for (n in 2..4) for (i in 0..run.size - n) {
                val key = run.subList(i, i + n).toList()
                count[key] = (count[key] ?: 0) + 1
            }
        }
        // un bloque de 4 días vale más que uno de 2 aunque se repita menos: ahorra más toques
        val ranked = count.entries
            .filter { it.value >= 2 && it.key.first() in work && it.key.none { c -> c in noJob } }
            .sortedWith(compareByDescending<Map.Entry<List<String>, Int>> { it.value * (it.key.size - 1) }.thenByDescending { it.key.size })
            .map { Pattern(it.key, it.value) }
        // mitad y mitad: los que empiezan de noche y los que empiezan de día, intercalados
        val deNoche = ranked.filter { it.codes.first() in night }.toMutableList()
        val deDia = ranked.filter { it.codes.first() !in night }.toMutableList()
        val out = mutableListOf<Pattern>()
        while (out.size < max && (deDia.isNotEmpty() || deNoche.isNotEmpty())) {
            val lista = if (out.size % 2 == 0) deDia.ifEmpty { deNoche } else deNoche.ifEmpty { deDia }
            val pat = lista.removeAt(0)
            if (out.any { contains(it.codes, pat.codes) }) continue // ya está dentro de otro más largo
            out += pat
        }
        // se eligen mitad y mitad, pero en la barra van juntos los de día y al final los de noche
        return out.sortedBy { it.codes.first() in night }
    }

    /** Los de siempre, para cuando aún no hay historial del que sacarlos. */
    fun base(): List<Pattern> = BASE.map { Pattern(it, 0) }

    /** Para guardarlos entre meses: «N·D·L|M·M·L» (el número de veces no hace falta). */
    fun encode(list: List<Pattern>): String = list.joinToString("|") { it.codes.joinToString("·") }

    fun decode(text: String?): List<Pattern> = text.orEmpty().split("|")
        .map { it.split("·").filter(String::isNotBlank) }
        .filter { it.size >= 2 }
        .map { Pattern(it, 0) }

    private fun contains(big: List<String>, small: List<String>): Boolean {
        if (small.size > big.size) return false
        for (i in 0..big.size - small.size) if (big.subList(i, i + small.size) == small) return true
        return false
    }
}
