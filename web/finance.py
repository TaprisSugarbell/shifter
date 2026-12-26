"""Salario aproximado del día de pago (sección Finanzas, se activa en Opciones).

La app Android hace la misma cuenta en Finance.kt; si cambias algo aquí, cámbialo también allí
(test_finanzas.py y FinanceTest.kt comprueban los mismos casos).

Reglas (salario de interinato, cuadradas con boletas reales):
- Sueldo del mes de pago = base completa si todos los días del mes están en el calendario; si no,
  base / días del mes × días con turno (sin contar los «No trabajado» ni los días que solo tienen asueto,
  que se pone a todo el equipo). Un mes sin días se toma como fuera de contrato.
- Alimentación y transporte = días trabajados del mes anterior × tarifa (mañana + tarde el mismo día = 1 día).
- Nocturnidad y asueto se pagan con `retraso` meses (3 por defecto):
  hora = base de ese mes / días de ese mes / 8;
  nocturnidad = hora × (4.75 × noches + 1 × tardes); asueto = hora × 2 × horas trabajadas dentro del asueto.
- Descuentos (redondeo normal): AFP e ISSS sobre sueldo + extras (ISSS con tope); fondo solo sobre el sueldo.
- Prima en junio: base × días de contrato de junio a mayo / 365 × 70 %.
- Quincena 25 en enero: 50 % de la base para quien gana hasta $1,500, proporcional con menos de un
  año trabajado y sin descuentos (Ley Especial Quincena 25, enero de 2026).
- Bono al empleado: se paga el 8 de enero a quien trabajó en diciembre (turnos, libres… el asueto
  solo no cuenta) y no tenga «No trabajado» el 31. Es un porcentaje de la base (50 % de serie) y
  cada persona puede tener el suyo.
- Sin fecha de entrada se da por hecho que lleva más de un año; al marcado como interino se le
  cuenta desde el primer día pintado.
- Base por persona: base general (o la suya) + los aumentos desde su mes.
"""
import calendar
import json
import math
from datetime import date, timedelta

# El sueldo base de serie es el mínimo del país (comercio y servicios): el de cada quien se guarda
# en sus ajustes de Finanzas, que viajan en su plan, y no aquí.
DEFAULTS = {
    "base": 408.80,
    "alim": 1.25,
    "transp": 2.00,
    "noche": 4.75,
    "tarde": 1.0,
    "asueto": 2.0,
    "afp": 7.25,
    "isss": 3.0,
    "isss_tope": 1000.0,
    "fondo": 1.2,
    "retraso": 3,
    "prima": 70.0,
    "q25": 50.0,
    "q25_tope": 1500.0,
    "bono31": 50.0,
}
MARKERS = {"asueto", "incapacidad", "permiso"}
MONTHS = ["enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre",
          "octubre", "noviembre", "diciembre"]


def r2(x):
    """Redondeo normal a centavos (0.005 sube), igual en la app."""
    return math.floor(x * 100 + 0.5 + 1e-7) / 100


def fmt(x):
    return f"{x:,.2f}"


def num(x):
    return f"{x:g}"


def config(settings):
    """Tarifas y aumentos guardados en la opción `finance` (JSON); lo que falte toma el valor por defecto."""
    try:
        raw = json.loads(settings.get("finance") or "{}")
    except (TypeError, ValueError):
        raw = {}
    if not isinstance(raw, dict):
        raw = {}
    cfg = dict(DEFAULTS)
    for k, v in DEFAULTS.items():
        try:
            if raw.get(k) not in (None, ""):
                cfg[k] = type(v)(float(raw[k])) if isinstance(v, int) else float(raw[k])
        except (TypeError, ValueError):
            pass
    cfg["retraso"] = max(0, min(12, int(cfg["retraso"])))
    people = raw.get("people") if isinstance(raw.get("people"), dict) else {}
    cfg["people"] = people
    return cfg


