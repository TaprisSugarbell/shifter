package dev.shifter.mobile

import java.time.LocalDate

/**
 * Patrones cortos de turnos (N·D·L, M·M·L, M×4…) sacados del historial de la propia persona.
 *
 * En la base de la PC las semanas enteras casi nunca se repiten, pero los bloques de 2 a 4 días sí:
 * conociendo el día anterior el siguiente se acierta ~2 de cada 3 veces. Esto no comprime nada
 * (un mes ya son 16 bytes), sirve para pintar: se elige el bloque y se toca el día en que empieza.
 */
object Patterns {
    /** Un patrón: las letras de los turnos en orden y cuántas veces lo ha hecho esa persona. */
    data class Pattern(val codes: List<String>, val count: Int) {
        val label: String get() = codes.joinToString("·")
    }

    /** Patrones por defecto cuando aún no hay historial suficiente. */
    private val BASE = listOf(
        listOf("N", "D", "L"),
        listOf("M", "M", "L"),
        listOf("M", "M", "M", "M"),
        listOf("L", "L"),
    )

    /**
     * Los bloques que más repite [personId], de 2 a 4 días, ordenados por lo que se usan.
     * Solo cuenta días seguidos y un turno por día; descarta los que ya están dentro de otro mejor.
     */
    fun suggest(st: ShifterState, personId: Int, max: Int = 8): List<Pattern> {
        val byDate = HashMap<String, String>()
        val noJob = HashSet<String>() // "no trabajado": no se pinta a mano, no vale como patrón
        for (a in st.assignments) {
            if (a.personId != personId) continue
            val shift = st.shift(a.shiftId) ?: continue
            val abbr = shift.abbr.uppercase()
            if (abbr.isEmpty()) continue
            if (shift.group == "notrabajado") noJob += abbr
            byDate.putIfAbsent(a.date, abbr) // un día con dos turnos cuenta solo con el primero
        }
        if (byDate.size < 20) return emptyList()
        val days = byDate.keys.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.sorted()
        // tramos de días seguidos
        val runs = mutableListOf<MutableList<String>>()
        var prev: LocalDate? = null
        for (d in days) {
            if (prev == null || prev.plusDays(1) != d) runs.add(mutableListOf())
            runs.last() += byDate[d.toString()]!!
            prev = d
        }
        val count = HashMap<List<String>, Int>()
        for (run in runs) for (n in 2..4) for (i in 0..run.size - n) {
            val key = run.subList(i, i + n).toList()
            count[key] = (count[key] ?: 0) + 1
        }
        // un bloque de 4 días vale más que uno de 2 aunque se repita menos: ahorra más toques
        val ranked = count.entries
            .filter { it.value >= 2 && it.key.any { c -> c !in noJob } }
            .sortedWith(compareByDescending<Map.Entry<List<String>, Int>> { it.value * (it.key.size - 1) }.thenByDescending { it.key.size })
        val out = mutableListOf<Pattern>()
        for ((codes, n) in ranked) {
            if (out.size >= max) break
            if (out.any { contains(it.codes, codes) }) continue // ya está dentro de otro más largo
            out += Pattern(codes, n)
        }
        return out
    }

    /** Los de siempre, para cuando esa persona aún no tiene historial del que sacarlos. */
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
