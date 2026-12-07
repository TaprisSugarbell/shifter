package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class BalanceTest {
    private val json = """
    {"settings": {}, "people": [{"id": 2, "name": "Angela"}],
     "shifts": [
       {"id": 1, "name": "Mañana", "abbr": "M", "start_time": "07:00", "end_time": "15:00", "is_off": 0, "shift_group": "mañana"},
       {"id": 3, "name": "Noche", "abbr": "N", "start_time": "15:00", "end_time": "07:00", "is_off": 0, "shift_group": "noche"},
       {"id": 4, "name": "Libre", "abbr": "L", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "libre"}],
     "assignments": [
       {"id": 1, "person_id": 2, "date": "2026-12-01", "shift_id": 4},
       {"id": 2, "person_id": 2, "date": "2026-12-02", "shift_id": 1},
       {"id": 3, "person_id": 2, "date": "2026-12-03", "shift_id": 4}],
     "swaps": [],
     "balance": [
       {"id": 1, "person_id": 2, "date": "2026-11-25", "minutes": 480, "reason": "extra", "swap_id": null},
       {"id": 2, "person_id": 2, "date": "2026-11-30", "minutes": -480, "reason": "pagado", "swap_id": null},
       {"id": 3, "person_id": 2, "date": "2026-12-01", "minutes": 480, "reason": "noche", "swap_id": 9}]}
    """.trimIndent()

    @Test fun nightForTwoMorningsLeavesEightHours() {
        val s = ShifterState.parse(json)
        // Libre → Noche el 1 (+16 h); el 2 queda en Descanso y pierde su Mañana (−8 h)
        assertEquals(480, s.ownAdjustDelta(2, mapOf("2026-12-01" to 3)))
        // mover la Mañana del 2 al 3: mismas horas
        assertEquals(0, s.ownAdjustDelta(2, mapOf("2026-12-02" to 4, "2026-12-03" to 1)))
    }

    @Test fun appliedOwnAdjustShowsOldShiftBelow() {
        // Javier: la Mañana del 3 pasó al 2 («Solo yo»): el 2 ahora M (antes L), el 3 ahora L (antes M)
        val s = ShifterState.parse("""
        {"settings": {}, "people": [{"id": 1, "name": "Javier"}],
         "shifts": [
           {"id": 1, "name": "Mañana", "abbr": "M", "color": "#a0649c", "start_time": "07:00", "end_time": "15:00", "is_off": 0, "shift_group": "mañana"},
           {"id": 4, "name": "Libre", "abbr": "L", "color": "#67ad85", "is_off": 1, "shift_group": "libre"}],
         "assignments": [
           {"id": 1, "person_id": 1, "date": "2026-12-02", "shift_id": 1},
           {"id": 2, "person_id": 1, "date": "2026-12-03", "shift_id": 4}],
         "swaps": [{"id": 30, "person_a": 1, "person_b": 1, "status": "aprobado", "details": {"a": [], "b": []},
           "targets": [{"date": "2026-12-02", "abbr": "M", "color": "#a0649c"}, {"date": "2026-12-03", "abbr": "L", "color": "#67ad85"}],
           "prev": [{"date": "2026-12-02", "abbr": "L", "color": "#67ad85"}, {"date": "2026-12-03", "abbr": "M", "color": "#a0649c"}]}]}
        """.trimIndent())
        val before = s.appliedBefore(1)
        assertEquals(listOf("L"), before["2026-12-02"]?.map { it.abbr })
        assertEquals(listOf("M"), before["2026-12-03"]?.map { it.abbr })
    }

    @Test fun descansoDeLaNocheDadaSeVeComoCambio() {
        // Javier dio su Noche del 26 y recibió la del 25: el 27 dejó de ser Descanso (quedó Libre),
        // así que ese día lleva su ⇄ y debajo el Descanso que tenía antes (como en la web)
        val s = ShifterState.parse("""
        {"settings": {}, "people": [{"id": 1, "name": "Javier"}, {"id": 11, "name": "Torres"}],
         "shifts": [
           {"id": 3, "name": "Noche", "abbr": "N", "color": "#efab6b", "start_time": "15:00", "end_time": "07:00", "is_off": 0, "shift_group": "noche"},
           {"id": 4, "name": "Libre", "abbr": "L", "color": "#67ad85", "is_off": 1, "shift_group": "libre"},
           {"id": 5, "name": "Descanso", "abbr": "D", "color": "#184677", "is_off": 1, "shift_group": "descanso"}],
         "assignments": [
           {"id": 1, "person_id": 1, "date": "2026-10-25", "shift_id": 3},
           {"id": 2, "person_id": 1, "date": "2026-10-26", "shift_id": 5},
           {"id": 3, "person_id": 1, "date": "2026-10-27", "shift_id": 4}],
         "swaps": [{"id": 28, "person_a": 1, "person_b": 11, "status": "aprobado",
           "details": {"a": [{"date": "2026-10-26", "abbr": "N", "color": "#efab6b"}],
                       "b": [{"date": "2026-10-25", "abbr": "N", "color": "#efab6b"}]},
           "targets": [], "prev": []}]}
        """.trimIndent())
        val before = s.appliedBefore(1)
        assertEquals(listOf("N"), before["2026-10-26"]?.map { it.abbr })
        assertEquals(listOf("D"), before["2026-10-27"]?.map { it.abbr })
    }

    @Test fun balanceKeepsOnlyOpenEntries() {
        val s = ShifterState.parse(json)
        val nov = s.balanceUpTo(2, "2026-12-01")
        assertEquals(0, nov.total)
        assertEquals(0, nov.open.size) // lo de noviembre quedó saldado
        val dec = s.balanceUpTo(2, "2027-01-01")
        assertEquals(480, dec.total)
        assertEquals(listOf(3), dec.open.map { it.id })
        assertEquals("le deben 8 h", saldoPhrase(dec.total))
        assertEquals(480, s.balanceOn(2, "2026-12-01"))
    }
}