def person_cfg(cfg, person_id):
    p = cfg["people"].get(str(person_id))
    return p if isinstance(p, dict) else {}


def base_for(cfg, person_id, y, m):
    """Sueldo base de la persona en ese mes: su base (o la general) + aumentos con `from` <= el mes."""
    p = person_cfg(cfg, person_id)
    try:
        base = float(p["base"]) if p.get("base") not in (None, "") else cfg["base"]
    except (TypeError, ValueError):
        base = cfg["base"]
    ym = f"{y:04d}-{m:02d}"
    for r in p.get("raises") or []:
        try:
            if isinstance(r, dict) and str(r.get("from", ""))[:7] <= ym:
                base += float(r.get("amount") or 0)
        except (TypeError, ValueError):
            pass
    return base


def add_months(y, m, n):
    t = y * 12 + (m - 1) + n
    return t // 12, t % 12 + 1


def pay_date(settings, y, m):
    """Día de pago del mes (con su excepción); si cae en domingo, el viernes anterior. None si no hay."""
    ov = settings.get(f"pay_day_{y:04d}-{m:02d}")
    try:
        pd = int(ov if ov not in (None, "") else (settings.get("pay_day") or 22))
    except (TypeError, ValueError):
        return None
    if pd < 1 or pd > 31:
        return None
    d = date(y, m, min(pd, calendar.monthrange(y, m)[1]))
    if d.weekday() == 6:
        d -= timedelta(days=2)
    return d


def next_pay_month(settings, today):
    """Mes del próximo pago (el de este mes si aún no pasó)."""
    y, m = today.year, today.month
    pd = pay_date(settings, y, m)
    if pd is not None and pd < today:
        y, m = add_months(y, m, 1)
    return y, m


def _minutes(hhmm):
    try:
        h, mi = str(hhmm).split(":")[:2]
        return int(h) * 60 + int(mi)
    except (ValueError, AttributeError):
        return None


class Data:
    """Turnos de una persona preparados para las cuentas."""

    def __init__(self, shifts, assignments, person_id):
        self.shift = {s["id"]: s for s in shifts}
        self.asuetos = set()
        self.by_date = {}
        self._contract = {}
        for a in assignments:
            s = self.shift.get(a["shift_id"])
            if not s:
                continue
            if s.get("shift_group") == "asueto":
                self.asuetos.add(a["date"])
            if a["person_id"] == person_id:
                self.by_date.setdefault(a["date"], []).append(a)

    def group(self, a):
        return self.shift[a["shift_id"]].get("shift_group") or ""

    def is_work(self, a):
        s = self.shift[a["shift_id"]]
        return not s.get("is_off") and (s.get("shift_group") or "") not in MARKERS

    def _groups(self, d):
        return {self.group(a) for a in self.by_date.get(d, [])}

    def in_contract(self, ym):
        """¿Tiene ese mes algún día propio (turno, libre…)? El asueto lo tiene todo el equipo, así que no basta."""
        if ym not in self._contract:
            self._contract[ym] = any(
                k.startswith(ym) and (self._groups(k) - {"asueto", "notrabajado"}) for k in self.by_date)
        return self._contract[ym]

    def counted(self, d):
        """¿Día pagado en el sueldo? Tiene turno, libre o asueto (en un mes con contrato) y no es «No trabajado»."""
        groups = self._groups(d)
        if not groups or "notrabajado" in groups:
            return False
        return bool(groups - {"asueto"}) or self.in_contract(d[:7])

    def first_day(self):
        """El primer día que esa persona tiene pintado (sirve de fecha de entrada si no hay otra)."""
        return min(self.by_date) if self.by_date else ""

    def month_days(self, y, m):
        return [f"{y:04d}-{m:02d}-{d:02d}" for d in range(1, calendar.monthrange(y, m)[1] + 1)]

    def attended(self, y, m):
        return sum(1 for d in self.month_days(y, m) if any(self.is_work(a) for a in self.by_date.get(d, [])))

    def work(self, y, m):
        for d in self.month_days(y, m):
            for a in self.by_date.get(d, []):
                if self.is_work(a):
                    yield d, a

    def asueto_hours(self, d, a):
        s = self.shift[a["shift_id"]]
        start = _minutes(a.get("custom_start") or s.get("start_time"))
        end = _minutes(a.get("custom_end") or s.get("end_time"))
        if start is None or end is None:
            return 0.0
        if end <= start:
            end += 1440
        day = date.fromisoformat(d)
        total = 0
        for k in (0, 1):
            if (day + timedelta(days=k)).isoformat() in self.asuetos:
                lo, hi = 1440 * k, 1440 * (k + 1)
                total += max(0, min(end, hi) - max(start, lo))
        return total / 60


