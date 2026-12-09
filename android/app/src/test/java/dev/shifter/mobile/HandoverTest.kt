package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Quién recibe a quién: la noche I entrega a la mañana CD, la K a la H y la J a la B. */
class HandoverTest {
    private val shifts = listOf(
        Shift(1, "Mañana", "M", 0xFF888888, "07:00", "15:00", false, "mañana", 1),
        Shift(3, "Noche", "N", 0xFF888888, "19:00", "07:00", false, "noche", 3),
    )
    private var next = 1
    private fun a(pid: Int, date: String, shiftId: Int, task: String) =
        Assignment(next++, pid, date, shiftId, task, null, null, false)

    private fun state(vararg extra: Assignment) = ShifterState(
        people = listOf(
            Person(1, "Yo", "", "", 0, false, false, 0),
            Person(2, "Brenda", "", "", 0, false, false, 0),
            Person(3, "Liz", "", "", 0, false, false, 0),
        ),
        shifts = shifts,
        assignments = extra.toList(),
        swaps = emptyList(),
        firstDayMonday = true,
    )

    @Test fun `de noche recibo a la manana de ese dia`() {
        val s = state(
            a(1, "2026-05-16", 3, "I"),   // yo, noche
            a(2, "2026-05-16", 1, "CD"),  // Brenda estaba de mañana cuando llegué: la recibí
            a(3, "2026-05-17", 1, "CD"),  // Liz llega a la mañana siguiente: me recibió
        )
        val e = Handover.of(s, 1, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1))
        assertEquals(listOf(2 to 1), e.recibi.map { it.personId to it.veces })
        assertEquals(listOf(3 to 1), e.meRecibieron.map { it.personId to it.veces })
    }

    @Test fun `de manana recibo a la noche de ayer`() {
        val s = state(
            a(1, "2026-05-16", 1, "H"),   // yo, mañana
            a(2, "2026-05-15", 3, "K"),   // Brenda salía de la noche de ayer: la recibí
            a(3, "2026-05-16", 3, "K"),   // Liz entra de noche: me recibió
        )
        val e = Handover.of(s, 1, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1))
        assertEquals(listOf(2 to 1), e.recibi.map { it.personId to it.veces })
        assertEquals(listOf(3 to 1), e.meRecibieron.map { it.personId to it.veces })
    }

    @Test fun `solo cuenta la pareja de esa asignacion`() {
        // la J va con la B: una H de otro día no pinta nada
        val s = state(
            a(1, "2026-05-16", 3, "J"),
            a(2, "2026-05-16", 1, "H"),
            a(3, "2026-05-16", 1, "B"),
        )
        val e = Handover.of(s, 1, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1))
        assertEquals(listOf(3 to 1), e.recibi.map { it.personId to it.veces })
        assertEquals(listOf("2026-05-16"), e.recibi.single().dias)
    }

    @Test fun `el mas veces va primero`() {
        val s = state(
            a(1, "2026-05-16", 3, "I"), a(2, "2026-05-16", 1, "CD"),
            a(1, "2026-05-20", 3, "I"), a(2, "2026-05-20", 1, "CD"),
            a(1, "2026-05-23", 3, "I"), a(3, "2026-05-23", 1, "CD"),
        )
        val e = Handover.of(s, 1, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 6, 1))
        assertEquals(listOf(2 to 2, 3 to 1), e.recibi.map { it.personId to it.veces })
    }
}
