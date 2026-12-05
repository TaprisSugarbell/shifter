package dev.shifter.mobile

/**
 * Generador de códigos QR (solo modo byte, versiones 1 a 10, corrección M o L).
 *
 * La app no tiene ninguna librería de QR y no se pueden añadir dependencias sin red, así que va
 * escrito aquí. Es lo justo para el código de un mes (~90 bytes): nada de kanji, numérico ni
 * versiones grandes. Devuelve la matriz de módulos; pintarla es cosa de la pantalla.
 */
object Qr {
    /** (correctoras por bloque, bloques grupo 1, datos grupo 1, bloques grupo 2, datos grupo 2) */
    private val SPEC_M = listOf(
        intArrayOf(10, 1, 16, 0, 0), intArrayOf(16, 1, 28, 0, 0), intArrayOf(26, 1, 44, 0, 0),
        intArrayOf(18, 2, 32, 0, 0), intArrayOf(24, 2, 43, 0, 0), intArrayOf(16, 4, 27, 0, 0),
        intArrayOf(18, 4, 31, 0, 0), intArrayOf(22, 2, 38, 2, 39), intArrayOf(22, 3, 36, 2, 37),
        intArrayOf(26, 4, 43, 1, 44), intArrayOf(30, 1, 50, 4, 51), intArrayOf(22, 6, 36, 2, 37),
        intArrayOf(22, 8, 37, 1, 38), intArrayOf(24, 4, 40, 5, 41), intArrayOf(24, 5, 41, 5, 42),
        intArrayOf(28, 7, 45, 3, 46), intArrayOf(28, 10, 46, 1, 47), intArrayOf(26, 9, 43, 4, 44),
        intArrayOf(26, 3, 44, 11, 45), intArrayOf(26, 3, 41, 13, 42),
    )
    private val SPEC_L = listOf(
        intArrayOf(7, 1, 19, 0, 0), intArrayOf(10, 1, 34, 0, 0), intArrayOf(15, 1, 55, 0, 0),
        intArrayOf(20, 1, 80, 0, 0), intArrayOf(26, 1, 108, 0, 0), intArrayOf(18, 2, 68, 0, 0),
        intArrayOf(20, 2, 78, 0, 0), intArrayOf(24, 2, 97, 0, 0), intArrayOf(30, 2, 116, 0, 0),
        intArrayOf(18, 2, 68, 2, 69), intArrayOf(20, 4, 81, 0, 0), intArrayOf(24, 2, 92, 2, 93),
        intArrayOf(26, 4, 107, 0, 0), intArrayOf(30, 3, 115, 1, 116), intArrayOf(22, 5, 87, 1, 88),
        intArrayOf(24, 5, 98, 1, 99), intArrayOf(28, 1, 107, 5, 108), intArrayOf(30, 5, 120, 1, 121),
        intArrayOf(28, 3, 113, 4, 114), intArrayOf(28, 3, 107, 5, 108),
    )
    private val ALIGN = listOf(
        intArrayOf(), intArrayOf(6, 18), intArrayOf(6, 22), intArrayOf(6, 26), intArrayOf(6, 30),
        intArrayOf(6, 34), intArrayOf(6, 22, 38), intArrayOf(6, 24, 42), intArrayOf(6, 26, 46), intArrayOf(6, 28, 50),
        intArrayOf(6, 30, 54), intArrayOf(6, 32, 58), intArrayOf(6, 34, 62), intArrayOf(6, 26, 46, 66),
        intArrayOf(6, 26, 48, 70), intArrayOf(6, 26, 50, 74), intArrayOf(6, 30, 54, 78), intArrayOf(6, 30, 56, 82),
        intArrayOf(6, 30, 58, 86), intArrayOf(6, 34, 62, 90),
    )
    /** Bits sobrantes al final del área de datos. */
    private fun remainder(version: Int) = when (version) {
        in 2..6 -> 7
        in 14..20 -> 3
        else -> 0
    }

