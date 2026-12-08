package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Interinatos (beta): rachas de días pintados, avisos de lo que falta y guardado en las opciones. */
class InterinatosTest {
    private val shifts = listOf(
        Shift(1, "Mañana", "M", 0xFF888888, "07:00", "15:00", false, "mañana", 1),
        Shift(8, "Incapacidad", "I", 0xFF888888, null, null, false, "incapacidad", 8),
        Shift(9, "Vacación", "V", 0xFF888888, null, null, true, "vacacion", 9),
        Shift(5, "Asueto", "A", 0xFF888888, null, null, true, "asueto", 5),
        Shift(10, "No trabajado", "NT", 0xFF888888, null, null, true, "notrabajado", 10),
    )
    private var next = 1
    private fun a(pid: Int, date: String, shiftId: Int = 1) = Assignment(next++, pid, date, shiftId, "", null, null, false)

    private fun state(vararg extra: Assignment) = ShifterState(
        people = listOf(
            Person(1, "Yansy", "hermana", "", 0, false, false, 0),
            Person(2, "Angela", "", "", 0, true, false, 0),
        ),
        shifts = shifts,
        // del 1 al 5 y del 8 al 10 de diciembre: dos rachas, porque los días 6 y 7 están sin pintar
        assignments = listOf(
            a(1, "2026-12-01"), a(1, "2026-12-02"), a(1, "2026-12-03"), a(1, "2026-12-04"), a(1, "2026-12-05"),
            a(1, "2026-12-08"), a(1, "2026-12-09"), a(1, "2026-12-10"),
        ) + extra,
        swaps = emptyList(),
        firstDayMonday = true,
    )

    @Test fun `las rachas de dias pintados son los interinatos que se proponen`() {
        assertEquals(listOf("2026-12-01" to "2026-12-05", "2026-12-08" to "2026-12-10"), Interinatos.runs(state(), 1))
    }

    @Test fun `una incapacidad en medio no corta la racha`() {
        val con = state(a(1, "2026-12-06", 8), a(1, "2026-12-07", 8))
        assertEquals(listOf("2026-12-01" to "2026-12-10"), Interinatos.runs(con, 1))
    }

    @Test fun `los dias No trabajado cortan la racha y el asueto solo no cuenta`() {
        // el 6 y el 7 como «No trabajado» siguen cortando; el 11 solo con asueto no alarga nada
        val con = state(a(1, "2026-12-06", 10), a(1, "2026-12-07", 10), a(1, "2026-12-11", 5))
        assertEquals(listOf("2026-12-01" to "2026-12-05", "2026-12-08" to "2026-12-10"), Interinatos.runs(con, 1))
    }

    @Test fun `un asueto en medio no corta la racha`() {
        // el 6 y el 7 solo con asueto (lo tiene todo el equipo): la racha pasa por encima
        val con = state(a(1, "2026-12-06", 5), a(1, "2026-12-07", 5))
        assertEquals(listOf("2026-12-01" to "2026-12-10"), Interinatos.runs(con, 1))
    }

    @Test fun `un No trabajado dentro del interinato se avisa aparte`() {
        val con = state(a(1, "2026-12-06", 10), a(1, "2026-12-07", 10))
        val lista = listOf(Interinatos.Interinato("2026-12-01", "2026-12-10"))
        val avisos = Interinatos.issues(con, 1, lista)
        assertTrue(avisos.none { it is Interinatos.Issue.Falta })
        assertEquals(listOf("2026-12-06", "2026-12-07"), avisos.filterIsInstance<Interinatos.Issue.NoTrabajado>().single().days)
    }

    @Test fun `avisa de los dias que faltan por pintar y de los que quedan fuera`() {
        val lista = listOf(Interinatos.Interinato("2026-12-01", "2026-12-07"))
        val avisos = Interinatos.issues(state(), 1, lista)
        val falta = avisos.filterIsInstance<Interinatos.Issue.Falta>().single()
        assertEquals(listOf("2026-12-06", "2026-12-07"), falta.days)
        val fuera = avisos.filterIsInstance<Interinatos.Issue.Fuera>().single()
        assertEquals(listOf("2026-12-08", "2026-12-09", "2026-12-10"), fuera.days)
    }

    @Test fun `dos interinatos que se pisan se avisan`() {
        val lista = listOf(
            Interinatos.Interinato("2026-12-01", "2026-12-09"),
            Interinatos.Interinato("2026-12-05", "2026-12-10"),
        )
        assertTrue(Interinatos.issues(state(), 1, lista).any { it is Interinatos.Issue.Pisa })
    }

    @Test fun `se puede saber a quien se esta cubriendo`() {
        val con = state(a(2, "2026-12-02", 9), a(2, "2026-12-03", 9))
        val quienes = Interinatos.coverCandidates(con, 1, "2026-12-01", "2026-12-05")
        assertEquals(listOf(2), quienes.map { it.personId })
        assertEquals(2, quienes.first().days)
    }

    @Test fun `se guardan y se leen de las opciones`() {
        val i = Interinatos.Interinato("2026-09-01", "2026-12-31", "contrato", "contrato", null, "", "4 meses")
        val raw = Interinatos.with(emptyMap(), 1, listOf(i))
        val leidos = Interinatos.of(mapOf("interinatos" to raw), 1)
        assertEquals(listOf(i), leidos)
        assertEquals("4 meses (122 días)", Interinatos.duration(i.start, i.end))
        // quitar todos borra a esa persona del JSON
        assertEquals("{}", Interinatos.with(mapOf("interinatos" to raw), 1, emptyList()))
    }
}
