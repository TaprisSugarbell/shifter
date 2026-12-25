package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth

/** Un plan entregado: a quién, hasta cuándo lo tiene pagado y en qué mes se le mandó el último. */
data class Entrega(
    val nombre: String,
    /** Último día que lo tiene pagado, «2027-06-30» (vacío = sin fecha). */
    val hasta: String = "",
    /** Lo que paga, escrito a mano: «$15 el semestre». */
    val nota: String = "",
    /** Mes en el que ya se le mandó el plan, «2027-06» (vacío = ninguno). */
    val enviado: String = "",
)

/**
 * La lista de planes entregados. Vive solo en este móvil: no viaja a la PC, ni a un plan, ni sale en
 * ninguna copia. Está para no olvidarse de mandarle el suyo a quien lo paga.
 */
object Entregas {
    /** El día de cada mes en que toca mandar los planes: el 25, y el 24 en febrero, que es corto. */
    fun diaAviso(ym: YearMonth): Int = if (ym.monthValue == 2) 24 else 25

    /**
     * A quién hay que mandarle el plan: desde el día del aviso y hasta que se marque mandado. A quien
     * ya se le acabó lo pagado no se le vuelve a avisar; la fecha va en la lista para decidir si se
     * le renueva.
     */
    fun pendientes(lista: List<Entrega>, hoy: LocalDate): List<Entrega> {
        val ym = YearMonth.from(hoy)
        if (hoy.dayOfMonth < diaAviso(ym)) return emptyList()
        val mes = ym.toString()
        return lista.filter { it.enviado != mes && (it.hasta.isEmpty() || it.hasta >= hoy.toString()) }
    }

    fun decode(texto: String): List<Entrega> {
        val arr = runCatching { JSONArray(texto) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { o ->
                val nombre = o.optString("n")
                if (nombre.isEmpty()) null
                else Entrega(nombre, o.optString("h"), o.optString("p"), o.optString("e"))
            }
        }
    }

    fun encode(lista: List<Entrega>): String = JSONArray(
        lista.map {
            JSONObject().put("n", it.nombre).put("h", it.hasta).put("p", it.nota).put("e", it.enviado)
        },
    ).toString()
}