def bono_pct(cfg, person_id):
    """Porcentaje del bono del 31 de diciembre de esa persona (el suyo o el general)."""
    p = person_cfg(cfg, person_id)
    try:
        return float(p["bono"]) if p.get("bono") not in (None, "") else cfg["bono31"]
    except (TypeError, ValueError):
        return cfg["bono31"]


def bono31(cfg, person_id, y, data):
    """Bono al empleado: lo pagan el 8 de enero a quien estuvo en diciembre (el del año anterior al
    pago) y no tenga «No trabajado» el 31. Un mes con solo asuetos pintados no cuenta: el asueto lo
    lleva todo el equipo. Es un porcentaje de la base de enero y cambia según la persona (50 % o
    60 %). No le quitan renta, ISSS ni AFP, igual que la Quincena 25."""
    pct = bono_pct(cfg, person_id)
    if not pct:
        return None
    d = f"{y - 1:04d}-12-31"
    if not data.in_contract(d[:7]):
        return None
    if any(data.group(a) == "notrabajado" for a in data.by_date.get(d, [])):
        return None
    base = base_for(cfg, person_id, y, 1)
    return {"code": "bono31", "label": "Bono al empleado", "kind": "ingreso",
            "amount": r2(base * pct / 100),
            "detail": f"{num(pct)} % de la base {fmt(base)} · estuvo en diciembre"}


