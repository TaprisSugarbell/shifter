package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class WebStatsTest {
    private fun shift(id: Int, abbr: String, group: String, start: String?, end: String?, off: Boolean = false) =
        Shift(id, abbr, abbr, 0xFF888888, start, end, off, group, id)

    private val shifts = listOf(
        shift(1, "M", "mañana", "07:00", "15:00"),
        shift(2, "T", "tarde", "15:00", "23:00"),
        shift(3, "N", "noche", "15:00", "07:00"),
        shift(4, "L", "libre", null, null, off = true),
        shift(6, "A", "asueto", "00:00", "23:59"),
        shift(7, "I", "incapacidad", null, null),
    )
    private var nextId = 1
    private fun a(date: String, shiftId: Int, task: String = "", pid: Int = 1) =
        Assignment(nextId++, pid, date, shiftId, task, null, null, false)

    private val data = ShifterState(
        people = listOf(Person(1, "Javier", "Yo", "", 0, true, false, 0), Person(2, "Ana", "", "", 0, false, false, 0)),
        shifts = shifts,
        assignments = listOf(
            a("2026-11-02", 1, "F"),
            a("2026-11-03", 3, "I"),
            a("2026-11-04", 1, "G"), a("2026-11-04", 2, "REL"),   // mañana+tarde = completo
            a("2026-11-05", 1), a("2026-11-05", 3),                // mañana+noche = 24h
            a("2026-11-06", 4),
            a("2026-11-07", 1, "CE"), a("2026-11-07", 6),          // asueto trabajado
            a("2026-11-08", 1, "A"), a("2026-11-08", 7),           // incapacidad: no cuenta
            a("2026-10-01", 1, "F"),
            a("2026-11-02", 1, "F", pid = 2), a("2026-11-09", 1, "G", pid = 2),
        ),
        swaps = emptyList(),
        firstDayMonday = true,
    )
    private val idx = StatsIndex(data, YearMonth.of(2026, 11), LocalDate.of(2026, 10, 1) to LocalDate.of(2027, 1, 1))

    @Test fun monthCountsLikeWeb() {
        val m = idx.monthCounts(1)
        assertEquals(1 + 2 + 2 + 3 + 1, m.worked) // Noche vale 2 unidades
        assertEquals(1, m.kinds["completo"])
        assertEquals(1, m.kinds["24h"])
        assertEquals(2, m.kinds["libre"]) // libre + día de incapacidad
        assertEquals(Asueto(1, 8 * 60), idx.asueto(1))
    }

    @Test fun taskCountsMergeFgAndDecompose() {
        assertEquals(2, idx.taskCount(1, "FG", Period.Month)) // F y G se juntan
        assertEquals(3, idx.taskCount(1, "FG", Period.Total))
        assertEquals(1, idx.taskCount(1, "C", Period.Month)) // CE = C + E
        assertEquals(0, idx.taskCount(1, "A", Period.Month)) // día con incapacidad excluido
        assertEquals("Varios [2] (2)", idx.top { idx.taskCount(it, "FG", Period.Month) })
        assertEquals(3, idx.comboCount(1, COMBOS["FG+I"]!!, Period.Month))
    }

    @Test fun quarter() {
        assertEquals(LocalDate.of(2026, 10, 1) to LocalDate.of(2027, 1, 1), StatsIndex.currentQuarter(LocalDate.of(2026, 11, 26)))
    }
}
