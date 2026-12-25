package dev.shifter.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Las «keys» de cada op: con ellas la PC descarta un cambio si otro aparato tocó esa celda después.
 * Si sobran celdas, la op se descarta sin motivo; si faltan, pisa lo que hizo el otro.
 */
class EngineKeysTest {
    private fun state(vararg days: Pair<String, Int>): ShifterState {
        val asg = days.mapIndexed { i, (d, sid) ->
            """{"id": ${100 + i}, "person_id": 1, "date": "$d", "shift_id": $sid, "task": ""}"""
        }.joinToString(",")
        return ShifterState.parse(
            """
            {"settings": {"first_day": "monday"},
             "people": [{"id": 1, "name": "Yami", "color": "#4da3ff", "is_primary": 1},
                        {"id": 2, "name": "Angela", "color": "#4da3ff", "is_primary": 0}],
             "shifts": [
               {"id": 1, "name": "Mañana", "abbr": "M", "color": "#f6a92b", "start_time": "07:00", "end_time": "15:00", "is_off": 0, "shift_group": "mañana"},
               {"id": 3, "name": "Noche", "abbr": "N", "color": "#7b6cf0", "start_time": "23:00", "end_time": "07:00", "is_off": 0, "shift_group": "noche"},
               {"id": 5, "name": "Descanso", "abbr": "D", "color": "#5a6b7c", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "descanso"}],
             "assignments": [$asg],
             "swaps": []}
            """.trimIndent(),
        )
    }

    private fun put(st: ShifterState, date: String, shiftId: Int) =
        Engine.run(st, "POST", "/api/assignments", JSONObject(mapOf("person_id" to 1, "date" to date, "shift_id" to shiftId)))

    @Test fun `poner un turno solo toca ese dia`() {
        val (_, keys) = put(state(), "2026-11-10", 1)
        assertEquals(listOf("cell" to "1|2026-11-10"), keys)
    }

    @Test fun `la noche toca tambien el descanso del dia siguiente`() {
        val (_, keys) = put(state(), "2026-11-10", 3)
        assertEquals(listOf("cell" to "1|2026-11-10", "cell" to "1|2026-11-11"), keys.sortedBy { it.second })
    }

    @Test fun `borrar un turno toca solo ese dia`() {
        val st = state("2026-11-10" to 1, "2026-11-12" to 1)
        val (_, keys) = Engine.run(st, "DELETE", "/api/assignments/100", null)
        assertEquals(listOf("cell" to "1|2026-11-10"), keys)
    }
}
