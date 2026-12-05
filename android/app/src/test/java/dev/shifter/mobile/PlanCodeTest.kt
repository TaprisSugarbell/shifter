package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PlanCodeTest {
    private val from = LocalDate.of(2027, 1, 1)

    private fun text(vararg blocks: String) = (listOf("SHFP1", from.toString(), "M,T,N,L,D") + blocks).joinToString(";")

    @Test
    fun `ida y vuelta por el formato comprimido`() {
        val plain = text("Angela:" + "01234".repeat(73), "Javier:" + "-".repeat(365))
        val packed = PlanCode.pack(plain)
        assertTrue(packed.startsWith("SHFP1:"))
        assertEquals(plain, PlanCode.unpack(packed))
        assertEquals(plain, PlanCode.unpack(PlanCode.link(packed))) // tal como viene del QR
        val plan = PlanCode.decode(packed)!!
        assertEquals(from, plan.from)
        assertEquals(LocalDate.of(2027, 12, 31), plan.to)
        assertEquals(2, plan.people.size)
        assertEquals(365, plan.people[0].days.size)
        assertEquals(listOf("M"), plan.people[0].days[0])
        assertEquals(365, plan.people[0].painted)
        assertEquals(0, plan.people[1].painted)
    }

    @Test
    fun `un ano de una persona cabe en un QR`() {
        val packed = PlanCode.pack(text("Angela:" + "01234".repeat(73)))
        assertTrue("el código ocupa ${packed.length}", packed.length < 400)
        val m = Qr.encode(PlanCode.link(packed)) // lanza si no cupiera
        assertTrue(m.size <= 17 + 4 * Qr.MAX_VERSION)
    }

    @Test
    fun `dias con dos turnos`() {
        val plan = PlanCode.decode(PlanCode.pack(text("Yo:" + "-".repeat(10) + "+3=0,3=1")))!!
        assertEquals(listOf("M", "T"), plan.people[0].days[2])
        assertEquals(1, plan.people[0].painted)
    }

    @Test
    fun `rechaza lo que no es un codigo o viene roto`() {
        assertNull(PlanCode.decode("hola"))
        assertNull(PlanCode.decode("SHFP1:esto-no-es-deflate"))
        val packed = PlanCode.pack(text("Yo:" + "0".repeat(10)))
        assertNotNull(PlanCode.decode(packed))
        val roto = packed.dropLast(6) + "AAAAAA" // la suma de control del deflate lo caza
        assertNull(PlanCode.decode(roto))
        assertTrue(PlanCode.looksLike(packed))
        assertTrue(PlanCode.looksLike(PlanCode.link(packed)))
        assertTrue(!PlanCode.looksLike("SHF1;2026-12;Yo;M;" + "0".repeat(31) + ";"))
    }
}
