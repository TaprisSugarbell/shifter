package dev.shifter.mobile

import java.time.LocalDate
import java.time.YearMonth

/**
 * Código compacto del mes de una persona, pensado para un QR.
 *
 * Un mes son ~90 caracteres: una letra por día (índice en la lista de turnos que va dentro) y los
 * días con dos turnos aparte. No lleva tareas, saldo ni cambios: es «qué turno toca cada día».
 * El que lo recibe empareja los turnos por su letra, así que no hace falta que los ids coincidan.
 *
 *   SHF1;2026-12;Angela;M,T,N,L,D,A,I,V,NT,P;0-123…;12=1
 */
object MonthCode {
    const val PREFIX = "SHF1"
    private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"

    /** Lo que lleva el código: el mes, de quién es y qué turnos (por letra) tiene cada día. */
    data class Plan(val month: YearMonth, val name: String, val days: Map<LocalDate, List<String>>) {
        val painted: Int get() = days.count { it.value.isNotEmpty() }
    }

    /** Arma el código del mes [ym] de [personId] con lo que hay ahora en [st]. */
    fun encode(st: ShifterState, personId: Int, ym: YearMonth): String {
        val person = st.person(personId) ?: throw IllegalArgumentException("Persona no encontrada")
        val perDay = (1..ym.lengthOfMonth()).map { d ->
            val date = ym.atDay(d).toString()
            st.of(personId, date)
                .sortedWith(ShifterState.cellOrder(st))
                .mapNotNull { st.shift(it.shiftId)?.abbr?.uppercase()?.takeIf(String::isNotEmpty) }
        }
        val used = perDay.flatten().distinct()
        if (used.size > ALPHABET.length) throw IllegalArgumentException("Demasiados turnos distintos")
        val first = StringBuilder()
        val extra = mutableListOf<String>()
        perDay.forEachIndexed { i, list ->
            first.append(if (list.isEmpty()) '-' else ALPHABET[used.indexOf(list[0])])
            for (s in list.drop(1)) extra += "${i + 1}=${ALPHABET[used.indexOf(s)]}"
        }
        val name = person.name.replace(';', ' ').trim()
        return listOf(PREFIX, "%04d-%02d".format(ym.year, ym.monthValue), name, used.joinToString(","), first.toString(), extra.joinToString(",")).joinToString(";")
    }

    /** Lee un código; devuelve null si no lo es o está mal formado. */
    fun decode(text: String): Plan? {
        val raw = text.trim().substringAfter("shifter://m/", text.trim()).trim().replace("%20", " ")
        val parts = raw.split(";")
        if (parts.size < 5 || parts[0] != PREFIX) return null
        val ym = runCatching { YearMonth.parse(parts[1]) }.getOrNull() ?: return null
        val name = parts[2]
        val shifts = parts[3].split(",").filter { it.isNotBlank() }
        if (shifts.isEmpty()) return null
        val letters = parts[4]
        if (letters.length != ym.lengthOfMonth()) return null
        val days = sortedMapOf<LocalDate, MutableList<String>>()
        letters.forEachIndexed { i, ch ->
            val list = mutableListOf<String>()
            if (ch != '-') {
                val idx = ALPHABET.indexOf(ch)
                if (idx < 0 || idx >= shifts.size) return null
                list += shifts[idx]
            }
            days[ym.atDay(i + 1)] = list
        }
        for (token in parts.getOrElse(5) { "" }.split(",").filter { it.isNotBlank() }) {
            val day = token.substringBefore('=').toIntOrNull() ?: return null
            val idx = ALPHABET.indexOf(token.substringAfter('=').firstOrNull() ?: return null)
            if (day !in 1..ym.lengthOfMonth() || idx < 0 || idx >= shifts.size) return null
            days[ym.atDay(day)]?.add(shifts[idx])
        }
        return Plan(ym, name, days)
    }

    /** El enlace que va dentro del QR: al leerlo con la cámara, el otro móvil abre Shifter. */
    fun link(code: String): String = "shifter://m/" + code.replace(" ", "%20")
}