def compute(settings, shifts, assignments, person_id, y, m):
    """Desglose del pago de (y, m) para la persona."""
    cfg = config(settings)
    data = Data(shifts, assignments, person_id)
    lines, notes = [], []

    def line(label, detail, amount, kind="ingreso", code=""):
        lines.append({"label": label, "detail": detail, "amount": r2(amount), "kind": kind, "code": code})

    # sueldo del mes de pago
    base = base_for(cfg, person_id, y, m)
    days = data.month_days(y, m)
    counted = sum(1 for d in days if data.counted(d))
    if counted == len(days):
        sueldo = r2(base)
        line(f"Sueldo de {MONTHS[m - 1]}", f"mes completo · base {fmt(base)}", sueldo, code="sueldo")
    else:
        sueldo = r2(base / len(days) * counted)
        line(f"Sueldo de {MONTHS[m - 1]}", f"{counted} de {len(days)} días · base {fmt(base)}", sueldo, code="sueldo")
        if counted == 0:
            notes.append(f"{MONTHS[m - 1].capitalize()} no tiene días en el calendario: se toma como fuera de contrato.")

    # nocturnidad y asueto de hace `retraso` meses
    ey, em = add_months(y, m, -cfg["retraso"])
    edays = calendar.monthrange(ey, em)[1]
    hora = base_for(cfg, person_id, ey, em) / edays / 8
    noches = tardes = 0
    horas_asueto = 0.0
    for d, a in data.work(ey, em):
        g = data.group(a)
        noches += g == "noche"
        tardes += g == "tarde"
        horas_asueto += data.asueto_hours(d, a)
    noct = r2(hora * (cfg["noche"] * noches + cfg["tarde"] * tardes))
    line(f"Nocturnidad de {MONTHS[em - 1]}",
         f"{noches} noche{'s' if noches != 1 else ''} y {tardes} tarde{'s' if tardes != 1 else ''} · hora {hora:.4f}", noct, code="nocturnidad")
    asueto = r2(hora * cfg["asueto"] * horas_asueto)
    if horas_asueto:
        line(f"Asueto de {MONTHS[em - 1]}", f"{num(round(horas_asueto, 2))} h × {num(cfg['asueto'])} · hora {hora:.4f}", asueto, code="asueto")

    # alimentación y transporte del mes anterior
    py, pm = add_months(y, m, -1)
    asist = data.attended(py, pm)
    alim = r2(asist * cfg["alim"])
    transp = r2(asist * cfg["transp"])
    if cfg["alim"]:
        line(f"Alimentación de {MONTHS[pm - 1]}", f"{asist} días × {fmt(cfg['alim'])}", alim, code="alimentacion")
    if cfg["transp"]:
        line(f"Transporte de {MONTHS[pm - 1]}", f"{asist} días × {fmt(cfg['transp'])}", transp, code="transporte")

    # prima de junio
    prima = 0.0
    if m == 6 and cfg["prima"]:
        pdays = 0
        d0 = date(y - 1, 6, 1)
        while d0 < date(y, 6, 1):
            pdays += data.counted(d0.isoformat())
            d0 += timedelta(days=1)
        if pdays:
            prima = r2(base * pdays / 365 * cfg["prima"] / 100)
            line("Prima", f"{pdays} días de junio a mayo × {num(cfg['prima'])} %", prima, code="prima")

    # quincena 25 de enero: va con este pago pero sin descuentos (no entra en `gravado`)
    if m == 1 and counted:
        q25 = quincena25(cfg, person_id, y, data.first_day())
        if q25:
            line(q25["label"], q25["detail"], q25["amount"], code=q25["code"])
            notes.append("La Quincena 25 se paga entre el 15 y el 25 de enero y no lleva renta, ISSS ni AFP.")

    # bono al empleado: por haber estado en diciembre; se paga el 8 de enero, también sin descuentos
    if m == 1:
        bono = bono31(cfg, person_id, y, data)
        if bono:
            line(bono["label"], bono["detail"], bono["amount"], code=bono["code"])
            notes.append("El bono al empleado se paga el 8 de enero y no lleva renta, ISSS ni AFP. "
                         "Se queda sin él quien tenga «No trabajado» el 31 o solo asuetos en diciembre.")

    gravado = r2(sueldo + noct + asueto)
    afp = r2(gravado * cfg["afp"] / 100)
    isss_base = min(gravado, cfg["isss_tope"]) if cfg["isss_tope"] > 0 else gravado
    isss = r2(isss_base * cfg["isss"] / 100)
    fondo = r2(sueldo * cfg["fondo"] / 100)
    if afp:
        line("AFP", f"{num(cfg['afp'])} % de {fmt(gravado)}", -afp, "descuento", code="afp")
    if isss:
        line("ISSS", f"{num(cfg['isss'])} % de {fmt(isss_base)}", -isss, "descuento", code="isss")
    if fondo:
        line("Fondo de protección", f"{num(cfg['fondo'])} % de {fmt(sueldo)}", -fondo, "descuento", code="fondo")

    ingresos = r2(sum(x["amount"] for x in lines if x["kind"] == "ingreso"))
    descuentos = r2(-sum(x["amount"] for x in lines if x["kind"] == "descuento"))
    if m == 12:
        notes.append("El aguinaldo de diciembre no va en este pago: se ve en la vista de Año.")
    notes.append(f"Estimado. La nocturnidad y el asueto llegan con {cfg['retraso']} meses de retraso; "
                 "a veces se juntan dos meses o se atrasan uno más.")
    pd = pay_date(settings, y, m)
    return {
        "year": y,
        "month": m,
        "pay_date": pd.isoformat() if pd else None,
        "label": f"{MONTHS[m - 1].capitalize()} {y}",
        "base": r2(base),
        "lines": lines,
        "ingresos": ingresos,
        "descuentos": descuentos,
        "net": r2(ingresos - descuentos),
        "notes": notes,
    }


