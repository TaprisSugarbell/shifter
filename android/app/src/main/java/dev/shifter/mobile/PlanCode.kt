package dev.shifter.mobile

import java.time.LocalDate
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Código compacto de un tramo de días (un año, varios meses) de una o varias personas.
 *
 * Es el hermano mayor de [MonthCode]: mismo truco (una letra por día y los turnos por su letra,
 * no por id) pero con fecha de inicio libre, varias personas y comprimido con deflate. Un año de
 * una persona pasa de ~400 bytes a ~180, que entran en un QR; el equipo entero de un año ocupa
 * ~770 bytes y ya solo cabe en un archivo.
 *
 * Texto antes de comprimir:
 *   SHFP1;2027-01-01;M,T,N,L,D,A,I,V,NT,P;Angela:0123-4…+12=1,40=2;Javier:…
 */
object PlanCode {
    const val PREFIX = "SHFP1"
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val LINK = "shifter://p/"

    /** Los turnos de una persona día a día desde [Plan.from]. */
    data class Person(val name: String, val days: List<List<String>>) {
        val painted: Int get() = days.count { it.isNotEmpty() }
    }

    data class Plan(val from: LocalDate, val people: List<Person>) {
        val days: Int get() = people.maxOfOrNull { it.days.size } ?: 0
        val to: LocalDate get() = from.plusDays((days - 1).coerceAtLeast(0).toLong())
    }

    /** Arma el texto del tramo [from]..[to] para esas personas, tal como está en [st]. */
    fun build(st: ShifterState, personIds: List<Int>, from: LocalDate, to: LocalDate): String {
        val total = (java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1).toInt()
        require(total in 1..3700) { "El tramo es demasiado largo" }
        val perPerson = personIds.mapNotNull { id ->
            val person = st.person(id) ?: return@mapNotNull null
            val days = (0 until total).map { i ->
                st.of(id, from.plusDays(i.toLong()).toString())
                    .sortedWith(ShifterState.cellOrder(st))
                    .mapNotNull { st.shift(it.shiftId)?.abbr?.uppercase()?.takeIf(String::isNotEmpty) }
            }
            Person(person.name.replace(Regex("[;:+]"), " ").trim(), days)
        }
        val legend = perPerson.flatMap { it.days.flatten() }.distinct()
        require(legend.size <= ALPHABET.length) { "Demasiados turnos distintos" }
        val blocks = perPerson.map { p ->
            val letters = StringBuilder()
            val extra = mutableListOf<String>()
            p.days.forEachIndexed { i, list ->
                letters.append(if (list.isEmpty()) '-' else ALPHABET[legend.indexOf(list[0])])
                for (s in list.drop(1)) extra += "${i + 1}=${ALPHABET[legend.indexOf(s)]}"
            }
            p.name + ":" + letters + if (extra.isEmpty()) "" else "+" + extra.joinToString(",")
        }
        return (listOf(PREFIX, from.toString(), legend.joinToString(",")) + blocks).joinToString(";")
    }

    /** El texto comprimido y en base64: lo que va en el QR, en el archivo o se pega a mano. */
    fun pack(text: String): String = PREFIX + ":" + b64encode(deflate(text.toByteArray(Charsets.UTF_8)))

    /** Deshace [pack]; null si no es un código o viene roto (deflate avisa por su suma de control). */
    fun unpack(raw: String): String? {
        var body = raw.trim()
        if (body.contains(LINK)) body = body.substringAfter(LINK)
        if (body.contains("$PREFIX:")) body = body.substringAfter("$PREFIX:")
        body = body.trim()
        if (body.isEmpty()) return null
        val bytes = runCatching { inflate(b64decode(body)) }.getOrNull() ?: return null
        val text = String(bytes, Charsets.UTF_8)
        return text.takeIf { it.startsWith(PREFIX) }
    }

    /** ¿Este texto (pegado, leído de un QR o de un archivo) es un código compacto? */
    fun looksLike(raw: String): Boolean {
        val t = raw.trim()
        return t.contains(LINK) || t.contains("$PREFIX:")
    }

    /** El enlace del QR; la cámara del otro móvil abre la app con él. */
    fun link(packed: String): String = LINK + packed.substringAfter("$PREFIX:")

    /** Lee el texto ya descomprimido. */
    fun parse(text: String): Plan? {
        val parts = text.trim().split(";")
        if (parts.size < 4 || parts[0] != PREFIX) return null
        val from = runCatching { LocalDate.parse(parts[1]) }.getOrNull() ?: return null
        val legend = parts[2].split(",").filter { it.isNotBlank() }
        if (legend.isEmpty()) return null
        val people = mutableListOf<Person>()
        for (block in parts.drop(3)) {
            val name = block.substringBefore(":", "").trim()
            val rest = block.substringAfter(":", "")
            if (name.isEmpty() || rest.isEmpty()) return null
            val letters = rest.substringBefore("+")
            val days = letters.map { ch ->
                if (ch == '-') mutableListOf()
                else {
                    val idx = ALPHABET.indexOf(ch)
                    if (idx < 0 || idx >= legend.size) return null
                    mutableListOf(legend[idx])
                }
            }
            for (token in rest.substringAfter("+", "").split(",").filter { it.isNotBlank() }) {
                val day = token.substringBefore('=').toIntOrNull() ?: return null
                val idx = ALPHABET.indexOf(token.substringAfter('=').firstOrNull() ?: return null)
                if (day !in 1..days.size || idx < 0 || idx >= legend.size) return null
                days[day - 1].add(legend[idx])
            }
            people += Person(name, days)
        }
        return if (people.isEmpty()) null else Plan(from, people)
    }

    /** Lee un código completo (pegado, de un QR o de un archivo) hasta el plan. */
    fun decode(raw: String): Plan? = unpack(raw)?.let(::parse)

    // --- deflate y base64 a mano (java.util.Base64 pide Android 8 y la app llega a Android 7) ---

    private fun deflate(data: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        d.setInput(data)
        d.finish()
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun inflate(data: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(data)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!inf.finished()) {
            val n = inf.inflate(buf)
            if (n == 0 && inf.needsInput()) throw IllegalArgumentException("código incompleto")
            out.write(buf, 0, n)
            if (out.size() > 1 shl 20) throw IllegalArgumentException("código demasiado grande")
        }
        inf.end()
        return out.toByteArray()
    }

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private fun b64encode(data: ByteArray): String {
        val sb = StringBuilder()
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 0xFF else -1
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 0xFF else -1
            sb.append(B64[b0 shr 2])
            sb.append(B64[((b0 and 3) shl 4) or (if (b1 >= 0) b1 shr 4 else 0)])
            if (b1 >= 0) sb.append(B64[((b1 and 15) shl 2) or (if (b2 >= 0) b2 shr 6 else 0)])
            if (b2 >= 0) sb.append(B64[b2 and 63])
            i += 3
        }
        return sb.toString()
    }

    private fun b64decode(text: String): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (ch in text) {
            val v = B64.indexOf(ch)
            if (v < 0) {
                if (ch.isWhitespace() || ch == '=') continue
                throw IllegalArgumentException("carácter que no es del código: $ch")
            }
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }
}
