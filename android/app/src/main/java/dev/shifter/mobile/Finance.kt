package dev.shifter.mobile

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.floor

/**
 * Salario aproximado del día de pago, sin conexión. Es la misma cuenta que web/finance.py (ahí están las reglas
 * explicadas); FinanceTest compara los dos con los casos de tools/make_finance_cases.py.
 */
data class FinanceLine(val label: String, val detail: String, val amount: Double, val kind: String, val code: String = "") {
    val minus: Boolean get() = kind == "descuento"
}

data class FinanceResult(
    val ym: YearMonth,
    val payDate: LocalDate?,
    val label: String,
    val base: Double,
    val lines: List<FinanceLine>,
    val ingresos: Double,
    val descuentos: Double,
    val net: Double,
    val notes: List<String>,
)

data class Raise(val from: String, val amount: Double)

/** Vista anual: cada concepto sumado en los doce pagos del año (igual que compute_year de la web). */
data class FinanceYear(
    val year: Int,
    val lines: List<FinanceLine>,
    val months: List<FinanceResult>,
    val ingresos: Double,
    val descuentos: Double,
    val net: Double,
    val notes: List<String>,
)

object Finance {
    // El sueldo base de serie es el mínimo del país (comercio y servicios): el de cada quien va en
    // su ficha de Finanzas, que viaja en su plan, y no en el código.
    val DEFAULTS = linkedMapOf(
        "base" to 408.80, "alim" to 1.25, "transp" to 2.0, "noche" to 4.75, "tarde" to 1.0, "asueto" to 2.0,
        "afp" to 7.25, "isss" to 3.0, "isss_tope" to 1000.0, "fondo" to 1.2, "retraso" to 3.0, "prima" to 70.0,
        "q25" to 50.0, "q25_tope" to 1500.0, "bono31" to 50.0,
    )
    val LABELS = mapOf(
        "base" to "Sueldo base general", "alim" to "Alimentación por día", "transp" to "Transporte por día",
        "noche" to "Nocturnidad: horas por noche", "tarde" to "Nocturnidad: horas por tarde", "asueto" to "Asueto: veces la hora",
        "afp" to "AFP %", "isss" to "ISSS %", "isss_tope" to "ISSS: tope (0 = sin tope)", "fondo" to "Fondo de protección %",
        "retraso" to "Meses de retraso de extras", "prima" to "Prima de junio %",
        "q25" to "Quincena 25 de enero %", "q25_tope" to "Quincena 25: salario máximo (0 = sin tope)",
        "bono31" to "Bono al empleado %",
    )
    private val MARKERS = setOf("asueto", "incapacidad", "permiso")
    private val MONTHS = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre",
        "octubre", "noviembre", "diciembre")

    /** Redondeo normal a centavos, igual que r2() de la web. */
    fun r2(x: Double) = floor(x * 100 + 0.5 + 1e-7) / 100

    fun fmt(x: Double): String = String.format(Locale.US, "%,.2f", x)
    fun money(x: Double): String = (if (x < 0) "−$" else "$") + fmt(kotlin.math.abs(x))
    fun num(x: Double): String =
        if (x == floor(x) && kotlin.math.abs(x) < 1e15) x.toLong().toString() else BigDecimal.valueOf(x).stripTrailingZeros().toPlainString()

    fun raw(settings: Map<String, String>): JSONObject =
        runCatching { JSONObject(settings["finance"].orEmpty().ifBlank { "{}" }) }.getOrNull() ?: JSONObject()

    private fun numOf(v: Any?): Double? = when (v) {
        null, JSONObject.NULL -> null
        is Number -> v.toDouble()
        is String -> v.trim().takeIf { it.isNotEmpty() }?.toDoubleOrNull()
        else -> null
    }

    /** Tarifas con sus valores por defecto donde falten o no sean número. */
    fun rates(settings: Map<String, String>): Map<String, Double> {
        val o = raw(settings)
        val out = DEFAULTS.mapValues { (k, def) -> numOf(o.opt(k)) ?: def }.toMutableMap()
        out["retraso"] = out.getValue("retraso").toInt().coerceIn(0, 12).toDouble()
        return out
    }

    private fun personObj(settings: Map<String, String>, personId: Int): JSONObject? =
        raw(settings).optJSONObject("people")?.optJSONObject(personId.toString())

    fun ownBase(settings: Map<String, String>, personId: Int): Double? = numOf(personObj(settings, personId)?.opt("base"))

    fun raises(settings: Map<String, String>, personId: Int): List<Raise> {
        val a = personObj(settings, personId)?.optJSONArray("raises") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Raise(it.optString("from").take(7), numOf(it.opt("amount")) ?: 0.0) }
            .sortedBy { it.from }
    }

    fun baseFor(settings: Map<String, String>, rates: Map<String, Double>, personId: Int, ym: YearMonth): Double {
        val key = "%04d-%02d".format(ym.year, ym.monthValue)
        return (ownBase(settings, personId) ?: rates.getValue("base")) + raises(settings, personId).filter { it.from <= key }.sumOf { it.amount }
    }

    /** Opción `finance` con la base o los aumentos de una persona cambiados (para guardarla en /api/settings). */
    fun withPerson(settings: Map<String, String>, personId: Int, base: Double?, raises: List<Raise>): String {
        val o = raw(settings)
        val people = o.optJSONObject("people") ?: JSONObject().also { o.put("people", it) }
        val p = people.optJSONObject(personId.toString()) ?: JSONObject()
        if (base == null) p.remove("base") else p.put("base", base)
        p.put("raises", JSONArray(raises.sortedBy { it.from }.map { JSONObject().put("from", it.from).put("amount", it.amount) }))
        people.put(personId.toString(), p)
        return o.toString()
    }

    /** Porcentaje del bono del 31 de diciembre de esa persona (el suyo o el general). */
    fun bonoPct(settings: Map<String, String>, personId: Int): Double =
        numOf(personObj(settings, personId)?.opt("bono")) ?: rates(settings).getValue("bono31")

    /** El suyo, o null si usa el general. */
    fun ownBono(settings: Map<String, String>, personId: Int): Double? = numOf(personObj(settings, personId)?.opt("bono"))

    fun withBono(settings: Map<String, String>, personId: Int, pct: Double?): String {
        val o = raw(settings)
        val people = o.optJSONObject("people") ?: JSONObject().also { o.put("people", it) }
        val p = people.optJSONObject(personId.toString()) ?: JSONObject()
        if (pct == null) p.remove("bono") else p.put("bono", pct)
        people.put(personId.toString(), p)
        return o.toString()
    }

    /** ¿Está marcada como interina? Entonces no se le da por hecho el año de empresa. */
    fun interino(settings: Map<String, String>, personId: Int): Boolean =
        raw(settings).optJSONObject("people")?.optJSONObject(personId.toString())?.optBoolean("interino") == true

    fun withInterino(settings: Map<String, String>, personId: Int, interino: Boolean): String {
        val o = raw(settings)
        val people = o.optJSONObject("people") ?: JSONObject().also { o.put("people", it) }
        val p = people.optJSONObject(personId.toString()) ?: JSONObject()
        if (interino) p.put("interino", true) else p.remove("interino")
        people.put(personId.toString(), p)
        return o.toString()
    }

    /**
     * Días en la empresa el día [upto], y de dónde sale la cuenta.
     *
     * Sin fecha de entrada se da por hecho que lleva más de un año: el calendario empieza cuando se
     * empezó a usar la app, no cuando entró la persona. A quien esté marcado como interino sí se le
     * cuenta desde el primer día pintado, que es lo más cerca de su entrada que tenemos.
     */
    fun servedDays(st: ShifterState, personId: Int, upto: LocalDate): Pair<Int, String>? {
        var saved = since(st.settings, personId).take(10)
        if (saved.isBlank()) {
            if (!interino(st.settings, personId)) return 2 * 365 to "sin fecha de entrada"
            saved = st.assignments.filter { it.personId == personId }.minOfOrNull { it.date }.orEmpty().take(10)
        }
        val start = runCatching { LocalDate.parse(saved) }.getOrNull() ?: return null
        val served = java.time.temporal.ChronoUnit.DAYS.between(start, upto).toInt()
        return if (served < 0) null else served to "desde $saved"
    }

    /** Fecha de entrada a la empresa que se guardó para esa persona (para el aguinaldo). */
    fun since(settings: Map<String, String>, personId: Int): String =
        raw(settings).optJSONObject("people")?.optJSONObject(personId.toString())?.optString("since").orEmpty()

    fun withSince(settings: Map<String, String>, personId: Int, since: String?): String {
        val o = raw(settings)
        val people = o.optJSONObject("people") ?: JSONObject().also { o.put("people", it) }
        val p = people.optJSONObject(personId.toString()) ?: JSONObject()
        if (since.isNullOrBlank()) p.remove("since") else p.put("since", since)
        people.put(personId.toString(), p)
        return o.toString()
    }

    fun withRates(settings: Map<String, String>, rates: Map<String, Double>?): String {
        val o = raw(settings)
        DEFAULTS.keys.forEach { o.remove(it) }
        rates?.forEach { (k, v) -> o.put(k, v) }
        return o.toString()
    }

    fun nextPayMonth(st: ShifterState, today: LocalDate = LocalDate.now()): YearMonth {
        val ym = YearMonth.from(today)
        val pd = st.payDay(ym)
        return if (pd != null && pd.isBefore(today)) ym.plusMonths(1) else ym
    }

    private class Data(st: ShifterState, personId: Int) {
        val shift = st.shifts.associateBy { it.id }
        val asuetos = HashSet<String>()
        val byDate = HashMap<String, MutableList<Assignment>>()
        private val contract = HashMap<String, Boolean>()

        init {
            for (a in st.assignments) {
                val s = shift[a.shiftId] ?: continue
                if (s.group == "asueto") asuetos += a.date
                if (a.personId == personId) byDate.getOrPut(a.date) { mutableListOf() } += a
            }
        }

        fun group(a: Assignment) = shift.getValue(a.shiftId).group
        fun isWork(a: Assignment) = shift.getValue(a.shiftId).let { !it.isOff && it.group !in MARKERS }
        private fun groups(d: String) = byDate[d].orEmpty().map(::group).toSet()

        fun inContract(ym: String) = contract.getOrPut(ym) { byDate.keys.any { it.startsWith(ym) && (groups(it) - setOf("asueto", "notrabajado")).isNotEmpty() } }

        fun counted(d: String): Boolean {
            val g = groups(d)
            if (g.isEmpty() || "notrabajado" in g) return false
            return (g - "asueto").isNotEmpty() || inContract(d.take(7))
        }

        fun days(ym: YearMonth) = (1..ym.lengthOfMonth()).map { ym.atDay(it).toString() }
        fun attended(ym: YearMonth) = days(ym).count { d -> byDate[d].orEmpty().any(::isWork) }
        fun work(ym: YearMonth) = days(ym).flatMap { d -> byDate[d].orEmpty().filter(::isWork).map { d to it } }

        private fun minutes(t: String?): Int? = t?.split(":")?.takeIf { it.size >= 2 }?.let { p ->
            val h = p[0].trim().toIntOrNull(); val m = p[1].trim().toIntOrNull()
            if (h == null || m == null) null else h * 60 + m
        }

        fun asuetoHours(d: String, a: Assignment): Double {
            val s = shift.getValue(a.shiftId)
            val start = minutes(a.customStart ?: s.start) ?: return 0.0
            var end = minutes(a.customEnd ?: s.end) ?: return 0.0
            if (end <= start) end += 1440
            val day = LocalDate.parse(d)
            var total = 0
            for (k in 0..1) if (day.plusDays(k.toLong()).toString() in asuetos) {
                val lo = 1440 * k; val hi = 1440 * (k + 1)
                total += maxOf(0, minOf(end, hi) - maxOf(start, lo))
            }
            return total / 60.0
        }
    }

    private val YEAR_LABELS = linkedMapOf(
        "sueldo" to "Sueldo", "nocturnidad" to "Nocturnidad", "asueto" to "Asueto", "alimentacion" to "Alimentación",
        "transporte" to "Transporte", "prima" to "Prima", "quincena25" to "Quincena 25", "bono31" to "Bono al empleado", "aguinaldo" to "Aguinaldo",
        "afp" to "AFP", "isss" to "ISSS", "fondo" to "Fondo de protección",
    )

    /**
     * Aguinaldo de diciembre (El Salvador, arts. 196-198 del Código de Trabajo): se paga entre el 12 y
     * el 20 de diciembre y son días de sueldo según los años en la empresa al 12 de diciembre: 15 días
     * de 1 a 3 años, 19 de 3 a 10 y 21 de 10 en adelante; con menos de un año, la parte proporcional.
     * La fecha de entrada es la que se guarde en Finanzas (ver servedDays).
     * No le quitan AFP ni ISSS, por eso va aparte de los meses.
     */
    fun aguinaldo(st: ShifterState, personId: Int, year: Int): FinanceLine? {
        val (served, desde) = servedDays(st, personId, LocalDate.of(year, 12, 12)) ?: return null
        val years = served / 365.25
        val (days, txt) = when {
            years >= 10 -> 21.0 to "10 años o más en la empresa"
            years >= 3 -> 19.0 to "de 3 a 10 años en la empresa"
            years >= 1 -> 15.0 to "de 1 a 3 años en la empresa"
            else -> (Math.round(15.0 * served / 365 * 100) / 100.0) to "parte proporcional: $served días en la empresa"
        }
        val daily = baseFor(st.settings, rates(st.settings), personId, YearMonth.of(year, 12)) / 30
        return FinanceLine("Aguinaldo", "${num(days)} días × ${fmt(daily)} · $txt ($desde)",
            r2(daily * days), "ingreso", "aguinaldo")
    }

    /**
     * Quincena 25 (El Salvador, Ley Especial Quincena 25, enero de 2026): un pago extra del 50 % del
     * salario básico mensual, entre el 15 y el 25 de enero, para quien gana hasta $1,500. Con menos
     * de un año trabajado va la parte proporcional, como el aguinaldo. No le quitan renta, ISSS ni
     * AFP. La fecha de entrada es la que se guarde en Finanzas (ver servedDays).
     */
    fun quincena25(st: ShifterState, personId: Int, year: Int): FinanceLine? {
        val cfg = rates(st.settings)
        val pct = cfg.getValue("q25")
        if (pct == 0.0) return null
        val base = baseFor(st.settings, cfg, personId, YearMonth.of(year, 1))
        val tope = cfg.getValue("q25_tope")
        if (tope > 0 && base > tope) return null
        val (served, desde) = servedDays(st, personId, LocalDate.of(year, 1, 25)) ?: return null
        val full = r2(base * pct / 100)
        val detail = if (served >= 365) "${num(pct)} % de la base ${fmt(base)} · un año o más ($desde)"
        else "${num(pct)} % de la base ${fmt(base)} × $served/365 · parte proporcional ($desde)"
        return FinanceLine("Quincena 25", detail, if (served >= 365) full else r2(full * served / 365), "ingreso", "quincena25")
    }

    /** Los doce pagos del año sumados por concepto. */
    fun computeYear(st: ShifterState, personId: Int, year: Int): FinanceYear {
        val months = (1..12).map { compute(st, personId, YearMonth.of(year, it)) }
        val sum = LinkedHashMap<String, Pair<FinanceLine, Int>>()
        for (r in months) for (l in r.lines) {
            val code = l.code.ifBlank { l.label }
            val prev = sum[code]
            val acc = (prev?.first?.amount ?: 0.0) + l.amount
            val n = (prev?.second ?: 0) + if (l.amount != 0.0) 1 else 0
            sum[code] = FinanceLine(YEAR_LABELS[code] ?: l.label, "", r2(acc), l.kind, code) to n
        }
        val order = YEAR_LABELS.keys.toList()
        val lines = sum.values
            .sortedBy { order.indexOf(it.first.code).let { i -> if (i < 0) 99 else i } }
            .map { (l, n) -> l.copy(detail = "$n mes${if (n != 1) "es" else ""} del año") }
        val ag = aguinaldo(st, personId, year)
        val all = if (ag == null) lines else {
            val i = lines.indexOfFirst { it.minus }.let { if (it < 0) lines.size else it }
            lines.subList(0, i) + ag + lines.subList(i, lines.size)
        }
        val ingresos = r2(all.filter { !it.minus }.sumOf { it.amount })
        val descuentos = r2(-all.filter { it.minus }.sumOf { it.amount })
        return FinanceYear(
            year = year, lines = all, months = months, ingresos = ingresos, descuentos = descuentos,
            net = r2(ingresos - descuentos),
            notes = listOf("Suma de los doce pagos del año, con el calendario que hay ahora.",
                "Los meses que todavía no han pasado son una estimación.",
                "El aguinaldo se paga entre el 12 y el 20 de diciembre, según los años en la empresa."),
        )
    }

    fun compute(st: ShifterState, personId: Int, ym: YearMonth): FinanceResult {
        val settings = st.settings
        val cfg = rates(settings)
        val data = Data(st, personId)
        val lines = mutableListOf<FinanceLine>()
        val notes = mutableListOf<String>()
        fun line(label: String, detail: String, amount: Double, kind: String = "ingreso", code: String = "") { lines += FinanceLine(label, detail, r2(amount), kind, code) }
        fun mName(m: Int) = MONTHS[m - 1]
        fun s(n: Int) = if (n != 1) "s" else ""

        val base = baseFor(settings, cfg, personId, ym)
        val days = data.days(ym)
        val counted = days.count(data::counted)
        val sueldo: Double
        if (counted == days.size) {
            sueldo = r2(base)
            line("Sueldo de ${mName(ym.monthValue)}", "mes completo · base ${fmt(base)}", sueldo, code = "sueldo")
        } else {
            sueldo = r2(base / days.size * counted)
            line("Sueldo de ${mName(ym.monthValue)}", "$counted de ${days.size} días · base ${fmt(base)}", sueldo, code = "sueldo")
            if (counted == 0) notes += "${mName(ym.monthValue).replaceFirstChar { it.uppercase() }} no tiene días en el calendario: se toma como fuera de contrato."
        }

        val retraso = cfg.getValue("retraso").toInt()
        val eym = ym.minusMonths(retraso.toLong())
        val hora = baseFor(settings, cfg, personId, eym) / eym.lengthOfMonth() / 8
        var noches = 0; var tardes = 0; var horasAsueto = 0.0
        for ((d, a) in data.work(eym)) {
            when (data.group(a)) { "noche" -> noches++; "tarde" -> tardes++ }
            horasAsueto += data.asuetoHours(d, a)
        }
        val horaTxt = String.format(Locale.US, "%.4f", hora)
        val noct = r2(hora * (cfg.getValue("noche") * noches + cfg.getValue("tarde") * tardes))
        line("Nocturnidad de ${mName(eym.monthValue)}", "$noches noche${s(noches)} y $tardes tarde${s(tardes)} · hora $horaTxt", noct, code = "nocturnidad")
        val asueto = r2(hora * cfg.getValue("asueto") * horasAsueto)
        if (horasAsueto != 0.0) line("Asueto de ${mName(eym.monthValue)}",
            "${num(Math.round(horasAsueto * 100) / 100.0)} h × ${num(cfg.getValue("asueto"))} · hora $horaTxt", asueto, code = "asueto")

        val pym = ym.minusMonths(1)
        val asist = data.attended(pym)
        val alim = r2(asist * cfg.getValue("alim"))
        val transp = r2(asist * cfg.getValue("transp"))
        if (cfg.getValue("alim") != 0.0) line("Alimentación de ${mName(pym.monthValue)}", "$asist días × ${fmt(cfg.getValue("alim"))}", alim, code = "alimentacion")
        if (cfg.getValue("transp") != 0.0) line("Transporte de ${mName(pym.monthValue)}", "$asist días × ${fmt(cfg.getValue("transp"))}", transp, code = "transporte")

        if (ym.monthValue == 6 && cfg.getValue("prima") != 0.0) {
            var d = LocalDate.of(ym.year - 1, 6, 1)
            val end = LocalDate.of(ym.year, 6, 1)
            var pdays = 0
            while (d.isBefore(end)) { if (data.counted(d.toString())) pdays++; d = d.plusDays(1) }
            if (pdays > 0) line("Prima", "$pdays días de junio a mayo × ${num(cfg.getValue("prima"))} %", r2(base * pdays / 365 * cfg.getValue("prima") / 100), code = "prima")
        }

        // quincena 25 de enero: va con este pago pero sin descuentos (no entra en `gravado`)
        if (ym.monthValue == 1 && counted > 0) {
            quincena25(st, personId, ym.year)?.let {
                line(it.label, it.detail, it.amount, code = it.code)
                notes += "La Quincena 25 se paga entre el 15 y el 25 de enero y no lleva renta, ISSS ni AFP."
            }
        }

        // bono al empleado: por haber estado en diciembre (un mes de solo asuetos no cuenta) y no
        // tener «no trabajado» el 31; como la Quincena 25, va con este pago pero sin descuentos
        if (ym.monthValue == 1) {
            val pct = bonoPct(settings, personId)
            val d = "${ym.year - 1}-12-31"
            if (pct != 0.0 && data.inContract(d.take(7)) && data.byDate[d].orEmpty().none { data.group(it) == "notrabajado" }) {
                line("Bono al empleado", "${num(pct)} % de la base ${fmt(base)} · estuvo en diciembre",
                    r2(base * pct / 100), code = "bono31")
                notes += "El bono al empleado se paga el 8 de enero y no lleva renta, ISSS ni AFP. " +
                    "Se queda sin él quien tenga «No trabajado» el 31 o solo asuetos en diciembre."
            }
        }

        val gravado = r2(sueldo + noct + asueto)
        val afp = r2(gravado * cfg.getValue("afp") / 100)
        val tope = cfg.getValue("isss_tope")
        val isssBase = if (tope > 0) minOf(gravado, tope) else gravado
        val isss = r2(isssBase * cfg.getValue("isss") / 100)
        val fondo = r2(sueldo * cfg.getValue("fondo") / 100)
        if (afp != 0.0) line("AFP", "${num(cfg.getValue("afp"))} % de ${fmt(gravado)}", -afp, "descuento", "afp")
        if (isss != 0.0) line("ISSS", "${num(cfg.getValue("isss"))} % de ${fmt(isssBase)}", -isss, "descuento", "isss")
        if (fondo != 0.0) line("Fondo de protección", "${num(cfg.getValue("fondo"))} % de ${fmt(sueldo)}", -fondo, "descuento", "fondo")

        val ingresos = r2(lines.filter { !it.minus }.sumOf { it.amount })
        val descuentos = r2(-lines.filter { it.minus }.sumOf { it.amount })
        if (ym.monthValue == 12) notes += "El aguinaldo de diciembre no va en este pago: se ve en la vista de Año."
        notes += "Estimado. La nocturnidad y el asueto llegan con $retraso meses de retraso; a veces se juntan dos meses o se atrasan uno más."
        return FinanceResult(
            ym = ym, payDate = st.payDay(ym), label = "${mName(ym.monthValue).replaceFirstChar { it.uppercase() }} ${ym.year}",
            base = r2(base), lines = lines, ingresos = ingresos, descuentos = descuentos, net = r2(ingresos - descuentos), notes = notes,
        )
    }
}
