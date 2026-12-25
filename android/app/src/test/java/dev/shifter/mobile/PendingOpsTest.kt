package dev.shifter.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Lo que se lee en «Cambios por enviar». Si una op se describe mal, el usuario quita de la cola
 * la que no era: es la única pantalla desde la que se puede descartar un cambio.
 */
class PendingOpsTest {
    private val st = ShifterState.parse(
        """
        {"settings": {"first_day": "monday"},
         "people": [{"id": 1, "name": "Yami", "color": "#4da3ff", "is_primary": 1}],
         "shifts": [
           {"id": 1, "name": "Mañana", "abbr": "M", "color": "#f6a92b", "start_time": "07:00", "end_time": "15:00", "is_off": 0, "shift_group": "mañana"},
           {"id": 5, "name": "Descanso", "abbr": "D", "color": "#5a6b7c", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "descanso"}],
         "assignments": [],
         "swaps": []}
        """.trimIndent(),
    )

    private fun op(method: String, path: String, body: Map<String, Any?>? = null) =
        Op("x", 0L, method, path, body?.let { JSONObject(it) })

    @Test fun `pintar un dia dice el turno`() {
        assertEquals("Pone Mañana", opVerb(op("POST", "/api/assignments/set", mapOf("person_id" to 1, "date" to "2026-12-28", "shift_id" to 1)), st))
    }

    @Test fun `vaciar un dia no dice un turno cualquiera`() {
        assertEquals("Deja el día vacío", opVerb(op("POST", "/api/assignments/set", mapOf("person_id" to 1, "date" to "2026-12-28", "shift_id" to JSONObject.NULL)), st))
    }

    @Test fun `borrar el mes se distingue de rellenarlo`() {
        assertEquals("Borra el mes", opVerb(op("POST", "/api/assignments/clear", mapOf("person_id" to 1, "year" to 2026, "month" to 12)), st))
        assertEquals("Rellena el mes", opVerb(op("POST", "/api/assignments/fill", mapOf("person_id" to 1, "year" to 2026, "month" to 12)), st))
    }

    @Test fun `quitar un turno por su id`() {
        assertEquals("Quita el turno", opVerb(op("DELETE", "/api/assignments/42"), st))
    }

    @Test fun `el dia se escribe corto`() {
        assertEquals("lun 28/12", diaCorto("2026-12-28"))
        assertEquals("nada", diaCorto("nada")) // una fecha rara no revienta la lista
    }
}
