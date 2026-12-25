package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Los patrones salen del historial de todo el equipo y siempre empiezan por un turno de trabajo. */
class PatternsTest {
    private val shifts = listOf(
        Shift(1, "Mañana", "M", 0xFF888888, "07:00", "15:00", false, "mañana", 1),
        Shift(2, "Tarde", "T", 0xFF888888, "15:00", "23:00", false, "tarde", 2),
        Shift(3, "Noche", "N", 0xFF888888, "15:00", "07:00", false, "noche", 3),
        Shift(4, "Libre", "L", 0xFF888888, null, null, true, "libre", 4),
        Shift(5, "Descanso", "D", 0xFF888888, null, null, true, "descanso", 5),
    )
    private val people = listOf(
        Person(1, "Javier", "Yo", "", 0, true, false, 0),
        Person(2, "Angela", "", "", 0, false, false, 0),
    )
    private var id = 1

    /** Pinta las letras seguidas desde el 1 de enero de 2026 para esa persona. */
    private fun dias(pid: Int, letras: String): List<Assignment> {
        val abbr = shifts.associateBy { it.abbr }
        return letras.mapIndexed { i, c ->
            Assignment(id++, pid, LocalDate.of(2026, 1, 1).plusDays(i.toLong()).toString(), abbr[c.toString()]!!.id, "", null, null, false)
        }
    }

    private fun estado(vararg filas: Pair<Int, String>) = ShifterState(
        people = people, shifts = shifts,
        assignments = filas.flatMap { (pid, letras) -> dias(pid, letras) },
        swaps = emptyList(), firstDayMonday = true,
    )

    @Test fun `ninguno empieza por libre o descanso`() {
        // L·L y D·L se repiten mucho, pero no son patrones: un patrón empieza trabajando
        val st = estado(1 to "NDLLNDLLNDLLNDLLNDLLNDLL", 2 to "LLLLLLLLLLLLLLLLLLLLLLLL")
        val pats = Patterns.suggest(st)
        assertTrue(pats.isNotEmpty())
        assertTrue(pats.map { it.label }.toString(), pats.none { it.codes.first() == "L" || it.codes.first() == "D" })
    }

    @Test fun `cuenta lo del equipo, no solo lo de una persona`() {
        // Javier no repite nada; Angela hace M·M·L tres veces: el patrón sale igual
        val st = estado(1 to "MTNDLM", 2 to "MMLMMLMMLMMLMMLMMLMMLMML")
        val pats = Patterns.suggest(st)
        // sale el bloque de Angela (puede venir estirado a 4 días: M·M·L·M)
        assertTrue(pats.map { it.label }.toString(), pats.any { it.codes.take(3) == listOf("M", "M", "L") })
    }

    @Test fun `hay de dia y de noche`() {
        val st = estado(1 to "MMLMMLMMLMMLMMLMMLMMLMML", 2 to "NDLNDLNDLNDLNDLNDLNDLNDL")
        val pats = Patterns.suggest(st, max = 4)
        assertTrue(pats.map { it.label }.toString(), pats.any { it.codes.first() == "N" })
        assertTrue(pats.map { it.label }.toString(), pats.any { it.codes.first() == "M" })
    }

    @Test fun `los de dia van antes que los de noche`() {
        val st = estado(1 to "MMLMMLMMLMMLMMLMMLMMLMML", 2 to "NDLNDLNDLNDLNDLNDLNDLNDL")
        val pats = Patterns.suggest(st, max = 4).map { it.codes.first() }
        assertEquals(pats.toString(), pats.sortedBy { it == "N" }, pats)
    }

    @Test fun `los de siempre tampoco empiezan por libre`() {
        assertEquals(emptyList<String>(), Patterns.base().map { it.codes.first() }.filter { it == "L" || it == "D" })
    }
}
