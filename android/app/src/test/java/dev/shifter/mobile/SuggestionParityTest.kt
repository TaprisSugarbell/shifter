package dev.shifter.mobile

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** «Buscar cambios» del móvil (sin PC) debe sugerir lo mismo que /api/swaps/suggestions de la PC. */
class SuggestionParityTest {
    @Test fun sameSuggestionsAsThePc() {
        val text = javaClass.classLoader!!.getResource("parity.json")!!.readText()
        val cases = JSONObject(text).optJSONArray("suggestions") ?: return
        val failures = mutableListOf<String>()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val st = ShifterState.parse(c.getJSONObject("before"))
            val body = c.getJSONObject("body")
            val pa = body.getInt("person_a")
            val ids = body.getJSONArray("ids_a").let { a -> (0 until a.length()).map { a.getInt(it) } }
            val pb = if (body.has("person_b")) body.getInt("person_b") else null
            val got = try {
                st.swapSuggestions(pa, ids, pb, allowPast = body.optBoolean("allow_past"))
            } catch (e: RuleError) {
                if (c.getInt("status") < 400) failures += "#$i PC ok · móvil: ${e.message}"
                continue
            }
            if (c.getInt("status") >= 400) { failures += "#$i PC error · móvil ok"; continue }
            val exp = c.getJSONArray("result")
            val expList = (0 until exp.length()).map { k ->
                val o = exp.getJSONObject(k)
                val combos = o.getJSONArray("combos")
                o.getInt("person_b") to (0 until combos.length()).map { j ->
                    val cb = combos.getJSONObject(j)
                    cb.getJSONArray("ids").let { a -> (0 until a.length()).map { a.getInt(it) } } to cb.optString("option")
                }
            }
            val gotList = got.map { s -> s.personId to s.combos.map { it.ids to it.option } }
            if (gotList != expList) failures += "#$i\n  PC=$expList\n  móvil=$gotList"
        }
        if (failures.isNotEmpty()) fail("${failures.size} de ${cases.length()} búsquedas distintas:\n" + failures.take(6).joinToString("\n"))
        assertTrue(cases.length() > 0)
    }
}