    private fun spec(version: Int, ecc: String) = (if (ecc == "L") SPEC_L else SPEC_M)[version - 1]
    fun dataBytesFor(version: Int, ecc: String) = dataBytes(version, ecc)

    internal fun specFor(version: Int, ecc: String) = spec(version, ecc)

    private fun dataBytes(version: Int, ecc: String) = spec(version, ecc).let { it[1] * it[2] + it[3] * it[4] }

    /** La versión más grande con tablas aquí; da para ~660 bytes con corrección M. */
    const val MAX_VERSION = 20

    /** Cuántos bytes caben con esa corrección (sin contar la cabecera de 2 o 3 bytes). */
    fun capacity(ecc: String = "M") = dataBytes(MAX_VERSION, ecc) - 3

    /** Matriz de módulos (true = negro) para [text]. Lanza si no cabe ni en la versión 20. */
    fun encode(text: String, ecc: String = "M", forceMask: Int = -1): Array<BooleanArray> {
        val data = text.toByteArray(Charsets.UTF_8)
        val version = (1..MAX_VERSION).firstOrNull { v ->
            val header = 4 + (if (v >= 10) 16 else 8)
            header + data.size * 8 <= dataBytes(v, ecc) * 8
        } ?: throw IllegalArgumentException("El texto no cabe en un QR de este tamaño")
        return encodeSpec(text, version, ecc, spec(version, ecc), forceMask)
    }

    /** El mismo dibujo con una tabla de bloques dada; así se comprueban las tablas una a una. */
    internal fun encodeSpec(text: String, version: Int, ecc: String, blockSpec: IntArray, forceMask: Int = -1): Array<BooleanArray> {
        val data = text.toByteArray(Charsets.UTF_8)
        val bits = BitBuffer()
        bits.put(4, 4) // modo byte
        bits.put(data.size, if (version >= 10) 16 else 8)
        for (b in data) bits.put(b.toInt() and 0xFF, 8)
        val capacity = (blockSpec[1] * blockSpec[2] + blockSpec[3] * blockSpec[4]) * 8
        bits.put(0, minOf(4, capacity - bits.size)) // terminador
        while (bits.size % 8 != 0) bits.put(0, 1)
        var pad = 0xEC
        while (bits.size < capacity) { bits.put(pad, 8); pad = if (pad == 0xEC) 0x11 else 0xEC }

        val all = interleave(bits.bytes(), blockSpec)
        val size = 17 + version * 4
        var best: Array<BooleanArray>? = null
        var bestScore = Int.MAX_VALUE
        for (mask in 0..7) {
            if (forceMask in 0..7 && mask != forceMask) continue
            val m = draw(size, version, ecc, all, mask)
            val score = penalty(m)
            if (score < bestScore) { bestScore = score; best = m }
        }
        return best!!
    }

    // --- datos y corrección de errores ---

    private fun interleave(data: ByteArray, blockSpec: IntArray): IntArray {
        val (ecLen, g1, d1, g2, d2) = blockSpec.let { Quint(it[0], it[1], it[2], it[3], it[4]) }
        val blocks = mutableListOf<IntArray>()
        val ecBlocks = mutableListOf<IntArray>()
        var pos = 0
        for (i in 0 until g1 + g2) {
            val n = if (i < g1) d1 else d2
            val block = IntArray(n) { data[pos + it].toInt() and 0xFF }
            pos += n
            blocks += block
            ecBlocks += rs(block, ecLen)
        }
        val out = mutableListOf<Int>()
        for (i in 0 until maxOf(d1, d2)) for (b in blocks) if (i < b.size) out += b[i]
        for (i in 0 until ecLen) for (b in ecBlocks) out += b[i]
        return out.toIntArray()
    }

    private data class Quint(val a: Int, val b: Int, val c: Int, val d: Int, val e: Int)

