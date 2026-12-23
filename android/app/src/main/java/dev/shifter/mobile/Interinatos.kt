package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Interinatos (beta): los contratos temporales de cada quien, con su fecha de inicio y de fin.
 *
 * Se guardan en la opción «interinatos» (la misma que la web, en interinatos.js), así que viajan
 * con la sincronización. No tocan el calendario ni las cuentas de Finanzas: solo dicen de cuándo a
 * cuándo estuvo contratada la persona, a quién cubre, y qué días faltan por pintar.
 */
object Interinatos {

    /** Grupos que dejan libre a alguien: a esa persona se le puede estar cubriendo. */
    val AUSENCIAS = setOf("vacacion", "permiso", "incapacidad", "notrabajado", "promocion")

    /**
     * Qué es. Un interinato cubre a alguien y tiene principio y fin; un contrato dice que esa persona
     * ya es recurso interno, así que empieza un día y no termina (la fecha de fin queda vacía).
     * El nombramiento era lo mismo que el interinato, así que al leerlo se convierte en interinato.
     */
    val TIPOS = listOf("interinato" to "Interinato", "contrato" to "Contrato")
    val MOTIVOS = listOf(
        "" to "Sin decir", "maternidad" to "Maternidad", "permiso" to "Permiso", "vacacion" to "Vacación",
        "incapacidad" to "Incapacidad", "promocion" to "Promoción", "plaza" to "Plaza vacante",
        "contrato" to "Planilla",
    )

    data class Interinato(
        val start: String,
        /** Vacía en un contrato: ya es recurso interno, así que no tiene fecha de fin. */
        val end: String = "",
        val kind: String = "interinato",
        val reason: String = "",
        val coversId: Int? = null,
        val coversName: String = "",
        val note: String = "",
    )

    /** Lo que no cuadra en un interinato: días sin pintar, «No trabajado» dentro, periodos que se pisan. */
    sealed interface Issue {
        data class Falta(val index: Int, val days: List<String>) : Issue
        data class NoTrabajado(val index: Int, val days: List<String>) : Issue
        data class Pisa(val index: Int) : Issue
        data class Fuera(val days: List<String>) : Issue
    }

    /** Días que no son de contrato: el «No trabajado» lo dice, y el asueto lo tiene todo el equipo. */
    private val FUERA_DE_CONTRATO = setOf("notrabajado", "promocion", "asueto")

    fun enabled(settings: Map<String, String>) = settings["interinatos_beta"] == "1"

    // --- guardado ---

    private fun raw(settings: Map<String, String>): JSONObject =
        runCatching { JSONObject(settings["interinatos"].orEmpty().ifEmpty { "{}" }) }.getOrElse { JSONObject() }

