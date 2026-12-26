package dev.shifter.mobile

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** El salario del móvil (sin PC) debe salir igual que el de la web: casos de web/tools/make_finance_cases.py. */
class FinanceTest {
    private val data = JSONObject(javaClass.classLoader!!.getResource("finance.json")!!.readText())
    private val st = ShifterState.parse(JSONObject().put("settings", data.getJSONObject("settings"))
        .put("shifts", data.getJSONArray("shifts")).put("assignments", data.getJSONArray("assignments")))

    @Test fun sameAsTheWeb() {
        val cases = data.getJSONArray("cases")
        val failures = mutableListOf<String>()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val r = Finance.compute(st, c.getInt("person_id"), YearMonth.of(c.getInt("year"), c.getInt("month")))
            val exp = c.getJSONArray("lines").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                .map { FinanceLine(it.getString("label"), it.getString("detail"), it.getDouble("amount"), it.getString("kind"), it.optString("code")) }
            val notes = c.getJSONArray("notes").let { a -> (0 until a.length()).map { a.getString(it) } }
            val tag = "#$i ${c.getString("label")} persona ${c.getInt("person_id")}"
            if (r.lines != exp) failures += "$tag\n  web=$exp\n  app=${r.lines}"
            if (r.net != c.getDouble("net") || r.base != c.getDouble("base")) failures += "$tag neto ${c.getDouble("net")} ≠ ${r.net}"
            if (r.notes != notes) failures += "$tag notas $notes ≠ ${r.notes}"
            if (r.label != c.getString("label") || r.payDate?.toString() != c.optString("pay_date")) failures += "$tag fecha/etiqueta"
        }
        if (failures.isNotEmpty()) fail("${failures.size} de ${cases.length()} pagos distintos:\n" + failures.take(5).joinToString("\n"))
    }

    @Test fun decemberMatchesThePayslipExample() {
        assertEquals(554.24, Finance.compute(st, 1, YearMonth.of(2026, 12)).net, 0.0)
    }

    @Test fun raisesAndOwnBaseAreSavedPerPerson() {
        val s1 = Finance.withPerson(mapOf(), 7, 600.0, listOf(Raise("2027-02", 10.0), Raise("2026-12", 5.0)))
        val settings = mapOf("finance" to s1)
        val rates = Finance.rates(settings)
        assertEquals(600.0, Finance.baseFor(settings, rates, 7, YearMonth.of(2026, 11)), 0.0)
        assertEquals(605.0, Finance.baseFor(settings, rates, 7, YearMonth.of(2026, 12)), 0.0)
        assertEquals(615.0, Finance.baseFor(settings, rates, 7, YearMonth.of(2027, 3)), 0.0)
        // quien no tiene base propia se queda con la de serie, el mínimo del país
        assertEquals(408.80, Finance.baseFor(settings, rates, 8, YearMonth.of(2027, 3)), 0.0)
        val s2 = Finance.withRates(mapOf("finance" to s1), mapOf("afp" to 8.0))
        assertEquals(8.0, Finance.rates(mapOf("finance" to s2)).getValue("afp"), 0.0)
        assertEquals(2, Finance.raises(mapOf("finance" to s2), 7).size)
        assertEquals(7.25, Finance.rates(mapOf("finance" to "no es json")).getValue("afp"), 0.0)
    }

    @Test fun nextPayRollsAfterPayDay() {
        val s = ShifterState(emptyList(), emptyList(), emptyList(), emptyList(), true, mapOf("pay_day" to "22"))
        assertEquals(YearMonth.of(2026, 12), Finance.nextPayMonth(s, LocalDate.of(2026, 12, 22)))
        assertEquals(YearMonth.of(2027, 1), Finance.nextPayMonth(s, LocalDate.of(2026, 12, 23)))
    }

    @Test fun planCryptoRoundTripAndTamper() {
        val text = """{"format":"shifter-plan","version":1,"name":"Ñandú 💰"}"""
        val enc = JSONObject(PlanCrypto.encrypt(text))
        assertTrue(PlanCrypto.isEncrypted(enc))
        assertFalse(enc.toString().contains("Ñandú"))
        assertEquals(text, PlanCrypto.decrypt(enc))
        val bad = JSONObject(enc.toString()).put("data", enc.getString("data").reversed())
        try { PlanCrypto.decrypt(bad); fail("abrió un plan alterado") } catch (_: IllegalArgumentException) {}
        for (n in listOf(0, 1, 2, 3, 31, 32, 33, 100)) {
            val b = ByteArray(n) { (it * 37).toByte() }
            assertTrue(b.contentEquals(PlanCrypto.B64.decode(PlanCrypto.B64.encode(b))))
        }
    }

    @Test fun readsPlanEncryptedByTheWeb() {
        val res = javaClass.classLoader!!.getResource("plan_web.shifter") ?: return
        val offer = PlanFile.read(res.readText())
        assertEquals("Prueba", offer.name)
        assertTrue(offer.days > 0)
    }
}
