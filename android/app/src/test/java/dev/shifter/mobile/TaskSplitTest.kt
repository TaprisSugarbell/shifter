package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Un día con dos asignaciones («CD/PR») cuenta en cada una, no como una fila propia. */
class TaskSplitTest {
    private val shifts = listOf(
        Shift(1, "Mañana", "M", 0xFF888888, "07:00", "15:00", false, "mañana", 1),
        Shift(2, "Tarde", "T", 0xFF888888, "15:00", "23:00", false, "tarde", 2),
    )
    private var next = 1
    private fun a(date: String, task: String) = Assignment(next++, 1, date, 1, task, null, null, false)

    private val data = ShifterState(
        people = listOf(Person(1, "Javier", "Yo", "", 0, true, false, 0)),
        shifts = shifts,
        assignments = listOf(a("2026-12-07", "CD PR"), a("2026-12-08", "CD/PR"), a("2026-12-09", "PR"), a("2026-12-10", "CD")),
        swaps = emptyList(),
        firstDayMonday = true,
    )

    @Test fun `separa las letras escritas juntas`() {
        assertEquals(listOf("CD", "PR"), taskParts("CD PR"))
        assertEquals(listOf("CD", "PR"), taskParts("cd/pr"))
        assertEquals(listOf("CD", "PR"), taskParts(" CD , PR "))
        assertEquals(emptyList<String>(), taskParts("  "))
    }

    @Test fun `las asignaciones juntas se escriben con barra`() {
        assertEquals("CD/PR", taskLabel("CD PR"))
        assertEquals("CD/PR", taskLabel("cd/pr"))
        assertEquals("MT/REL", taskLabel("MT REL"))
        assertEquals("", taskLabel("  "))
    }

    @Test fun `cada asignacion suma en su letra`() {
        val counts = data.taskCounts(1, YearMonth.of(2026, 12)).toMap()
        assertEquals(3, counts["CD"]!!.month)
        assertEquals(3, counts["PR"]!!.month)
        assertEquals(null, counts["CD PR"])
    }

    @Test fun `un permiso o una incapacidad no dejan contar ese dia`() {
        val extra = shifts + listOf(
            Shift(11, "Permiso", "P", 0xFF888888, null, null, false, "permiso", 10),
            Shift(8, "Incapacidad", "I", 0xFF888888, null, null, false, "incapacidad", 7),
        )
        val con = data.copy(
            shifts = extra,
            assignments = data.assignments + listOf(
                Assignment(90, 1, "2026-12-09", 11, "", null, null, false),
                Assignment(91, 1, "2026-12-10", 8, "", null, null, false),
            ),
        )
        val tareas = con.taskCounts(1, YearMonth.of(2026, 12)).toMap()
        // el 9 (permiso) y el 10 (incapacidad) ya no suman: quedan el 7 y el 8
        assertEquals(2, tareas["CD"]!!.month)
        assertEquals(2, tareas["PR"]!!.month)
        val turnos = con.shiftCounts(1, YearMonth.of(2026, 12)).toMap().mapKeys { it.key.abbr }
        assertEquals(2, turnos["M"]!!.month)
        assertEquals(1, turnos["P"]!!.month)
        assertEquals(1, turnos["I"]!!.month)
    }

    @Test fun `la nota de un dia de cambio no cuenta`() {
        // en un día de un cambio la letra va sobre el Libre y solo dice de qué iba el turno que se dio
        val con = data.copy(
            shifts = shifts + Shift(4, "Libre", "L", 0xFF888888, null, null, true, "libre", 4),
            assignments = data.assignments + Assignment(95, 1, "2026-12-11", 4, "CD", null, null, false),
        )
        assertEquals(3, con.taskCounts(1, YearMonth.of(2026, 12)).toMap()["CD"]!!.month)
        val idx = StatsIndex(con, YearMonth.of(2026, 12), LocalDate.of(2026, 10, 1) to LocalDate.of(2027, 1, 1))
        assertEquals(3, idx.taskCount(1, "C", Period.Month))
    }

    @Test fun `el tipo de asueto no se ve ni cuenta`() {
        // el asueto guarda en su asignación NAC o INST: eso es cosa del backend
        val con = data.copy(
            shifts = shifts + Shift(5, "Asueto", "A", 0xFF888888, null, null, true, "asueto", 5),
            assignments = data.assignments + Assignment(96, 1, "2026-12-12", 5, "NAC", null, null, false),
        )
        assertEquals("", shownTask("asueto", "NAC"))
        assertEquals("CD/PR", shownTask("mañana", "CD PR"))
        assertNull(con.taskCounts(1, YearMonth.of(2026, 12)).toMap()["NAC"])
        val idx = StatsIndex(con, YearMonth.of(2026, 12), LocalDate.of(2026, 10, 1) to LocalDate.of(2027, 1, 1))
        assertEquals(0, idx.taskCount(1, "NAC", Period.Month))
        assertFalse("NAC" in idx.taskKeys)
    }

    @Test fun `las tablas de la web tambien`() {
        val idx = StatsIndex(data, YearMonth.of(2026, 12), LocalDate.of(2026, 10, 1) to LocalDate.of(2027, 1, 1))
        assertEquals(3, idx.taskCount(1, "PR", Period.Month))
        assertEquals(3, idx.taskCount(1, "C", Period.Month)) // CD = C + D
        assertEquals(3, idx.taskCount(1, "D", Period.Month))
    }
}