    fun of(settings: Map<String, String>, personId: Int): List<Interinato> {
        val arr = raw(settings).optJSONArray(personId.toString()) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val start = o.optString("start")
            val end = o.optString("end")
            // un contrato no termina: si lo guardado tiene fecha de fin, es un interinato
            val kind = if (o.optString("kind") == "contrato" && end.isEmpty()) "contrato" else "interinato"
            if (start.isEmpty() || (end.isEmpty() && kind != "contrato")) return@mapNotNull null
            Interinato(
                start = start, end = end,
                kind = kind,
                reason = o.optString("reason"),
                coversId = o.optInt("covers_id", 0).takeIf { it > 0 },
                coversName = o.optString("covers_name"),
                note = o.optString("note"),
            )
        }.sortedBy { it.start }
    }

    /** El valor nuevo de la opción «interinatos» con esa lista puesta a esa persona. */
    fun with(settings: Map<String, String>, personId: Int, list: List<Interinato>): String {
        val all = raw(settings)
        val clean = list.filter { it.start.isNotEmpty() && (it.end.isNotEmpty() || it.kind == "contrato") }
            .sortedBy { it.start }
        if (clean.isEmpty()) {
            all.remove(personId.toString())
        } else {
            all.put(personId.toString(), JSONArray(clean.map { i ->
                JSONObject().apply {
                    put("start", i.start)
                    if (i.end.isNotEmpty()) put("end", i.end)
                    put("kind", i.kind)
                    if (i.reason.isNotEmpty()) put("reason", i.reason)
                    i.coversId?.let { put("covers_id", it) }
                    if (i.coversName.isNotEmpty()) put("covers_name", i.coversName)
                    if (i.note.isNotEmpty()) put("note", i.note)
                }
            }))
        }
        return all.toString()
    }

    // --- fechas ---

    /** El día siguiente a uno (para encadenar un interinato con el anterior). */
    fun dayAfter(iso: String): String =
        runCatching { LocalDate.parse(iso).plusDays(1).toString() }.getOrElse { iso }

    fun days(start: String, end: String): List<String> {
        val a = runCatching { LocalDate.parse(start) }.getOrNull() ?: return emptyList()
        val b = runCatching { LocalDate.parse(end) }.getOrNull() ?: return emptyList()
        if (b < a) return emptyList()
        return generateSequence(a) { it.plusDays(1) }.takeWhile { it <= b }.map { it.toString() }.toList()
    }

    /** ¿Ese día cae dentro? Un contrato no tiene fin: desde su día cubre todo lo que viene. */
    fun covers(i: Interinato, date: String) = date >= i.start && (i.end.isEmpty() || date <= i.end)

    /** Hasta dónde se mira un periodo abierto: hasta hoy, que lo de mañana aún no ha pasado. */
    fun endOr(i: Interinato, hoy: String) = if (i.end.isNotEmpty()) i.end else maxOf(i.start, hoy)

    /** Un contrato convierte a la persona en recurso interno (tiene prioridad para una plaza). */
    fun isInternal(list: List<Interinato>) = list.any { it.kind == "contrato" }

    /** Desde cuándo es recurso interno (su fecha de entrada), o cuándo empezó su primer interinato. */
    fun entryDate(list: List<Interinato>): String =
        list.filter { it.kind == "contrato" }.minOfOrNull { it.start }
            ?: list.minOfOrNull { it.start }.orEmpty()

    /** «4 meses (122 días)», «21 días» o «indefinido» si no tiene fecha de fin. */
    fun duration(start: String, end: String): String {
        if (end.isEmpty()) return "indefinido"
        val n = days(start, end).size
        if (n == 0) return ""
        if (n < 45) return "$n día${if (n == 1) "" else "s"}"
        val meses = Math.round(n / 30.44).toInt()
        return "$meses mes${if (meses == 1) "" else "es"} ($n días)"
    }

    private val MESES = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto",
        "septiembre", "octubre", "noviembre", "diciembre")

    fun fmtDate(iso: String): String {
        val d = runCatching { LocalDate.parse(iso) }.getOrNull() ?: return iso
        return "${d.dayOfMonth} de ${MESES[d.monthValue - 1]} de ${d.year}"
    }

    // --- lo que se saca del calendario ---

    private fun groupsBy(data: ShifterState, personId: Int): Map<String, Set<String>> =
        data.assignments.filter { it.personId == personId }
            .groupBy { it.date }
            .mapValues { (_, l) -> l.mapNotNull { data.shift(it.shiftId)?.group }.toSet() }

    /**
     * Días que cuentan como de contrato: tienen turno, libre, descanso, vacación, permiso o
     * incapacidad. Un día «No trabajado» dice justo lo contrario, y un día que solo es asueto no
     * dice nada: el asueto se le pone a todo el equipo, esté o no contratada la persona.
     */
    fun paintedDates(data: ShifterState, personId: Int): List<String> =
        groupsBy(data, personId).filterValues { (it - FUERA_DE_CONTRATO).isNotEmpty() }.keys.sorted()

    /** Días en los que esa persona solo tiene asueto: ni dicen que hay contrato ni lo cortan. */
    fun neutralDates(data: ShifterState, personId: Int): Set<String> =
        groupsBy(data, personId).filterValues { it.isNotEmpty() && it.all { g -> g == "asueto" } }.keys

    /**
     * Rachas de días de contrato seguidos: cada una es un interinato que proponer. Un hueco sin
     * pintar o un «No trabajado» la corta; un permiso o una incapacidad no, y un día que solo es
     * asueto tampoco: ese lo tiene todo el equipo, así que la racha sigue por encima de él.
     */
    fun runs(data: ShifterState, personId: Int): List<Pair<String, String>> {
        val neutral = neutralDates(data, personId)
        val out = mutableListOf<MutableList<String>>()
        var prev: LocalDate? = null
        for (ds in paintedDates(data, personId)) {
            val d = runCatching { LocalDate.parse(ds) }.getOrNull() ?: continue
            val sigue = prev != null && generateSequence(prev.plusDays(1)) { it.plusDays(1) }
                .takeWhile { it < d }.all { it.toString() in neutral }
            if (sigue) out.last()[1] = ds else out += mutableListOf(ds, ds)
            prev = d
        }
        return out.map { it[0] to it[1] }
    }

    /**
     * Rachas de días de contrato que todavía no están en ningún interinato guardado. Los días ya
     * ocupados cortan la racha: lo que ya registraste no se vuelve a proponer.
     */
    fun freeRuns(data: ShifterState, personId: Int, list: List<Interinato>): List<Pair<String, String>> {
        val neutral = neutralDates(data, personId)
        val libres = paintedDates(data, personId).filter { d -> list.none { covers(it, d) } }
        val out = mutableListOf<MutableList<String>>()
        var prev: LocalDate? = null
        for (ds in libres) {
            val d = runCatching { LocalDate.parse(ds) }.getOrNull() ?: continue
            val sigue = prev != null && generateSequence(prev.plusDays(1)) { it.plusDays(1) }
                .takeWhile { it < d }.all { it.toString() in neutral }
            if (sigue) out.last()[1] = ds else out += mutableListOf(ds, ds)
            prev = d
        }
        return out.map { it[0] to it[1] }
    }

    /**
     * ¿Esa persona tiene vacaciones pintadas en esas fechas? Un interino no tiene vacaciones, así
     * que si las tiene se asume que es de planilla y esa racha no se propone como interinato.
     */
    fun hasVacation(data: ShifterState, personId: Int, start: String, end: String): Boolean =
        data.assignments.any {
            it.personId == personId && it.date >= start && it.date <= end &&
                data.shift(it.shiftId)?.group == "vacacion"
        }

    /**
     * Lo que se adivina de una racha: a quién cubre y por qué. Una racha de 21 días sobre la
     * vacación de alguien es justo eso, una vacación cubierta.
     */
    fun guess(data: ShifterState, personId: Int, start: String, end: String): Interinato {
        val total = days(start, end).size
        val mejor = coverCandidates(data, personId, start, end)
            .firstOrNull { it.days * 2 >= total } // le cubre al menos la mitad del periodo
        val motivo = when {
            mejor == null -> ""
            "promocion" in mejor.groups -> "promocion"
            "vacacion" in mejor.groups -> "vacacion"
            "incapacidad" in mejor.groups -> "incapacidad"
            "permiso" in mejor.groups -> "permiso"
            else -> "plaza"
        }
        return Interinato(start = start, end = end, reason = motivo, coversId = mejor?.personId)
    }

    // --- por año ---

    /** Los años que tocan los interinatos y el calendario: para ver la pestaña año por año. */
    fun years(data: ShifterState, settings: Map<String, String>): List<Int> {
        val out = sortedSetOf<Int>()
        data.assignments.mapNotNullTo(out) { it.date.take(4).toIntOrNull() }
        data.people.forEach { p ->
            of(settings, p.id).forEach { i ->
                i.start.take(4).toIntOrNull()?.let { out += it }
                i.end.take(4).toIntOrNull()?.let { out += it }
            }
        }
        return out.sortedDescending()
    }

    /**
     * Hasta dónde se cuenta: hoy, o el último día ya registrado si hay interinatos más adelante.
     * Sin esto, lo apuntado para el año que viene cuenta cero y el ritmo sale vacío al mirar ese año.
     */
    fun horizonte(settings: Map<String, String>, hoy: String): String {
        var tope = hoy
        for (k in raw(settings).keys()) {
            val pid = k.toIntOrNull() ?: continue
            for (i in of(settings, pid)) if (i.end > tope) tope = i.end
        }
        return tope
    }

    fun yearStart(year: Int?) = if (year == null) "" else "$year-01-01"
    fun yearEnd(year: Int?) = if (year == null) "9999-12-31" else "$year-12-31"

    /** Días de ese periodo que caen dentro de la ventana (un periodo abierto se mira hasta hoy). */
    fun daysIn(i: Interinato, desde: String, hasta: String, hoy: String): Int =
        days(maxOf(i.start, desde), minOf(endOr(i, hoy), hasta)).size

    /** Números de un montón de interinatos: cuántos son, cuánto duran y cuál fue el más largo. */
    data class Numeros(
        val cuantos: Int,
        val dias: Int,
        val media: Int,
        val personas: Int,
        val masLargo: Pair<Int, Interinato>?,
        val masCorto: Pair<Int, Interinato>?,
        val contratos: Int,
    )

    /** Cuánto duró ese periodo (un contrato abierto se cuenta hasta hoy). */
    fun length(i: Interinato, hoy: String): Int = days(i.start, endOr(i, hoy)).size

    /**
     * Las cuentas de una lista de interinatos (de una persona o de todo el equipo), ya recortada al
     * periodo que se mira. Los contratos de planilla van aparte: no son interinatos.
     */
    fun numeros(pares: List<Pair<Int, Interinato>>, hoy: String): Numeros {
        val inter = pares.filter { it.second.kind == "interinato" }
        val dias = inter.sumOf { length(it.second, hoy) }
        return Numeros(
            cuantos = inter.size,
            dias = dias,
            media = if (inter.isEmpty()) 0 else dias / inter.size,
            personas = inter.map { it.first }.distinct().size,
            masLargo = inter.maxByOrNull { length(it.second, hoy) },
            masCorto = inter.minByOrNull { length(it.second, hoy) },
            contratos = pares.count { it.second.kind == "contrato" },
        )
    }

    /** Todos los interinatos del equipo dentro de la ventana, con su persona. */
    fun all(data: ShifterState, settings: Map<String, String>, desde: String, hasta: String, hoy: String): List<Pair<Int, Interinato>> =
        data.people.flatMap { p ->
            of(settings, p.id).filter { it.start <= hasta && endOr(it, hoy) >= desde }.map { p.id to it }
        }

    /** Los números de una persona en esa ventana: lo registrado frente a lo que está pintado. */
    data class Resumen(
        val dias: Int,
        val periodos: Int,
        val pintados: Int,
        val sinRegistrar: Int,
        val motivos: List<Pair<String, Int>>,
    )

    fun summary(
        data: ShifterState,
        settings: Map<String, String>,
        personId: Int,
        desde: String,
        hasta: String,
        hoy: String = LocalDate.now().toString(),
    ): Resumen {
        val list = of(settings, personId)
        // los días se cuentan hasta hoy: lo de mañana aún no lo ha hecho nadie
        val tope = minOf(hasta, hoy)
        val dentro = list.filter { it.start <= hasta && endOr(it, hoy) >= desde }
        val pintados = paintedDates(data, personId).filter { it in desde..hasta }
        val motivos = dentro.groupBy { it.reason }
            .map { (r, l) -> r to l.sumOf { daysIn(it, desde, tope, hoy) } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
        return Resumen(
            dias = dentro.sumOf { daysIn(it, desde, tope, hoy) },
            periodos = dentro.size,
            pintados = pintados.size,
            sinRegistrar = pintados.count { d -> list.none { covers(it, d) } },
            motivos = motivos,
        )
    }

    // --- recursos internos marcados a mano ---

    /**
     * A veces se sabe que alguien ya tiene plaza pero no desde cuándo. Se marca a mano en la opción
     * «interinos_internos»: persona → prioridad (1 el primero; 0 = sin número, detrás de los que sí
     * la tienen). No le quita ni un día de interinato: solo dice que ya es recurso interno, que es
     * lo que manda al repartir la siguiente plaza.
     */
    fun internos(settings: Map<String, String>): Map<Int, Int> = runCatching {
        val o = JSONObject(settings["interinos_internos"].orEmpty().ifEmpty { "{}" })
        o.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { it to o.optInt(k, 0) } }.toMap()
    }.getOrElse { emptyMap() }

    /** El valor nuevo de la opción con esa persona marcada (o sin marcar) como recurso interno. */
    fun withInterno(settings: Map<String, String>, personId: Int, interno: Boolean, orden: Int = 0): String {
        val o = runCatching { JSONObject(settings["interinos_internos"].orEmpty().ifEmpty { "{}" }) }.getOrElse { JSONObject() }
        if (interno) o.put(personId.toString(), orden.coerceAtLeast(0)) else o.remove(personId.toString())
        return o.toString()
    }

    /** Quién lleva más días de interinato: una fila por persona con interinatos. */
    data class Rank(
        val personId: Int,
        val days: Int,
        val internal: Boolean,
        val since: String,
        val orden: Int = 0,
        /** Meses que lleva disponible (desde su primer interinato, o desde el inicio del periodo). */
        val meses: Double = 0.0,
        /**
         * Día en que tomó la plaza, si hay un contrato que lo diga. Vacío cuando está marcado a mano:
         * ahí se sabe que ya es interno, pero no desde cuándo, así que `since` es solo su entrada.
         */
        val plaza: String = "",
        /** Lo que le han pagado por esos días de interinato. */
        val pago: Double = 0.0,
    ) {
        /**
         * Días de interinato por mes disponible, desde su primer interinato (y en el total, también
         * desde su primer «No trabajado»): así quien entró en octubre no sale perdiendo, y en la
         * cuenta de siempre no se le borran los meses a quien lleva esperando sin que le toque nada.
         */
        val rate: Double get() = if (meses <= 0.0) 0.0 else days / meses

        /** Lo mismo con el dinero: lo cobrado por mes disponible. Esto no se ve en el ritmo. */
        val ratePago: Double get() = if (meses <= 0.0) 0.0 else pago / meses
    }

    /**
     * Lo que le han pagado por sus interinatos dentro de la ventana: de cada mes con días de
     * interinato se toman los ingresos de ese pago (sueldo, nocturnidad, asueto, alimentación…)
     * por la parte del mes que cubren. Un interino solo cobra los meses que trabaja, así que esto
     * es casi todo su pago; lo que se queda corto es la nocturnidad, que se paga tres meses después.
     */
    fun pagado(data: ShifterState, settings: Map<String, String>, personId: Int, desde: String, hasta: String): Double {
        val porMes = of(settings, personId).filter { it.kind == "interinato" }
            .flatMap { i -> days(maxOf(i.start, desde), minOf(endOr(i, hasta), hasta)) }
            .groupingBy { it.take(7) }.eachCount()
        var total = 0.0
        for ((ym, dias) in porMes) {
            val m = runCatching { java.time.YearMonth.parse(ym) }.getOrNull() ?: continue
            total += Finance.compute(data, personId, m).ingresos * dias / m.lengthOfMonth()
        }
        return total
    }

    /**
     * Para repartir una plaza: quién lleva más días de interinato hasta esa fecha. Quien ya es
     * recurso interno (tiene contrato) va por encima de todos, por su fecha de entrada: tiene
     * prioridad para la plaza aunque haya hecho menos días de interinato.
     */
    fun ranking(
        data: ShifterState,
        settings: Map<String, String>,
        hasta: String,
        desde: String = "",
    ): List<Rank> {
        val marcados = internos(settings)
        // el primer «No trabajado» de cada quien: ese día ya estaba esperando plaza aunque no
        // trabajara, así que sus meses disponibles empiezan ahí y no en su primer interinato
        val esperaDesde = data.assignments.filter { data.shift(it.shiftId)?.group == "notrabajado" }
            .groupBy { it.personId }.mapValues { (_, l) -> l.minOf { it.date } }
        val filas = data.people.mapNotNull { p ->
            val list = of(settings, p.id)
            val marcado = marcados[p.id]
            if (list.isEmpty() && marcado == null) return@mapNotNull null
            val dias = list.filter { it.kind == "interinato" }.sumOf { daysIn(it, desde, hasta, hasta) }
            val plaza = list.filter { it.kind == "contrato" && it.start <= hasta }.minOfOrNull { it.start }.orEmpty()
            val interno = marcado != null || plaza.isNotEmpty()
            val entrada = entryDate(list)
            // desde cuándo ha podido hacer interinatos dentro del periodo que se mira. En el total
            // cuentan también los meses que estuvo esperando sin trabajar («No trabajado»), que son
            // parte del reparto; al mirar un año suelto no, que ahí lo que se ve es ese año. Quien
            // entró después no arrastra esos meses: manda su fecha de entrada de Finanzas, porque
            // el «No trabajado» está pintado desde el principio del plan para todo el que no está.
            val llegada = Finance.since(settings, p.id).take(10)
            val espera = if (desde.isNotEmpty()) entrada
            else maxOf(llegada, listOfNotNull(entrada.ifEmpty { null }, esperaDesde[p.id]).minOrNull().orEmpty())
            val inicio = maxOf(espera, desde).ifEmpty { espera }
            val meses = if (inicio.isEmpty()) 0.0 else days(inicio, hasta).size / 30.44
            val pago = if (dias == 0) 0.0 else pagado(data, settings, p.id, desde, hasta)
            Rank(p.id, dias, interno, entrada, marcado ?: 0, meses, plaza, pago)
        }
        return filas.sortedWith(
            compareByDescending<Rank> { it.internal }
                // entre internos manda la prioridad escrita a mano y, si no hay, la fecha de entrada
                .thenBy { if (!it.internal) 0 else if (it.orden > 0) it.orden else 99 }
                .thenBy { if (it.internal) it.since.ifEmpty { "9999-12-31" } else "" }
                .thenByDescending { it.days }
                .thenBy { it.since },
        )
    }

    /**
     * Cómo va el reparto de interinatos. Ojo: los contratos no se parten. Cada uno dura lo que dura
     * y puede alargarse (los de septiembre se dieron por dos meses y fueron cuatro), así que esto no
     * reparte tiempo: solo dice cómo va la cuenta y a quién le tocaría el siguiente.
     */
    data class Equidad(
        val filas: List<Rank>,
        val media: Double,
        val mediaDias: Int,
        val score: Int,
        val siguiente: Int?,
        /** Dinero de interinato por mes: la otra mitad de la nota, que no entra en el ritmo. */
        val mediaPago: Double = 0.0,
        /** Índice de cada quien para la nota y la cola: 1 es llevar justo lo que le toca. */
        val mezcla: Map<Int, Double> = emptyMap(),
        /** Cuántas personas entran en la nota (las demás solo se ven en la lista). */
        val cuentan: Int = 0,
    )

    /**
     * Se mide el **ritmo**, no el total: días de interinato por mes disponible desde que cada quien
     * empezó. Así, quien entró en octubre con 30 días en dos meses va igualado con quien lleva 200
     * en un año, que es la verdad; con el total a secas salía siempre el último y hundía la nota.
     *
     * Dos cosas más para que la nota diga la verdad del reparto de ahora:
     *  - solo entra quien todavía espera plaza. Quien ya la tiene salió de la fila, y su ritmo viejo
     *    (bueno o malo) no dice nada de cómo se reparte hoy.
     *  - cada quien pesa los meses que lleva. Quien entró hace dos meses aún no tiene ritmo, solo
     *    una racha, y antes esa racha contaba igual que un año entero y hundía la nota sola.
     * Quien lleva menos de diez días dentro no entra: todavía no hay de qué medir.
     */
    fun equidad(data: ShifterState, settings: Map<String, String>, hasta: String, desde: String = ""): Equidad {
        val filas = ranking(data, settings, hasta, desde).sortedByDescending { it.rate }
        val base = filas.filter { it.meses >= 0.33 && !it.internal }
        val peso = base.sumOf { it.meses }
        val media = if (peso <= 0.0) 0.0 else base.sumOf { it.rate * it.meses } / peso
        val mediaPago = if (peso <= 0.0) 0.0 else base.sumOf { it.ratePago * it.meses } / peso
        // la nota y la cola mezclan a partes iguales los días por mes y el dinero por mes; el
        // ritmo que se ve en la lista no lleva dinero. Cada parte se mide contra su media, así que
        // el índice no tiene unidades: 1 es llevar justo lo que toca.
        fun mezcla(r: Rank): Double {
            val d = if (media <= 0.0) 0.0 else r.rate / media
            val p = if (mediaPago <= 0.0) 0.0 else r.ratePago / mediaPago
            // sin finanzas puestas no hay dinero que comparar: manda lo de siempre, los días
            return if (mediaPago <= 0.0) d else (d + p) / 2
        }
        val mix = base.associate { it.personId to mezcla(it) }
        val sd = if (base.size < 2 || peso <= 0.0) 0.0
        else sqrt(base.sumOf { it.meses * (mezcla(it) - 1) * (mezcla(it) - 1) } / peso)
        val score = if (media <= 0.0) 100 else (100 * (1 - sd)).roundToInt().coerceIn(0, 100)
        // el siguiente: el que va por detrás en la mezcla, entre los que todavía no tienen plaza
        val siguiente = base.minByOrNull { mezcla(it) }?.personId
        val mediaDias = if (base.isEmpty()) 0 else base.map { it.days }.average().roundToInt()
        return Equidad(filas, media, mediaDias, score, siguiente, mediaPago, mix, base.size)
    }

    data class Candidate(val personId: Int, val days: Int, val groups: Set<String>)

    /**
     * Quién es interino: el que tiene días «No trabajado». Esos días dicen que estuvo fuera de
     * contrato, así que no es de planilla, y a un interino no se le cubre la plaza.
     */
    fun interinos(data: ShifterState): Set<Int> =
        data.assignments.filter { data.shift(it.shiftId)?.group == "notrabajado" }.map { it.personId }.toSet()

    /**
     * Ausencias que ya tienen quien las cubra: alguien registró un interinato cubriendo a esa
     * persona en esas fechas, así que no se vuelve a proponer (su vacación ya la cubrieron).
     */
    fun yaCubiertos(data: ShifterState, start: String, end: String): Set<Int> {
        val out = mutableSetOf<Int>()
        for (p in data.people) {
            for (i in of(data.settings, p.id)) {
                val id = i.coversId ?: continue
                if (i.start <= end && endOr(i, "9999-12-31") >= start) out += id
            }
        }
        return out
    }

    /** Personas ausentes dentro del periodo: a esas se les puede estar cubriendo (interinos no). */
    fun coverCandidates(
        data: ShifterState,
        personId: Int,
        start: String,
        end: String,
        salvo: Int? = null,
    ): List<Candidate> {
        // fuera: los interinos (a ellos no se les cubre) y quien ya tiene su ausencia cubierta
        val fuera = interinos(data) + (yaCubiertos(data, start, end) - setOfNotNull(salvo))
        return data.assignments
            .filter { it.personId != personId && it.personId !in fuera && it.date >= start && it.date <= end && data.shift(it.shiftId)?.group in AUSENCIAS }
            .groupBy { it.personId }
            .map { (pid, l) -> Candidate(pid, l.map { it.date }.distinct().size, l.mapNotNull { data.shift(it.shiftId)?.group }.toSet()) }
            .sortedByDescending { it.days }
    }

    /** Avisos: días sin pintar dentro de un interinato, periodos que se pisan y días pintados fuera. */
    fun issues(
        data: ShifterState,
        personId: Int,
        list: List<Interinato>,
        hoy: String = LocalDate.now().toString(),
    ): List<Issue> {
        if (list.isEmpty()) return emptyList()
        val groups = groupsBy(data, personId)
        val painted = paintedDates(data, personId).toSet()
        val out = mutableListOf<Issue>()
        list.forEachIndexed { k, i ->
            val dentro = days(i.start, endOr(i, hoy)).filter { it !in painted }
            // un día solo con asueto no es un hueco: ese día no se trabaja y lo tiene todo el equipo
            val falta = dentro.filter { groups[it].isNullOrEmpty() }
            val nt = dentro.filter { "notrabajado" in groups[it].orEmpty() }
            if (falta.isNotEmpty()) out += Issue.Falta(k, falta)
            if (nt.isNotEmpty()) out += Issue.NoTrabajado(k, nt)
            val prev = list.getOrNull(k - 1)
            if (prev != null && i.start <= endOr(prev, hoy)) out += Issue.Pisa(k)
        }
        val fuera = painted.filter { d -> list.none { covers(it, d) } }.sorted()
        if (fuera.isNotEmpty()) out += Issue.Fuera(fuera)
        return out
    }

    /** «1/01 → 28/02, 11/03 → 31/03…»: muchos días sueltos se leen mejor por rachas. */
    fun rangeList(days: List<String>, bridge: Set<String> = emptySet()): String {
        if (days.size <= 3) return dayList(days)
        val rangos = mutableListOf<MutableList<String>>()
        var prev: LocalDate? = null
        for (ds in days.sorted()) {
            val d = runCatching { LocalDate.parse(ds) }.getOrNull() ?: continue
            val sigue = prev != null && generateSequence(prev.plusDays(1)) { it.plusDays(1) }
                .takeWhile { it < d }.all { it.toString() in bridge }
            if (sigue) rangos.last()[1] = ds else rangos += mutableListOf(ds, ds)
            prev = d
        }
        val corto = { d: String -> "${d.substring(8).trimStart('0')}/${d.substring(5, 7)}" }
        val txt = rangos.take(4).joinToString(", ") { (a, b) -> if (a == b) corto(a) else "${corto(a)} → ${corto(b)}" }
        return if (rangos.size > 4) "$txt… (${days.size} días en ${rangos.size} rachas)" else "$txt (${days.size} días)"
    }

    /** «03/01, 04/01… (12 días)»: los días que faltan, sin llenar la pantalla. */
    fun dayList(days: List<String>): String {
        val show = days.take(8).joinToString(", ") { "${it.substring(8)}/${it.substring(5, 7)}" }
        return if (days.size > 8) "$show… (${days.size} días)" else show
    }
}
