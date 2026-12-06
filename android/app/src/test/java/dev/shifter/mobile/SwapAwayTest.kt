package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** Un día de permiso (o incapacidad) no se puede dar ni recibir en un cambio, ni se ofrece. */
class SwapAwayTest {
    private val manana = Shift(1, "Mañana", "M", 0xFF4DA3FF, "07:00", "15:00", false, "mañana", 1)
    private val libre = Shift(4, "Libre", "L", 0xFF888888, null, null, true, "libre", 4)
    private val permiso = Shift(11, "Permiso", "P", 0xFFF59E0B, null, null, false, "permiso", 11)

    private val data = ShifterState(
        people = listOf(Person(1, "Brenda", "", "", 0, true, false, 0), Person(2, "Lizbeth", "", "", 0, false, false, 0)),
        shifts = listOf(manana, libre, permiso),
        assignments = listOf(
            Assignment(10, 1, "2026-12-17", 1, "", null, null, false),   // la mañana de Brenda
            Assignment(20, 2, "2026-12-16", 1, "", null, null, false),   // la de Lizbeth, libre de estorbos
            Assignment(21, 2, "2026-12-18", 1, "", null, null, false),   // ese día está de permiso
            Assignment(22, 2, "2026-12-18", 11, "", null, null, false),
        ),
        swaps = emptyList(),
        firstDayMonday = true,
    )
    private val x = Exchange(data.assignments, data::shift, data.people.associate { it.id to it.name })
    private fun rows(vararg ids: Int) = x.fetch(ids.toList(), data.assignments.first { it.id == ids[0] }.personId).first!!

    @Test fun `no se puede meter un turno en un dia de permiso`() {
        val v = x.validate(1, 2, rows(10), rows(20))
        assertEquals(null, v.error) // el 16 sí se puede
        val mal = x.validate(1, 2, rows(10), rows(21))
        assertNotNull(mal.error)
        assertTrue(mal.error!!, mal.error!!.contains("permiso"))
    }

    @Test fun `no ofrece los dias de permiso`() {
        val s = data.swapSuggestions(1, listOf(10), allowPast = true, now = LocalDateTime.of(2026, 12, 6, 8, 0))
        val fechas = s.flatMap { it.combos }.flatMap { it.items }.map { it.date }
        assertTrue(fechas.toString(), "2026-12-16" in fechas)
        assertFalse(fechas.toString(), "2026-12-18" in fechas)
    }
}