def compute_db(conn, person_id, y=None, m=None, today=None):
    settings = {row["key"]: row["value"] for row in conn.execute("SELECT key, value FROM settings")}
    shifts = [dict(r) for r in conn.execute("SELECT * FROM shifts")]
    if y is None or m is None:
        y, m = next_pay_month(settings, today or date.today())
    # basta con un año hacia atrás (prima) y el mes de pago
    lo = date(y - 1, 5, 1).isoformat()
    hi = date(*add_months(y, m, 1), 1).isoformat()
    assignments = [dict(r) for r in conn.execute(
        "SELECT person_id, date, shift_id, custom_start, custom_end FROM assignments WHERE date >= ? AND date < ?", (lo, hi))]
    return compute(settings, shifts, assignments, person_id, y, m)


# --- Vista anual: los doce pagos del año sumados por concepto ---
# El código de cada línea (sueldo, nocturnidad, afp…) es lo que permite sumarlas sin mirar el texto.
YEAR_LABELS = {
    "sueldo": "Sueldo",
    "nocturnidad": "Nocturnidad",
    "asueto": "Asueto",
    "alimentacion": "Alimentación",
    "transporte": "Transporte",
    "prima": "Prima",
    "quincena25": "Quincena 25",
    "bono31": "Bono al empleado",
    "aguinaldo": "Aguinaldo",
    "afp": "AFP",
    "isss": "ISSS",
    "fondo": "Fondo de protección",
}


def served_days(cfg, person_id, first_day, upto):
    """Días en la empresa el día `upto`, y de dónde sale la cuenta.

    Sin fecha de entrada se da por hecho que lleva más de un año: el calendario empieza cuando se
    empezó a usar la app, no cuando entró la persona. A quien esté marcado como interino sí se le
    cuenta desde el primer día pintado, que es lo más cerca de su entrada que tenemos.
    """
    p = person_cfg(cfg, person_id)
    since = str(p.get("since") or "")[:10]
    if not since:
        if not p.get("interino"):
            return 2 * 365, "sin fecha de entrada"
        since = str(first_day or "")[:10]
    try:
        start = date.fromisoformat(since)
    except ValueError:
        return None
    served = (upto - start).days
    if served < 0:
        return None
    return served, f"desde {since}"


def aguinaldo(cfg, person_id, y, first_day):
    """Aguinaldo de diciembre (El Salvador, arts. 196-198 del Código de Trabajo): se paga entre el 12 y
    el 20 de diciembre y son días de sueldo según los años en la empresa al 12 de diciembre: 15 días de
    1 a 3 años, 19 de 3 a 10 y 21 de 10 en adelante; con menos de un año, la parte proporcional.
    La fecha de entrada es la que se guarde en Finanzas (ver served_days).
    No le quitan AFP ni ISSS, por eso va aparte de los meses."""
    got = served_days(cfg, person_id, first_day, date(y, 12, 12))
    if not got:
        return None
    served, desde = got
    years = served / 365.25
    if years >= 10:
        days, txt = 21.0, "10 años o más en la empresa"
    elif years >= 3:
        days, txt = 19.0, "de 3 a 10 años en la empresa"
    elif years >= 1:
        days, txt = 15.0, "de 1 a 3 años en la empresa"
    else:
        days, txt = round(15 * served / 365, 2), f"parte proporcional: {served} días en la empresa"
    daily = base_for(cfg, person_id, y, 12) / 30
    return {"code": "aguinaldo", "label": "Aguinaldo", "kind": "ingreso", "amount": r2(daily * days),
            "detail": f"{num(days)} días × {fmt(daily)} · {txt} ({desde})"}


