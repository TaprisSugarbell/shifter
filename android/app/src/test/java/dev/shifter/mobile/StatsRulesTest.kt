package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Reglas nuevas de las estadísticas: los ajustes propios no son cambios y la CAP no cuenta. */
class StatsRulesTest {
    private val shifts = listOf(
        Shift(1, "Mañana", "M", 0xFF888888, "07:00", "15:00", false, "mañana", 1),
        Shift(3, "Noche", "N", 0xFF888888, "19:00", "07:00", false, "noche", 3),
        Shift(4, "Libre", "L", 0xFF888888, null, null, true, "libre", 4),
        Shift(9, "No trabajado", "NT", 0xFF888888, null, null, true, "notrabajado", 9),
    )
    private var next = 1
    private fun a(pid: Int, date: String, shiftId: Int = 1, task: String = "") =
        Assignment(next++, pid, date, shiftId, task, null, null, false)

    private fun sw(id: Int, pa: Int, pb: Int, date: String) = Swap(
        id, pa, pb, "aceptado", "", "2026-05-01", false,
        listOf(SwapItem(date, "M", 0, "Mañana")), emptyList(),
    )

    private fun state(asigs: List<Assignment>, swaps: List<Swap> = emptyList()) = ShifterState(
        people = listOf(Person(1, "Yo", "", "", 0, false, false, 0), Person(2, "Brenda", "", "", 0, false, false, 0)),
        shifts = shifts, assignments = asigs, swaps = swaps, firstDayMonday = true,
    )

    @Test fun `un ajuste propio no es un cambio`() {
        val s = state(
            listOf(a(1, "2026-05-04")),
            listOf(sw(1, 1, 1, "2026-05-04"), sw(2, 1, 2, "2026-05-05")),
        )
        val rs = RangeStats(s, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1))
        assertEquals(1, rs.swaps(1)) // solo el que hizo con Brenda
    }

    @Test fun `la CAP no sale en las asignaciones`() {
        val s = state(listOf(a(1, "2026-05-04", task = "CAP"), a(1, "2026-05-05", task = "H")))
        assertEquals(listOf("H"), s.taskCounts(1, YearMonth.of(2026, 5)).map { it.first })
    }

    @Test fun `el no trabajado coincide como libre`() {
        val s = state(listOf(a(1, "2026-05-04", 9), a(2, "2026-05-04", 4), a(1, "2026-05-05", 9), a(2, "2026-05-05", 1)))
        // no trabajo y la otra tiene Libre: salen juntos
        assertEquals(3, s.matchScore(1, listOf(2), "2026-05-04", CompareMode.Free))
        // si ella trabaja, no hay con quien salir
        assertEquals(1, s.matchScore(1, listOf(2), "2026-05-05", CompareMode.Free))
        // en turnos sigue sin ser un turno
        assertEquals(1, s.matchScore(1, listOf(2), "2026-05-04", CompareMode.Shifts))
    }

    @Test fun `se pueden ver que dias fueron noche o fin de semana`() {
        val s = state(listOf(
            a(1, "2026-05-04", 3), // lunes, noche
            a(1, "2026-05-09", 1), // sábado, mañana
        ))
        val rs = RangeStats(s, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1))
        assertEquals(listOf("2026-05-04"), rs.nightDays(1))
        assertEquals(listOf("2026-05-09"), rs.weekendDayList(1))
        assertEquals(1, rs.nights(1))
        assertEquals(1, rs.weekendDays(1))
    }
}
