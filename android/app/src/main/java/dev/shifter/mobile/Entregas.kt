package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/**
 * Los planes que se le entregan a alguien: desde qué mes, hasta cuál los tiene pagados y cuáles ya
 * se le mandaron.
 *
 * El plan de un mes se entrega el mes anterior, así que lo que se cuenta son planes, no días: quien
 * tiene pagado «hasta junio» recibe el de junio el 25 de mayo, y ahí se acaba. Se puede empezar
 * antes del mes que toca, para quien también quiere los de meses pasados, y marcar uno por uno los
 * que ya se mandaron, para que el aviso hable solo de los que faltan de verdad.
 */
data class Entrega(
    /** La persona, la misma del plan que se le manda. */
    val personId: Int,
    /** Primer mes que le toca recibir, «2027-01». */
    val desde: String = "",
    /** Último mes que tiene pagado, «2027-06». Vacío = sin fecha, se le manda siempre. */
    val hasta: String = "",
    /** Los meses ya mandados, «2027-01». */
    val enviados: Set<String> = emptySet(),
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
     * El último plan que a día de [hoy] ya debería estar mandado: el del mes siguiente si ya pasó el
     * día del aviso, y si no el de este mes, que se mandaba el mes pasado.
     */
    fun ultimoQueTocaba(hoy: LocalDate): YearMonth {
        val ym = YearMonth.from(hoy)
        return if (tocaHoy(hoy)) mesQueToca(ym) else ym
    }

    /** Los meses que cubre; si no tiene fecha de fin, hasta [tope]. */
    fun meses(e: Entrega, tope: YearMonth): List<YearMonth> {
        val desde = ym(e.desde) ?: return emptyList()
        val hasta = ym(e.hasta) ?: tope
        if (hasta < desde) return emptyList()
        return generateSequence(desde) { it.plusMonths(1) }.takeWhile { it <= hasta }.toList()
    }

    /** Los planes que ya tocaba mandarle y no están marcados: lo que de verdad debe. */
    fun pendientes(e: Entrega, hoy: LocalDate): List<YearMonth> {
        val tope = ultimoQueTocaba(hoy)
        // meses() llega hasta el último pagado aunque sea futuro: aquí solo cuentan los que ya tocaban
        return meses(e, tope).filter { it <= tope && it.toString() !in e.enviados }
    }

    /** A quién le debe algún plan. */
    fun pendientes(lista: List<Entrega>, hoy: LocalDate): List<Entrega> =
        lista.filter { pendientes(it, hoy).isNotEmpty() }

    /** Cuántos planes le quedan por delante, sin contar los que ya tocaban. null = sin fecha. */
    fun quedan(e: Entrega, hoy: LocalDate): Int? {
        val hasta = ym(e.hasta) ?: return null
        return ChronoUnit.MONTHS.between(ultimoQueTocaba(hoy), hasta).coerceAtLeast(0).toInt()
    }

    /** Cuántos planes cubre en total, de [Entrega.desde] a [Entrega.hasta]. 0 = sin fecha. */
    fun total(e: Entrega): Int {
        val desde = ym(e.desde) ?: return 0
        val hasta = ym(e.hasta) ?: return 0
        return (ChronoUnit.MONTHS.between(desde, hasta) + 1).coerceAtLeast(0).toInt()
    }

    /** El «hasta» de quien tiene pagados [planes] contados desde su primer mes; vacío = sin fecha. */
    fun conPlanes(e: Entrega, planes: Int): String {
        val desde = ym(e.desde) ?: return ""
        return if (planes <= 0) "" else desde.plusMonths(planes - 1L).toString()
    }

    /** Cuántos planes se le han mandado ya, de todos los años. */
    fun mandados(e: Entrega): Int = e.enviados.size

    /** Cuántos se le mandaron en [ano]. */
    fun mandados(e: Entrega, ano: Int): Int = e.enviados.count { it.startsWith("$ano-") }

    /** Todos los que se han mandado, de toda la gente y todos los años. */
    fun mandados(lista: List<Entrega>): Int = lista.sumOf { it.enviados.size }

    /**
     * Marca o desmarca el plan de [m]. Si se marca uno de fuera de lo pagado, el rango se estira
     * hasta él: el mes que se apunta es un plan suyo, así que el primero o el último pasa a ser ese.
     */
    fun marcar(e: Entrega, m: YearMonth): Entrega {
        val mes = m.toString()
        if (mes in e.enviados) return e.copy(enviados = e.enviados - mes)
        val desde = ym(e.desde)
        val hasta = ym(e.hasta)
        return e.copy(
            desde = if (desde == null || m < desde) mes else e.desde,
            hasta = if (hasta != null && m > hasta) mes else e.hasta,
            enviados = e.enviados + mes,
        )
    }

    /** ¿Entra [m] en lo que tiene pagado? */
    fun cubre(e: Entrega, m: YearMonth): Boolean {
        val desde = ym(e.desde) ?: return false
        val hasta = ym(e.hasta)
        return m >= desde && (hasta == null || m <= hasta)
    }

    /**
     * Arregla lo que viene de una versión vieja: hasta la 1.58 no se guardaba el primer mes, y sin él
     * no hay nada que contar (todo sale «sin fecha» y la casilla de planes no hace efecto). Se toma
     * el primero que se le mandó, y si tampoco hay ninguno, el plan que toca ahora.
     */
    fun alDia(lista: List<Entrega>, hoy: LocalDate): List<Entrega> = lista.map {
        if (it.desde.isNotEmpty()) {
            it
        } else {
            it.copy(desde = it.enviados.minOrNull() ?: mesQueToca(YearMonth.from(hoy)).toString())
        }
    }

    fun ym(iso: String): YearMonth? = runCatching { YearMonth.parse(iso) }.getOrNull()

    fun decode(texto: String): List<Entrega> {
        val arr = runCatching { JSONArray(texto) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optInt("i", 0)
            if (id == 0) return@mapNotNull null
            Entrega(
                id, o.optString("d"), o.optString("h"),
                o.optString("e").split(",").filter { it.isNotEmpty() }.toSet(),
            )
        }
    }

    fun encode(lista: List<Entrega>): String = JSONArray(
        lista.map {
            JSONObject()
                .put("i", it.personId)
                .put("d", it.desde)
                .put("h", it.hasta)
                .put("e", it.enviados.sorted().joinToString(","))
        },
    ).toString()
}
