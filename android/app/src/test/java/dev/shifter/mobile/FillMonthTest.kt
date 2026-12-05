package dev.shifter.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.time.YearMonth

/**
 * Dos reglas que dejaban días sin rellenar y había que poner a mano: la racha de vacaciones
 * de Rellenar mes sobre un asueto, y el Descanso obligatorio del día siguiente a una Noche.
 */
class FillMonthTest {
    private fun state(vararg days: Pair<String, Int>): ShifterState {
        val asg = days.mapIndexed { i, (d, sid) ->
            """{"id": ${100 + i}, "person_id": 1, "date": "$d", "shift_id": $sid, "task": ""}"""
        }.joinToString(",")
        return ShifterState.parse(
            """
            {"settings": {"first_day": "monday"},
             "people": [{"id": 1, "name": "Yami", "nick": "", "color": "#4da3ff", "is_primary": 1}],
             "shifts": [
               {"id": 1, "name": "Mañana", "abbr": "M", "color": "#f6a92b", "start_time": "07:00", "end_time": "15:00", "is_off": 0, "shift_group": "mañana"},
               {"id": 3, "name": "Noche", "abbr": "N", "color": "#7b6cf0", "start_time": "23:00", "end_time": "07:00", "is_off": 0, "shift_group": "noche"},
               {"id": 4, "name": "Libre", "abbr": "L", "color": "#9aa0a6", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "libre"},
               {"id": 5, "name": "Descanso", "abbr": "D", "color": "#5a6b7c", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "descanso"},
               {"id": 6, "name": "Vacación", "abbr": "V", "color": "#10b981", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "vacacion"},
               {"id": 7, "name": "Asueto", "abbr": "A", "color": "#e74c3c", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "asueto"}],
             "assignments": [$asg],
             "swaps": []}
            """.trimIndent(),
        )
    }

    private fun fill(st: ShifterState) =
        Engine.run(st, "POST", "/api/assignments/fill", JSONObject(mapOf("person_id" to 1, "year" to 2026, "month" to 11))).first

    private fun ShifterState.abbrs(date: String) =
        of(1, date).mapNotNull { shift(it.shiftId)?.abbr }.sorted()

    @Test fun `la vacacion tambien cubre el asueto`() {
        val after = fill(state("2026-11-19" to 6, "2026-11-21" to 7))
        assertEquals(listOf("V"), after.abbrs("2026-11-19"))
        assertEquals(listOf("V"), after.abbrs("2026-11-20"))
        assertEquals(listOf("A", "V"), after.abbrs("2026-11-21")) // el asueto se queda y la vacación va encima
        assertEquals(listOf("V"), after.abbrs("2026-11-22"))
    }

    @Test fun `el descanso de la noche va aunque haga 5 libres seguidos`() {
        // día siguiente vacío y cuatro libres detrás: antes el Descanso se quedaba sin poner
        val st = state("2026-11-12" to 4, "2026-11-13" to 4, "2026-11-14" to 4, "2026-11-15" to 4)
        val after = Engine.run(
            st, "POST", "/api/assignments/set",
            JSONObject(mapOf("person_id" to 1, "date" to "2026-11-10", "shift_id" to 3)),
        ).first
        assertEquals(listOf("N"), after.abbrs("2026-11-10"))
        assertEquals(listOf("D"), after.abbrs("2026-11-11"))
        // un libre puesto a mano en ese hueco sí se rechaza
        try {
            Engine.run(
                st, "POST", "/api/assignments/set",
                JSONObject(mapOf("person_id" to 1, "date" to "2026-11-11", "shift_id" to 4)),
            )
            fail("tenía que rechazarlo")
        } catch (e: RuleError) {
            assertEquals("No puede haber 5 libres seguidos (incluye descanso)", e.message)
        }
    }

    @Test fun `una vacacion cerca no impide rellenar`() {
        // Yami: vacaciones del 10 al 30 de noviembre, diciembre con el 3 y el 4 vacíos
        val days = mutableListOf<Pair<String, Int>>()
        for (d in 10..30) days += "2026-11-%02d".format(d) to 6
        days += listOf("2026-12-01" to 3, "2026-12-02" to 5, "2026-12-05" to 3, "2026-12-06" to 5,
            "2026-12-07" to 4, "2026-12-08" to 4, "2026-12-09" to 1, "2026-12-10" to 1)
        val after = Engine.run(
            state(*days.toTypedArray()), "POST", "/api/assignments/fill",
            JSONObject(mapOf("person_id" to 1, "year" to 2026, "month" to 12)),
        ).first
        assertEquals(listOf("L"), after.abbrs("2026-12-03"))
        assertEquals(listOf("L"), after.abbrs("2026-12-04"))
        // y el límite sigue valiendo donde sí hay cinco seguidos
        assertEquals(listOf("L"), after.abbrs("2026-12-11"))
    }

    @Test fun `el limite de cinco libres sigue`() {
        val st = state("2026-11-12" to 4, "2026-11-13" to 4, "2026-11-14" to 4, "2026-11-15" to 4)
        try {
            Engine.run(
                st, "POST", "/api/assignments/set",
                JSONObject(mapOf("person_id" to 1, "date" to "2026-11-16", "shift_id" to 4)),
            )
            fail("tenía que rechazarlo")
        } catch (e: RuleError) {
            assertEquals("No puede haber 5 libres seguidos (incluye descanso)", e.message)
        }
    }

    @Test fun `el trabajo se respeta`() {
        val after = fill(state("2026-11-19" to 6, "2026-11-21" to 1))
        assertEquals(listOf("M"), after.abbrs("2026-11-21"))
    }
}
