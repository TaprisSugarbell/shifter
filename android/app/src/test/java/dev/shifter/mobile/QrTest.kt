package dev.shifter.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * El QR va escrito a mano (no hay librería), así que estas pruebas comprueban lo que se puede
 * comprobar sin un lector: tamaños, patrones fijos y que la matriz de un texto conocido no cambie.
 * El volcado de [dump] se comparó además con un generador independiente en el navegador.
 */
class QrTest {
    @Test
    fun `tamano segun la version`() {
        assertEquals(21, Qr.encode("hola").size) // versión 1
        assertEquals(21, Qr.encode("x".repeat(14)).size)
        val medio = Qr.encode("x".repeat(100))
        assertEquals(17 + 4 * 6, medio.size) // 100 bytes → versión 6 con corrección M
    }

    @Test
    fun `patrones de posicion en las tres esquinas`() {
        val m = Qr.encode("SHF1;2026-12;Angela;M,T,N,L,D;0123401234012340123401234012340")
        val n = m.size
        for ((r0, c0) in listOf(0 to 0, 0 to n - 7, n - 7 to 0)) {
            assertTrue(m[r0][c0])
            assertTrue(m[r0 + 3][c0 + 3]) // centro negro
            assertTrue(!m[r0 + 1][c0 + 1]) // anillo blanco
            assertTrue(m[r0 + 6][c0 + 6])
        }
        assertTrue(m[n - 8][8]) // módulo siempre negro
        for (i in 8 until n - 8) assertEquals(i % 2 == 0, m[6][i]) // temporizador
    }

    @Test
    fun `la matriz de un texto fijo no cambia`() {
        val m = Qr.encode("SHIFTER")
        val dump = m.joinToString("\n") { row -> row.joinToString("") { if (it) "1" else "0" } }
        // referencia generada con esta misma versión y comprobada con un lector externo
        val expected = File("src/test/resources/qr_shifter.txt")
        if (!expected.exists()) {
            expected.parentFile.mkdirs()
            expected.writeText(dump)
            return
        }
        assertEquals(expected.readText().trim(), dump.trim())
    }
}

/** La misma entrada con la misma máscara tiene que dar la matriz de un generador conocido. */
class QrReferenceTest {
    @org.junit.Test
    fun `igual que un generador independiente`() {
        val m = Qr.encode("SHIFTER", "M", forceMask = 7)
        val dump = m.joinToString("|") { r -> r.joinToString("") { if (it) "1" else "0" } }
        val ref = java.io.File("src/test/resources/qr_ref_shifter_mask7.txt").readLines().filter { it.isNotBlank() }.joinToString("|")
        org.junit.Assert.assertEquals(ref, dump)
    }
}

/**
 * Cada versión (1 a 20) y corrección (M y L) tiene que dar la misma matriz que un generador
 * externo. Las referencias se sacaron con qrcode-generator en el navegador: version, corrección,
 * longitud del texto, máscara y huella FNV-1a de la matriz.
 */
class QrVersionTest {
    @org.junit.Test
    fun `igual al generador externo en todas las versiones`() {
        val lines = java.io.File("src/test/resources/qr_ref_versions.txt").readLines().filter { it.isNotBlank() }
        org.junit.Assert.assertEquals(40, lines.size)
        for (line in lines) {
            val (ecc, v, len, mask, ref) = line.split(" ")
            val m = Qr.encode("A".repeat(len.toInt()), ecc, forceMask = mask.toInt())
            org.junit.Assert.assertEquals("version $v$ecc", ref, hash(m))
            org.junit.Assert.assertEquals("tamaño $v", 17 + 4 * v.toInt(), m.size)
        }
    }

    private fun hash(m: Array<BooleanArray>): String {
        var h = 2166136261u
        for (row in m) for (v in row) { h = h xor (if (v) 1u else 0u); h *= 16777619u }
        return h.toString(16)
    }
}
