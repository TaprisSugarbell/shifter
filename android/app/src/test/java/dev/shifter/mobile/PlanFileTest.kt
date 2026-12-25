package dev.shifter.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanFileTest {
    private val base = """
    {"settings": {"first_day": "monday", "telegram_bot_token": "TOKEN_SECRETO", "pay_day": "22"},
     "people": [
       {"id": 1, "name": "Javier", "nick": "Yo", "emoji": "🦄", "color": "#4da3ff", "is_primary": 1, "phone": "555"},
       {"id": 2, "name": "Angela", "nick": "Angelita", "emoji": "🌸", "color": "#f472b6"}],
     "shifts": [
       {"id": 1, "name": "Mañana", "abbr": "M", "color": "#a0649c", "start_time": "07:00", "end_time": "15:00", "is_off": 0, "shift_group": "mañana"},
       {"id": 4, "name": "Libre", "abbr": "L", "color": "#67ad85", "is_off": 1, "shift_group": "libre"}],
     "assignments": [
       {"id": 1, "person_id": 2, "date": "2026-12-02", "shift_id": 1},
       {"id": 2, "person_id": 1, "date": "2026-12-02", "shift_id": 4}],
     "swaps": [
       {"id": 7, "person_a": 2, "person_b": 1, "status": "aprobado", "details": {"a": [], "b": []}},
       {"id": 8, "person_a": 1, "person_b": 1, "status": "aprobado", "details": {"a": [], "b": []}}],
     "balance": [
       {"id": 1, "person_id": 2, "date": "2026-12-01", "minutes": 480, "reason": "noche", "swap_id": null},
       {"id": 2, "person_id": 1, "date": "2026-11-25", "minutes": 480, "reason": "extra", "swap_id": null}]}
    """.trimIndent()

    @Test fun exportOnlyCarriesThatPerson() {
        val st = ShifterState.parse(base)
        val text = PlanFile.export(base, st, 2)
        // se mira el contenido ya descifrado: en el texto cifrado un trozo corto como «555»
        // podía aparecer por casualidad y el test fallaba de vez en cuando
        val inside = PlanFile.plain(text)
        listOf("TOKEN_SECRETO", "Angelita", "🌸", "🦄", "Yo\"", "555", "\"nick\"", "\"extra\"", "2026-12-02\",\"shift_id\":4").forEach {
            assertFalse("no debe llevar $it", inside.contains(it))
        }
        listOf("TOKEN_SECRETO", "Angelita").forEach { assertFalse("ni en el archivo: $it", text.contains(it)) }
        val offer = PlanFile.read(text)
        assertEquals(2, offer.personId)
        assertEquals("Angela", offer.name)
        assertEquals(1, offer.days)
        assertEquals(1, offer.swaps) // el cambio de Javier consigo mismo no va
        assertTrue("va cifrado", PlanCrypto.isEncrypted(JSONObject(text)))
        val plan = ShifterState.parse(JSONObject(PlanFile.plain(text)))
        assertEquals(listOf(2), plan.people.map { it.id })
        assertTrue(plan.people.single().isPrimary)
        assertEquals("Javier", plan.swaps.single().otherName) // la otra persona del cambio, solo el nombre
        assertEquals(listOf(480), plan.balance.map { it.minutes })
        assertEquals("22", plan.settings["pay_day"])
    }

    private val withAsueto = base
        .replace("""{"id": 4, "name": "Libre"""", """{"id": 6, "name": "Asueto", "abbr": "A", "color": "#00e1ff", "is_off": 1, "shift_group": "asueto"},
       {"id": 4, "name": "Libre"""")
        .replace("""{"id": 2, "person_id": 1, "date": "2026-12-02", "shift_id": 4}""",
            """{"id": 2, "person_id": 1, "date": "2026-12-02", "shift_id": 4}, {"id": 3, "person_id": 1, "date": "2026-12-25", "shift_id": 6}""")

    @Test fun exportCarriesTeamAsuetos() {
        // el 25/12 solo lo tiene Javier, pero el asueto es de todos: va en el plan de Angela
        val st = ShifterState.parse(withAsueto)
        val plan = ShifterState.parse(JSONObject(PlanFile.plain(PlanFile.export(withAsueto, st, 2))))
        assertEquals(listOf("2026-12-25"), plan.assignments.filter { plan.shift(it.shiftId)?.group == "asueto" }.map { it.date })
    }

    @Test fun addingPlanKeepsEverythingElse() {
        val plan = PlanFile.export(withAsueto, ShifterState.parse(withAsueto), 2)
        // móvil de otra persona: solo «Yo», con una Mañana suya
        val mine = JSONObject(PlanFile.emptyBase()).apply {
            getJSONArray("assignments").put(JSONObject().put("id", 1).put("person_id", 1).put("date", "2026-12-03").put("shift_id", 1).put("task", ""))
        }.toString()
        val (text, pid) = PlanFile.addPlan(mine, plan)
        val st = ShifterState.parse(text)
        assertEquals(listOf("Yo", "Angela"), st.people.map { it.name })
        assertEquals(1, st.of(1, "2026-12-03").size) // lo de «Yo» sigue
        assertEquals("M", st.shift(st.of(pid, "2026-12-02").single().shiftId)?.abbr) // turno emparejado por letra
        assertEquals(11, st.shifts.size) // no duplica turnos (11 desde que existe «Promoción»)
        // el asueto del plan se pone a todo el equipo
        assertEquals("asueto", st.shift(st.of(1, "2026-12-25").single().shiftId)?.group)
        assertEquals(1, st.swaps.size)
        assertEquals(480, st.balanceUpTo(pid).total)
        assertTrue(st.swaps.single().let { it.personA == pid && it.otherName == "Javier" })

        // volver a abrir un plan de Angela la actualiza, no la duplica
        val (again, pid2) = PlanFile.addPlan(text, plan)
        val st2 = ShifterState.parse(again)
        assertEquals(pid, pid2)
        assertEquals(2, st2.people.size)
        assertEquals(1, st2.of(pid, "2026-12-02").size)
        assertEquals(1, st2.swaps.size)
        assertEquals(480, st2.balanceUpTo(pid).total)
        assertTrue(PlanFile.isPristine(ShifterState.parse(PlanFile.emptyBase())))
        assertFalse(PlanFile.isPristine(st2))
    }

    /** 1.50: un plan solo manda en los días que trae; recibir uno nunca borra el resto. */
    @Test fun addingAnOlderPlanKeepsTheMonthsItDoesNotCover() {
        // plan de Angela con un solo día: el 2 de diciembre
        val plan = PlanFile.export(base, ShifterState.parse(base), 2)
        // este móvil ya tiene a Angela con noviembre y con enero, y con otra cosa el 2 de diciembre
        val conHistorial = base
            .replace("""{"id": 1, "person_id": 2, "date": "2026-12-02", "shift_id": 1}""",
                """{"id": 1, "person_id": 2, "date": "2026-12-02", "shift_id": 4},
                   {"id": 20, "person_id": 2, "date": "2026-11-10", "shift_id": 1},
                   {"id": 21, "person_id": 2, "date": "2027-01-15", "shift_id": 1}""")
        val (text, pid) = PlanFile.addPlan(conHistorial, plan)
        val st = ShifterState.parse(text)
        assertEquals("M", st.shift(st.of(pid, "2026-12-02").single().shiftId)?.abbr) // el plan pisa su día
        assertEquals(1, st.of(pid, "2026-11-10").size) // noviembre sigue ahí
        assertEquals(1, st.of(pid, "2027-01-15").size) // y enero también
    }

    /** 1.50: el plan dice si el móvil que lo abre puede editar. */
    @Test fun planCarriesTheReadOnlyMark() {
        val st = ShifterState.parse(base)
        assertEquals(true, PlanFile.read(PlanFile.export(base, st, 2, readOnly = true)).readOnly)
        assertEquals(false, PlanFile.read(PlanFile.export(base, st, 2)).readOnly)
        // un plan de antes de la 1.50 no dice nada: no toca el candado
        val viejo = JSONObject(PlanFile.plain(PlanFile.export(base, st, 2))).apply { remove("read_only") }.toString()
        assertEquals(null, PlanFile.read(viejo).readOnly)
    }

    @Test fun planCarriesOnlyThatPersonsSalaryAndKeepsItWhenAdded() {
        val fin = Finance.withPerson(mapOf(), 2, null, listOf(Raise("2026-12", 40.0)))
            .let { Finance.withPerson(mapOf("finance" to it), 1, 900.0, emptyList()) }
            .let { Finance.withRates(mapOf("finance" to it), mapOf("afp" to 7.5)) }
        val src = JSONObject(base).apply { getJSONObject("settings").put("finance", fin).put("finance_enabled", "1") }.toString()
        val plan = PlanFile.export(src, ShifterState.parse(src), 2)
        val inner = ShifterState.parse(JSONObject(PlanFile.plain(plan)))
        assertEquals(listOf(Raise("2026-12", 40.0)), Finance.raises(inner.settings, 2))
        assertEquals(null, Finance.ownBase(inner.settings, 1)) // la base de Javier no viaja en el plan de Angela
        val (text, pid) = PlanFile.addPlan(PlanFile.emptyBase(), plan)
        val st = ShifterState.parse(text)
        assertEquals(listOf(Raise("2026-12", 40.0)), Finance.raises(st.settings, pid))
        assertEquals(7.5, Finance.rates(st.settings).getValue("afp"), 0.0)
        assertEquals("1", st.settings["finance_enabled"])
    }

    @Test fun rejectsOtherFiles() {
        listOf("hola", "{}", """{"format":"otro"}""", """{"format":"shifter-plan","version":9}""").forEach {
            try {
                PlanFile.read(it); throw AssertionError("debió rechazar $it")
            } catch (e: IllegalArgumentException) { /* ok */ }
        }
    }

    @Test fun standaloneEditsKeepSwapsAndBalance() {
        val st = ShifterState.parse(base)
        val (after, _) = Engine.run(st, "POST", "/api/assignments/set",
            JSONObject().put("person_id", 2).put("date", "2026-12-03").put("shift_id", 4))
        val merged = ShifterState.parse(PlanFile.merge(base, after))
        assertEquals(4, merged.of(2, "2026-12-03").single().shiftId)
        assertEquals(2, merged.swaps.size)
        assertEquals(2, merged.balance.size)
        assertEquals("Yo", merged.person(1)?.nick) // la base propia del móvil no pierde nada
    }
}
