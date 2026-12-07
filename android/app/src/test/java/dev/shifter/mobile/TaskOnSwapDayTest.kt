package dev.shifter.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * La letra pinta el turno en un día vacío (meses recién empezados), pero en un día de un
 * cambio solo dice de qué iba: ahí no devuelve el turno que se dio.
 */
class TaskOnSwapDayTest {
    private fun state(swap: String, vararg days: Pair<String, Int>): ShifterState {
        val asg = days.mapIndexed { i, (d, sid) ->
            """{"id": ${100 + i}, "person_id": 1, "date": "$d", "shift_id": $sid, "task": ""}"""
        }.joinToString(",")
        return ShifterState.parse(
            """
            {"settings": {"first_day": "monday"},
             "people": [{"id": 1, "name": "Javier", "nick": "", "color": "#4da3ff", "is_primary": 1}],
             "shifts": [
               {"id": 1, "name": "Mañana", "abbr": "M", "color": "#f6a92b", "start_time": "07:00", "end_time": "15:00", "is_off": 0, "shift_group": "mañana"},
               {"id": 3, "name": "Noche", "abbr": "N", "color": "#7b6cf0", "start_time": "15:00", "end_time": "07:00", "is_off": 0, "shift_group": "noche"},
               {"id": 4, "name": "Libre", "abbr": "L", "color": "#9aa0a6", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "libre"},
               {"id": 5, "name": "Descanso", "abbr": "D", "color": "#5a6b7c", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "descanso"}],
             "assignments": [$asg],
             "swaps": [$swap]}
            """.trimIndent(),
        )
    }

    private val cambio = """
        {"id": 7, "person_a": 1, "person_b": 1, "status": "aprobado", "note": "Ajuste propio (sin otra persona)",
         "created_at": "2026-12-04 10:00:00", "ids_a": [], "ids_b": [],
         "targets": [{"date": "2026-12-04", "shift_id": 4, "abbr": "L", "name": "Libre", "color": "#9aa0a6"}],
         "prev": [{"date": "2026-12-04", "shift_id": 1, "abbr": "M", "name": "Mañana", "color": "#f6a92b", "minutes": 480}]}
    """.trimIndent()

    private fun task(st: ShifterState, date: String, code: String) =
        Engine.run(st, "POST", "/api/assignments/settask", JSONObject(mapOf("person_id" to 1, "date" to date, "task" to code))).first

    @Test fun `en un dia vacio la letra pinta su turno`() {
        val after = task(state(cambio), "2026-12-10", "K")
        assertEquals(listOf("N"), after.of(1, "2026-12-10").mapNotNull { after.shift(it.shiftId)?.abbr })
        assertEquals("K", after.of(1, "2026-12-10").first().task)
    }

    @Test fun `en un dia de cambio solo anota, no devuelve el turno`() {
        val after = task(state(cambio, "2026-12-04" to 4), "2026-12-04", "K")
        val rows = after.of(1, "2026-12-04")
        assertEquals(listOf("L"), rows.mapNotNull { after.shift(it.shiftId)?.abbr })
        assertEquals("K", rows.first().task)
        // y tocar otra vez la misma letra la quita
        val otra = task(after, "2026-12-04", "K")
        assertEquals("", otra.of(1, "2026-12-04").first().task)
    }
}