    private val EXP = IntArray(512)
    private val LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            EXP[i] = x
            LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) EXP[i] = EXP[i - 255]
    }

    private fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

    /** Códigos correctores Reed-Solomon del bloque. */
    private fun rs(block: IntArray, ecLen: Int): IntArray {
        var gen = intArrayOf(1)
        for (i in 0 until ecLen) {
            val next = IntArray(gen.size + 1)
            for (j in gen.indices) { // gen * (x + α^i)
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor mul(gen[j], EXP[i])
            }
            gen = next
        }
        val res = IntArray(block.size + ecLen)
        block.copyInto(res)
        for (i in block.indices) {
            val factor = res[i]
            if (factor == 0) continue
            for (j in gen.indices) res[i + j] = res[i + j] xor mul(gen[j], factor)
        }
        return IntArray(ecLen) { res[block.size + it] }
    }

    // --- dibujo ---

    private fun draw(size: Int, version: Int, ecc: String, data: IntArray, mask: Int): Array<BooleanArray> {
        val m = Array(size) { BooleanArray(size) }
        val used = Array(size) { BooleanArray(size) }
        fun put(r: Int, c: Int, v: Boolean) { if (r in 0 until size && c in 0 until size) { m[r][c] = v; used[r][c] = true } }
        fun finder(r0: Int, c0: Int) {
            for (r in -1..7) for (c in -1..7) {
                val rr = r0 + r
                val cc = c0 + c
                if (rr !in 0 until size || cc !in 0 until size) continue
                val on = (r in 0..6 && (c == 0 || c == 6)) || (c in 0..6 && (r == 0 || r == 6)) || (r in 2..4 && c in 2..4)
                put(rr, cc, on)
            }
        }
        finder(0, 0); finder(0, size - 7); finder(size - 7, 0)
        for (i in 8 until size - 8) { // temporizadores
            put(6, i, i % 2 == 0)
            put(i, 6, i % 2 == 0)
        }
        val centers = ALIGN[version - 1]
        for (a in centers) for (b in centers) {
            if ((a == 6 && b == 6) || (a == 6 && b == size - 7) || (a == size - 7 && b == 6)) continue
            for (r in -2..2) for (c in -2..2) put(a + r, b + c, r == -2 || r == 2 || c == -2 || c == 2 || (r == 0 && c == 0))
        }
        put(size - 8, 8, true) // módulo siempre negro
        // reserva de formato
        for (i in 0..8) { if (!used[8][i]) put(8, i, false); if (!used[i][8]) put(i, 8, false) }
        for (i in 0..7) { put(8, size - 1 - i, false); put(size - 1 - i, 8, false) }
        if (version >= 7) for (i in 0 until 18) {
            val r = i / 3
            val c = i % 3
            put(size - 11 + c, r, false); put(r, size - 11 + c, false)
        }

        // datos en zigzag desde abajo a la derecha
        var bit = 0
        val total = data.size * 8 + remainder(version)
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col-- // la columna del temporizador no lleva datos
            for (i in 0 until size) {
                val row = if (upward) size - 1 - i else i
                for (k in 0..1) {
                    val c = col - k
                    if (used[row][c]) continue
                    var v = false
                    if (bit < total && bit < data.size * 8) v = (data[bit / 8] shr (7 - bit % 8)) and 1 == 1
                    bit++
                    m[row][c] = v xor maskAt(mask, row, c)
                    used[row][c] = true
                }
            }
            upward = !upward
            col -= 2
        }

        // formato (tipo de corrección + máscara) y, desde la versión 7, el número de versión
        val fmt = format(ecc, mask)
        for (i in 0..5) m[8][i] = fmt[i]
        m[8][7] = fmt[6]; m[8][8] = fmt[7]; m[7][8] = fmt[8]
        for (i in 9..14) m[14 - i][8] = fmt[i]
        for (i in 0..6) m[size - 1 - i][8] = fmt[i]
        for (i in 7..14) m[8][size - 15 + i] = fmt[i] // la copia horizontal empieza en la columna size-8
        m[size - 8][8] = true
        if (version >= 7) {
            val vbits = versionBits(version)
            for (i in 0 until 18) {
                val on = (vbits shr i) and 1 == 1
                val r = i / 3
                val c = i % 3
                m[size - 11 + c][r] = on
                m[r][size - 11 + c] = on
            }
        }
        return m
    }

    private fun maskAt(mask: Int, r: Int, c: Int): Boolean = when (mask) {
        0 -> (r + c) % 2 == 0
        1 -> r % 2 == 0
        2 -> c % 3 == 0
        3 -> (r + c) % 3 == 0
        4 -> (r / 2 + c / 3) % 2 == 0
        5 -> (r * c) % 2 + (r * c) % 3 == 0
        6 -> ((r * c) % 2 + (r * c) % 3) % 2 == 0
        else -> ((r + c) % 2 + (r * c) % 3) % 2 == 0
    }

    /** 15 bits de formato (BCH) en el orden en que se colocan. */
    private fun format(ecc: String, mask: Int): BooleanArray {
        val eccBits = if (ecc == "L") 1 else 0 // L = 01, M = 00
        var value = (eccBits shl 3) or mask
        var rem = value
        for (i in 0 until 10) rem = (rem shl 1) xor (if ((rem shr 9) and 1 == 1) 0x537 else 0)
        value = ((value shl 10) or (rem and 0x3FF)) xor 0x5412
        return BooleanArray(15) { (value shr (14 - it)) and 1 == 1 } // del bit más significativo al menos
    }

    /** 18 bits de versión (BCH), del menos significativo al más. */
    private fun versionBits(version: Int): Int {
        var rem = version
        for (i in 0 until 12) rem = (rem shl 1) xor (if ((rem shr 11) and 1 == 1) 0x1F25 else 0)
        return (version shl 12) or (rem and 0xFFF)
    }

    // --- elección de máscara ---

    private fun penalty(m: Array<BooleanArray>): Int {
        val n = m.size
        var score = 0
        // 1: cinco o más seguidos del mismo color
        for (i in 0 until n) for (dir in 0..1) {
            var run = 1
            for (j in 1 until n) {
                val a = if (dir == 0) m[i][j] else m[j][i]
                val b = if (dir == 0) m[i][j - 1] else m[j - 1][i]
                if (a == b) { run++; if (run == 5) score += 3 else if (run > 5) score++ } else run = 1
            }
        }
        // 2: bloques de 2x2
        for (r in 0 until n - 1) for (c in 0 until n - 1) {
            val v = m[r][c]
            if (v == m[r][c + 1] && v == m[r + 1][c] && v == m[r + 1][c + 1]) score += 3
        }
        // 3: patrón 1011101 con cuatro claros a un lado
        val a = booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false)
        val b = booleanArrayOf(false, false, false, false, true, false, true, true, true, false, true)
        for (i in 0 until n) for (j in 0..n - 11) {
            val row = BooleanArray(11) { m[i][j + it] }
            val col = BooleanArray(11) { m[j + it][i] }
            if (row.contentEquals(a) || row.contentEquals(b)) score += 40
            if (col.contentEquals(a) || col.contentEquals(b)) score += 40
        }
        // 4: proporción de negro
        val dark = m.sumOf { row -> row.count { it } }
        val pct = dark * 100 / (n * n)
        score += 10 * (kotlin.math.abs(pct - 50) / 5)
        return score
    }

    private class BitBuffer {
        private val list = ArrayList<Boolean>()
        val size get() = list.size
        fun put(value: Int, bits: Int) { for (i in bits - 1 downTo 0) list += (value shr i) and 1 == 1 }
        fun bytes(): ByteArray {
            val out = ByteArray(list.size / 8)
            for (i in list.indices) if (list[i]) out[i / 8] = (out[i / 8].toInt() or (1 shl (7 - i % 8))).toByte()
            return out
        }
    }
}
