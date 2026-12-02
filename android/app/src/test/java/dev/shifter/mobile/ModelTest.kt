package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.YearMonth

class ModelTest {
    private val json = """
    {"settings": {"first_day": "monday", "telegram_bot_token": "secreto"},
     "people": [{"id": 1, "name": "Javier", "nick": "Yo", "color": "#4da3ff", "is_primary": 1}],
     "shifts": [
       {"id": 1, "name": "Mañana", "abbr": "M", "color": "#f6a92b", "start_time": "07:00", "end_time": "15:00", "is_off": 0, "shift_group": "mañana"},
       {"id": 3, "name": "Noche", "abbr": "N", "color": "#7b6cf0", "start_time": "15:00", "end_time": "07:00", "is_off": 0, "shift_group": "noche"},
       {"id": 4, "name": "Libre", "abbr": "L", "color": "#9aa0a6", "start_time": null, "end_time": null, "is_off": 1, "shift_group": "libre"}],
     "assignments": [
       {"id": 10, "person_id": 1, "date": "2026-11-02", "shift_id": 1, "task": "F", "is_lead": 1},
       {"id": 11, "person_id": 1, "date": "2026-11-03", "shift_id": 3, "task": ""},
       {"id": 12, "person_id": 1, "date": "2026-11-04", "shift_id": 4, "task": ""}],
     "swaps": []}
    """.trimIndent()

    @Test fun parsesAndSummarizes() {
        val s = ShifterState.parse(json)
        assertEquals("Yo", s.primary?.display)
        assertEquals(0xFF4DA3FF, s.people[0].color)
        assertEquals("F", s.of(1, "2026-11-02").single().task)
        val sum = s.summary(1, YearMonth.of(2026, 11))
        assertEquals(2, sum.worked)
        assertEquals(1, sum.off)
        assertEquals(1, sum.nights)
        assertEquals(8.0 + 16.0, sum.hours, 0.001) // la Noche cruza medianoche: 16 h
    }

    @Test fun sanitizeDropsBotToken() {
        assertFalse(ShifterState.sanitize(json).contains("secreto"))
    }

    @Test fun normalizesServerAddress() {
        assertEquals("http://192.168.1.5:5050", Api.normalize(" 192.168.1.5 "))
        assertEquals("http://192.168.1.5:8000", Api.normalize("192.168.1.5:8000/"))
        assertEquals("https://x.local:5050", Api.normalize("https://x.local"))
    }
}