def quincena25(cfg, person_id, y, first_day):
    """Quincena 25 (El Salvador, Ley Especial Quincena 25, enero de 2026): un pago extra del 50 % del
    salario básico mensual, entre el 15 y el 25 de enero, para quien gana hasta $1,500. Con menos de
    un año trabajado va la parte proporcional, como el aguinaldo. No le quitan renta, ISSS ni AFP.
    La fecha de entrada es la que se guarde en Finanzas (ver served_days)."""
    pct = cfg["q25"]
    if not pct:
        return None
    base = base_for(cfg, person_id, y, 1)
    tope = cfg["q25_tope"]
    if tope > 0 and base > tope:
        return None
    got = served_days(cfg, person_id, first_day, date(y, 1, 25))
    if not got:
        return None
    served, desde = got
    full = r2(base * pct / 100)
    if served >= 365:
        return {"code": "quincena25", "label": "Quincena 25", "kind": "ingreso", "amount": full,
                "detail": f"{num(pct)} % de la base {fmt(base)} · un año o más ({desde})"}
    part = r2(full * served / 365)
    return {"code": "quincena25", "label": "Quincena 25", "kind": "ingreso", "amount": part,
            "detail": f"{num(pct)} % de la base {fmt(base)} × {served}/365 · parte proporcional ({desde})"}


def compute_year(settings, shifts, assignments, person_id, y, first_day=None):
    """Desglose del año: cada mes de pago y la suma de cada concepto."""
    months = [compute(settings, shifts, assignments, person_id, y, m) for m in range(1, 13)]
    totals = {}
    for r in months:
        for ln in r["lines"]:
            code = ln["code"] or ln["label"]
            t = totals.setdefault(code, {"code": code, "label": YEAR_LABELS.get(code, ln["label"]),
                                         "kind": ln["kind"], "amount": 0.0, "months": 0})
            t["amount"] = r2(t["amount"] + ln["amount"])
            t["months"] += 1 if ln["amount"] else 0
    order = list(YEAR_LABELS)
    lines = sorted(totals.values(), key=lambda t: (order.index(t["code"]) if t["code"] in order else 99, t["label"]))
    for t in lines:
        t["detail"] = f"{t['months']} mes{'es' if t['months'] != 1 else ''} del año"
    ag = aguinaldo(config(settings), person_id, y, first_day)
    if ag:
        kinds = [t["kind"] for t in lines]
        lines.insert(kinds.index("descuento") if "descuento" in kinds else len(lines), ag)
    ingresos = r2(sum(t["amount"] for t in lines if t["kind"] == "ingreso"))
    descuentos = r2(-sum(t["amount"] for t in lines if t["kind"] == "descuento"))
    return {
        "year": y,
        "label": f"Año {y}",
        "lines": lines,
        "months": [{"month": r["month"], "label": r["label"], "net": r["net"], "ingresos": r["ingresos"],
                    "descuentos": r["descuentos"], "pay_date": r["pay_date"]} for r in months],
        "ingresos": ingresos,
        "descuentos": descuentos,
        "net": r2(ingresos - descuentos),
        "notes": [
            "Suma de los doce pagos del año, con el calendario que hay ahora.",
            "Los meses que todavía no han pasado son una estimación.",
            "El aguinaldo se paga entre el 12 y el 20 de diciembre, según los años en la empresa.",
        ],
    }


def compute_year_db(conn, person_id, y):
    settings = {row["key"]: row["value"] for row in conn.execute("SELECT key, value FROM settings")}
    shifts = [dict(r) for r in conn.execute("SELECT * FROM shifts")]
    lo = date(y - 2, 5, 1).isoformat()
    hi = date(y + 1, 1, 1).isoformat()
    assignments = [dict(r) for r in conn.execute(
        "SELECT person_id, date, shift_id, custom_start, custom_end FROM assignments WHERE date >= ? AND date < ?", (lo, hi))]
    row = conn.execute("SELECT MIN(date) AS d FROM assignments WHERE person_id = ?", (person_id,)).fetchone()
    return compute_year(settings, shifts, assignments, person_id, y, row["d"] if row else None)
