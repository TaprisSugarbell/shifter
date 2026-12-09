package dev.shifter.mobile

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/**
 * Las reglas del móvil (Engine) deben decidir lo mismo que la PC (routes.py).
 * parity.json lo genera shifter/tools/make_parity.py lanzando 400 cambios aleatorios contra la API real.
 */
class EngineParityTest {
    @After fun vuelveAHoy() { Engine.hoyDePrueba = null }

    @Test fun sameDecisionsAsThePc() {
        val text = javaClass.classLoader!!.getResource("parity.json")!!.readText()
        val file = JSONObject(text)
        // «hoy» es el día en que se grabó el caso: la regla de los días pasados tiene que decidir lo
        // mismo que decidió la PC entonces, o el test se caería solo al pasar el tiempo
        Engine.hoyDePrueba = file.optString("generated").ifEmpty { null }
        val steps = file.getJSONArray("steps")
        val failures = mutableListOf<String>()
        for (i in 0 until steps.length()) {
            val s = steps.getJSONObject(i)
            val before = ShifterState.parse(s.getJSONObject("before"))
            val pid = s.getInt("person")
            val what = "#$i ${s.getString("method")} ${s.getString("path")} ${s.opt("body")}"
            val after = try {
                Engine.run(before, s.getString("method"), s.getString("path"), s.optJSONObject("body")).first
            } catch (e: RuleError) {
                if (s.getBoolean("ok")) failures += "$what\n  PC: ok · móvil: ${e.message}"
                else if (e.message != s.optString("error")) failures += "$what\n  PC: ${s.optString("error")} · móvil: ${e.message}"
                continue
            }
            if (!s.getBoolean("ok")) { failures += "$what\n  PC: ${s.optString("error")} · móvil: ok"; continue }
            val expected = s.getJSONObject("after")
            val got = after.assignments.filter { it.personId == pid }.groupBy { it.date }
                .mapValues { (_, l) -> l.map { "${it.shiftId}/${it.task}/${if (it.isLead) "True" else "False"}/${it.customStart ?: "None"}/${it.customEnd ?: "None"}" }.sorted() }
            val exp = expected.keys().asSequence().associateWith { d -> expected.getJSONArray(d).let { a -> (0 until a.length()).map { a.getString(it) }.sorted() } }
            val diff = (got.keys + exp.keys).filter { got[it].orEmpty() != exp[it].orEmpty() }.sorted()
            if (diff.isNotEmpty()) failures += "$what\n  " + diff.take(4).joinToString("\n  ") { "$it PC=${exp[it]} móvil=${got[it]}" }
            val m = s.getJSONArray("manual")
            val expManual = (0 until m.length()).map { m.getJSONArray(it).let { a -> a.getInt(0) to a.getString(1) } }.toSet()
            if (after.manualChanges != expManual) failures += "$what\n  marcas distintas"
            if (s.has("saldo")) {
                val saldo = after.balance.filter { it.personId == pid }.sumOf { it.minutes }
                if (saldo != s.getInt("saldo")) failures += "$what\n  saldo PC=${s.getInt("saldo")} móvil=$saldo"
                val adj = after.swaps.count { it.personA == pid && it.personB == pid }
                if (adj != s.getInt("adjusts")) failures += "$what\n  ajustes PC=${s.getInt("adjusts")} móvil=$adj"
            }
        }
        if (failures.isNotEmpty()) fail("${failures.size} de ${steps.length()} pasos distintos:\n" + failures.take(12).joinToString("\n"))
        assertEquals(400, steps.length())
    }
}
