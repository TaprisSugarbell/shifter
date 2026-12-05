package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

class MonthCodeTest {
    private fun plan(code: String) = MonthCode.decode(code)!!

    @Test
    fun `ida y vuelta de un mes`() {
        val code = "SHF1;2026-12;Angela;M,T,N,L,D;" + "MTNLD".indices.joinToString("") { "" } +
            "0123401234012340123401234012340" + ";"
        val p = plan(code)
        assertEquals(YearMonth.of(2026, 12), p.month)
        assertEquals("Angela", p.name)
        assertEquals(31, p.days.size)
        assertEquals(listOf("M"), p.days[YearMonth.of(2026, 12).atDay(1)])
        assertEquals(listOf("D"), p.days[YearMonth.of(2026, 12).atDay(5)])
        assertEquals(31, p.painted)
    }

    @Test
    fun `dias vacios y segundo turno`() {
        val letters = "-".repeat(29) + "1"
        val p = plan("SHF1;2026-11;Yo;M,T;$letters;3=0,3=1")
        assertEquals(30, p.days.size)
        assertTrue(p.days[YearMonth.of(2026, 11).atDay(1)]!!.isEmpty())
        assertEquals(listOf("M", "T"), p.days[YearMonth.of(2026, 11).atDay(3)])
        assertEquals(2, p.painted) // el día 3 y el 30
    }

    @Test
    fun `acepta el enlace del QR y rechaza basura`() {
        val letters = "M".let { "0".repeat(31) }
        assertEquals("Yo", plan("shifter://m/SHF1;2026-12;Yo;M;$letters;").name)
        assertEquals("Ana Ruiz", plan("shifter://m/SHF1;2026-12;Ana%20Ruiz;M;$letters;").name)
        assertNull(MonthCode.decode("https://ejemplo.com"))
        assertNull(MonthCode.decode("SHF1;2026-12;Yo;M;000;")) // le faltan días
        assertNull(MonthCode.decode("SHF1;2026-13;Yo;M;$letters;")) // mes inválido
        assertNull(MonthCode.decode("SHF1;2026-12;Yo;M;${"9".repeat(31)};")) // turno que no existe
    }
}
