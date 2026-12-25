package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Un plan entregado: de quién es, hasta qué mes lo tiene pagado y cuándo se le mandó el último.
 *
 * El plan de un mes se entrega el mes anterior, así que lo que se cuenta son planes, no días: quien
 * tiene pagado «hasta junio» recibe el de junio el 25 de mayo, y ahí se acaba.
 */
data class Entrega(
    /** La persona, la misma del plan que se le manda. */
    val personId: Int,
    /** Último mes que tiene pagado, «2027-06». Vacío = sin fecha, se le manda siempre. */
    val hasta: String = "",
    /** Mes en el que ya se mandó el plan que tocaba, «2026-12». */
    val enviado: String = "",
)

/**
 * La lista de planes entregados. Vive solo en este móvil: no viaja a la PC, ni a un plan, ni sale en
 * ninguna copia. Está para no olvidarse de mandarle el suyo a quien lo paga.
 */
object Entregas {
    /** El día de cada mes en que toca mandar los planes: el 25, y el 24 en febrero, que es corto. */
    fun diaAviso(ym: YearMonth): Int = if (ym.monthValue == 2) 24 else 25

    /** El plan que se manda estando en [ym] es el del mes siguiente. */
    fun mesQueToca(ym: YearMonth): YearMonth = ym.plusMonths(1)

    /** ¿Ya es día de mandar los planes de [hoy]? */
    fun tocaHoy(hoy: LocalDate): Boolean = hoy.dayOfMonth >= diaAviso(YearMonth.from(hoy))

    /**
     * Cuántos planes le quedan por recibir contando desde el del mes que toca, incluido. null = sin
     * fecha, no se acaba nunca. 0 = ya recibió el último.
     */
    fun quedan(e: Entrega, ym: YearMonth): Int? {
        val hasta = runCatching { YearMonth.parse(e.hasta) }.getOrNull() ?: return null
        val n = ChronoUnit.MONTHS.between(mesQueToca(ym), hasta) + 1
        return n.coerceAtLeast(0).toInt()
    }

    /** El mes «hasta» de quien compra [planes] más, encadenando con lo que ya tenía pagado. */
    fun alargar(e: Entrega, ym: YearMonth, planes: Int): String {
        val desde = runCatching { YearMonth.parse(e.hasta) }.getOrNull()
            ?.takeIf { it >= mesQueToca(ym) }
            ?: mesQueToca(ym).minusMonths(1)
        return desde.plusMonths(planes.toLong()).toString()
    }

    /**
     * A quién hay que mandarle el plan: desde el día del aviso y hasta que se marque mandado. A quien
     * ya recibió el último no se le avisa, pero sigue en la lista para decidir si renueva.
     */
    fun pendientes(lista: List<Entrega>, hoy: LocalDate): List<Entrega> {
        if (!tocaHoy(hoy)) return emptyList()
        val ym = YearMonth.from(hoy)
        val mes = ym.toString()
        return lista.filter { it.enviado != mes && (quedan(it, ym) ?: 1) > 0 }
    }

    fun decode(texto: String): List<Entrega> {
        val arr = runCatching { JSONArray(texto) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { o ->
                val id = o.optInt("i", 0)
                if (id == 0) null else Entrega(id, o.optString("h"), o.optString("e"))
            }
        }
    }

    fun encode(lista: List<Entrega>): String = JSONArray(
        lista.map { JSONObject().put("i", it.personId).put("h", it.hasta).put("e", it.enviado) },
    ).toString()
}
