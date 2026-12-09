package dev.shifter.mobile

import java.time.LocalDate

/**
 * Quién recibe a quién. Cada asignación de noche entrega su área a una de la mañana: la I a la CD,
 * la K a la H y la J a la B. Pasa dos veces al día:
 *
 *  - la noche I del día D recibe a la mañana CD de ese mismo día D (la I llega y la CD se va);
 *  - la mañana CD del día D+1 recibe a la noche I del día D (la CD llega y la I se va).
 *
 * «A quién recibí» es de quien tomé el turno (estaba cuando llegué yo); «quién me recibió», quien
 * lo tomó de mí (llegó cuando yo estaba).
 */
object Handover {

    /** Noche → mañana que la releva. */
    val PAREJAS = mapOf("I" to "CD", "K" to "H", "J" to "B")
    private val INVERSAS = PAREJAS.entries.associate { (k, v) -> v to k }

    data class Veces(val personId: Int, val veces: Int, val dias: List<String>)
    data class Encuentros(val recibi: List<Veces>, val meRecibieron: List<Veces>)

    /** Fecha → código de asignación → quiénes la llevaban. */
    private fun indice(data: ShifterState, desde: String, hasta: String): Map<String, Map<String, List<Int>>> {
        val out = HashMap<String, HashMap<String, MutableList<Int>>>()
        for (a in data.assignments) {
            if (a.date < desde || a.date > hasta) continue
            val t = a.task.trim()
            if (t.isEmpty()) continue
            val dia = out.getOrPut(a.date) { HashMap() }
            for (c in taskParts(t)) {
                if (c in PAREJAS || c in INVERSAS) dia.getOrPut(c) { mutableListOf() } += a.personId
            }
        }
        return out
    }

    /**
     * Los encuentros de esa persona entre [start] y [end] (fin sin incluir). Se mira un día antes y
     * uno después, que una noche se encuentra con la mañana siguiente.
     */
    fun of(data: ShifterState, personId: Int, start: LocalDate, end: LocalDate): Encuentros {
        val idx = indice(data, start.minusDays(1).toString(), end.toString())
        val recibi = HashMap<Int, MutableList<String>>()
        val meRecibieron = HashMap<Int, MutableList<String>>()
        fun apunta(mapa: HashMap<Int, MutableList<String>>, quienes: List<Int>?, dia: String) {
            quienes.orEmpty().filter { it != personId }.distinct().forEach { mapa.getOrPut(it) { mutableListOf() } += dia }
        }
        val desde = start.toString()
        val hasta = end.toString()
        for (a in data.assignments) {
            if (a.personId != personId || a.date < desde || a.date >= hasta) continue
            val siguiente = runCatching { LocalDate.parse(a.date).plusDays(1).toString() }.getOrNull() ?: continue
            val anterior = runCatching { LocalDate.parse(a.date).minusDays(1).toString() }.getOrNull() ?: continue
            for (c in taskParts(a.task.trim())) {
                PAREJAS[c]?.let { manana ->
                    // de noche: relevo a la mañana de ese día, y me releva la mañana del día siguiente
                    apunta(recibi, idx[a.date]?.get(manana), a.date)
                    apunta(meRecibieron, idx[siguiente]?.get(manana), a.date)
                }
                INVERSAS[c]?.let { noche ->
                    // de mañana: relevo a la noche de ayer, y me releva la noche de ese día
                    apunta(recibi, idx[anterior]?.get(noche), a.date)
                    apunta(meRecibieron, idx[a.date]?.get(noche), a.date)
                }
            }
        }
        fun lista(m: Map<Int, List<String>>) = m.map { (id, dias) -> Veces(id, dias.size, dias.sorted()) }
            .sortedByDescending { it.veces }
        return Encuentros(lista(recibi), lista(meRecibieron))
    }
}
