"""Servicio de cambios de turno (shiftExchangeService).

Toda la validación y simulación de un cambio de turno vive aquí.
Las rutas solo orquestan persistencia y aplicación; este módulo no toca
el calendario real.
"""

from collections import defaultdict
from datetime import datetime, timedelta

WORK_GROUPS = ("mañana", "tarde", "noche")
# Días en los que esa persona no está: no se pueden dar ni recibir turnos en ellos
AWAY_GROUPS = ("permiso", "incapacidad", "notrabajado", "vacacion", "promocion")
AWAY_LABELS = {"permiso": "permiso", "incapacidad": "incapacidad", "notrabajado": "no trabajado", "vacacion": "vacación", "promocion": "promoción"}
GROUP_ABBR = {"mañana": "M", "tarde": "T", "noche": "N"}
GROUP_HOURS = {"mañana": 8 * 60, "tarde": 8 * 60, "noche": 16 * 60}


def to_minutes(value):
    if not value:
        return None
    hours, minutes = value.split(":")
    return int(hours) * 60 + int(minutes)


def fetch_swap_rows(conn, ids, person_id, lenient_rows=False):
    marks = ",".join("?" * len(ids))
    rows = conn.execute(
        f"SELECT a.id, a.person_id, a.date, a.shift_id, a.custom_start, a.custom_end, "
        f"s.shift_group, s.is_off, s.start_time, s.end_time, s.name AS shift_name, s.abbr, s.color "
        f"FROM assignments a JOIN shifts s ON s.id = a.shift_id WHERE a.id IN ({marks})",
        ids,
    ).fetchall()
    rows = [dict(row) for row in rows]
    found = {row["id"] for row in rows}
    missing = [i for i in ids if i not in found]
    if missing:
        return None, "Alguna asignación ya no existe"
    for row in rows:
        if row["person_id"] != person_id:
            return None, "La asignación no pertenece a esa persona"
        if lenient_rows:
            continue
        if row["is_off"]:
            return None, "Los cambios deben ser sobre turnos de trabajo (no libre/descanso)"
        if (row["shift_group"] or "") not in WORK_GROUPS:
            return None, "Los cambios deben ser sobre turnos de trabajo (M, T o N)"
    return rows, None


def row_hours(row):
    start = row["custom_start"] or row["start_time"]
    end = row["custom_end"] or row["end_time"]
    if not start or not end:
        return 0
    sm = to_minutes(start)
    em = to_minutes(end)
    if em <= sm:
        em += 1440
    return em - sm


def swap_mods(rows_remove, rows_add):
    receive_dates = {r["date"] for r in rows_add}
    mods = [
        {"action": "remove", "date": r["date"], "shift_id": r["shift_id"], "aid": r["id"]}
        for r in rows_remove
    ]
    mods += [
        {"action": "add", "date": r["date"], "group": r["shift_group"], "is_off": 0}
        for r in rows_add
    ]
    for r in rows_remove:
        if r["date"] not in receive_dates:
            mods.append({"action": "add", "date": r["date"], "group": "libre", "is_off": 1})
        if r["shift_group"] == "noche":
            nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
            mods.append({"action": "add", "date": nxt, "group": "libre", "is_off": 1})
    return mods


def same_swap_check(rows_a, rows_b):
    a_pairs = {(r["date"], r["shift_id"]) for r in rows_a}
    b_pairs = {(r["date"], r["shift_id"]) for r in rows_b}
    return a_pairs == b_pairs and len(a_pairs) > 0


def person_day_units(conn, person_id, start_d, end_d, mods):
    per_date = defaultdict(list)
    rows = conn.execute(
        "SELECT a.id AS aid, a.date, a.shift_id, s.shift_group, s.is_off FROM assignments a "
        "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date >= ? AND a.date <= ?",
        (person_id, start_d.strftime("%Y-%m-%d"), end_d.strftime("%Y-%m-%d")),
    ).fetchall()
    # un día de permiso o incapacidad no es un turno trabajado: ni él ni lo que cubre cuentan
    fuera = {row["date"] for row in rows if (row["shift_group"] or "") in AWAY_GROUPS}
    for row in rows:
        if row["is_off"]:
            continue
        if row["shift_group"] == "asueto":
            continue
        if row["date"] in fuera:
            continue
        if row["shift_group"] == "noche":
            per_date[row["date"]].append((row["aid"], 1))
            nxt = (datetime.strptime(row["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
            per_date[nxt].append((row["aid"], 1))
        else:
            per_date[row["date"]].append((row["aid"], 1))
    for mod in mods:
        if mod["action"] == "remove":
            for d in list(per_date.keys()):
                entries = per_date[d]
                for index, entry in enumerate(entries):
                    if entry[0] == mod["aid"]:
                        entries.pop(index)
                        break
        else:
            if mod.get("is_off"):
                continue
            if mod["group"] == "noche":
                per_date[mod["date"]].append((None, 1))
                nxt = (datetime.strptime(mod["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
                per_date[nxt].append((None, 1))
            else:
                per_date[mod["date"]].append((None, 1))
    return per_date


#: turnos seguidos como máximo en un cambio (la noche cuenta como 2)
MAX_RUN = 6


def swap_streak_violation(conn, person_id, anchor_dates, mods):
    dmin = min(datetime.strptime(x, "%Y-%m-%d") for x in anchor_dates) - timedelta(days=35)
    dmax = max(datetime.strptime(x, "%Y-%m-%d") for x in anchor_dates) + timedelta(days=35)
    per_date = person_day_units(conn, person_id, dmin, dmax, mods)
    run = 0
    day = dmin
    while day <= dmax:
        ds = day.strftime("%Y-%m-%d")
        units = sum(v for _, v in per_date.get(ds, []))
        run = run + units if units > 0 else 0
        # se pueden encadenar hasta MAX_RUN turnos (la noche vale 2); a partir de ahí, no
        if run > MAX_RUN:
            return True
        day += timedelta(days=1)
    return False


def off_day_entries(conn, person_id, dmin, dmax):
    per_date = defaultdict(list)
    rows = conn.execute(
        "SELECT a.id AS aid, a.date, s.is_off, s.shift_group FROM assignments a "
        "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date >= ? AND a.date <= ?",
        (person_id, dmin.strftime("%Y-%m-%d"), dmax.strftime("%Y-%m-%d")),
    ).fetchall()
    for row in rows:
        # la vacacion no es un libre: no cuenta para la racha de 5
        if row["shift_group"] in ("notrabajado", "permiso", "promocion", "vacacion"):
            continue
        per_date[row["date"]].append((row["aid"], row["is_off"]))
    return per_date


def off_run_violation(conn, person_id, anchor_dates, mods):
    dmin = min(datetime.strptime(x, "%Y-%m-%d") for x in anchor_dates) - timedelta(days=10)
    dmax = max(datetime.strptime(x, "%Y-%m-%d") for x in anchor_dates) + timedelta(days=10)
    per_date = off_day_entries(conn, person_id, dmin, dmax)
    for mod in mods:
        if mod["action"] == "remove":
            for d in list(per_date.keys()):
                entries = per_date[d]
                for index, entry in enumerate(entries):
                    if entry[0] == mod["aid"]:
                        entries.pop(index)
                        break
        else:
            per_date[mod["date"]].append((None, 1 if mod.get("is_off") else 0))
    run = 0
    day = dmin
    while day <= dmax:
        entries = per_date.get(day.strftime("%Y-%m-%d"), [])
        off = bool(entries) and all(e[1] for e in entries)
        run = run + 1 if off else 0
        if run >= 5:
            return True
        day += timedelta(days=1)
    return False


def same_month_error(rows):
    months = sorted({r["date"][:7] for r in rows})
    if len(months) > 1:
        return f"No se puede cambiar con días de otro mes: {', '.join(months)}"
    return None


def hours_label(rows):
    total = sum(row_hours(r) for r in rows)
    names = sorted({GROUP_ABBR.get(r["shift_group"], r["abbr"]) for r in rows})
    return f"{total // 60}h ({' + '.join(names)})"


def is_mt_day(rows, date_str):
    groups = {r["shift_group"] for r in rows if r["date"] == date_str}
    return groups == {"mañana", "tarde"}


def build_candidates(rows_a, rows_b):
    """Opciones de intercambio: cada una es (ids_a, ids_b, option, note)."""
    hours_a = sum(row_hours(r) for r in rows_a)
    hours_b = sum(row_hours(r) for r in rows_b)
    if hours_a == hours_b:
        return [([r["id"] for r in rows_a], [r["id"] for r in rows_b], None, None)]
    cands = []
    for side, (own, other, note_suffix) in (("a", (rows_a, rows_b, "de tu MT")), ("b", (rows_b, rows_a, "del MT de la otra persona"))):
        for d in sorted({r["date"] for r in own}):
            if not is_mt_day(own, d):
                continue
            for part, label in (("mañana", "mañana"), ("tarde", "tarde")):
                moved = [r for r in own if r["date"] == d and r["shift_group"] == part]
                if sum(row_hours(r) for r in moved) != sum(row_hours(r) for r in other):
                    continue
                if side == "a":
                    ids_a, ids_b = [r["id"] for r in moved], [r["id"] for r in other]
                else:
                    ids_a, ids_b = [r["id"] for r in other], [r["id"] for r in moved]
                option = f"{side}-{part[0]}"
                note = f"Se interpretó como cambio de la {label} {note_suffix}"
                cands.append((ids_a, ids_b, option, note))
    return cands


def simulated_state(conn, person_a, person_b, rows_a, rows_b):
    """Estado en memoria por persona {pid: {date: set(groups)}} tras el cambio.

    Incluye el recálculo de derivados: D el día siguiente a cada N y L en
    días que quedan vacíos (misma regla que usa el calendario real).
    """
    state, _err = apply_exchange_in_memory(conn, person_a, person_b, rows_a, rows_b)
    dmin, dmax = _window_bounds(rows_a + rows_b)
    return state, dmin, dmax


def _window_bounds(rows):
    dates = [r["date"] for r in rows]
    dmin = min(datetime.strptime(d, "%Y-%m-%d") for d in dates) - timedelta(days=2)
    dmax = max(datetime.strptime(d, "%Y-%m-%d") for d in dates) + timedelta(days=2)
    return dmin, dmax


def _db_day_state(conn, pid, dmin, dmax):
    state = defaultdict(set)
    db_rows = conn.execute(
        "SELECT a.id AS aid, a.date, s.shift_group FROM assignments a "
        "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date >= ? AND a.date <= ?",
        (pid, dmin.strftime("%Y-%m-%d"), dmax.strftime("%Y-%m-%d")),
    ).fetchall()
    for row in db_rows:
        group = row["shift_group"] or ""
        if group in WORK_GROUPS or group in ("libre", "descanso"):
            state[row["date"]].add(group)
    return state


def away_days(conn, pid, dmin, dmax):
    """Días del tramo en los que esa persona está de permiso, incapacidad, vacación o no trabajado."""
    marks = ",".join("?" * len(AWAY_GROUPS))
    rows = conn.execute(
        f"SELECT a.date, s.shift_group FROM assignments a JOIN shifts s ON s.id = a.shift_id "
        f"WHERE a.person_id = ? AND a.date >= ? AND a.date <= ? AND s.shift_group IN ({marks})",
        (pid, dmin.strftime("%Y-%m-%d"), dmax.strftime("%Y-%m-%d"), *AWAY_GROUPS),
    ).fetchall()
    return {row["date"]: row["shift_group"] for row in rows}


def _recalc_derived(state):
    for d in list(state):
        state[d].discard("descanso")
    for d in sorted(state):
        if "noche" in state[d]:
            nxt = (datetime.strptime(d, "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
            if not state[nxt] & set(WORK_GROUPS):
                state[nxt].add("descanso")
    for d in list(state):
        if not state[d]:
            state[d].add("libre")


def apply_exchange_in_memory(conn, person_a, person_b, rows_a, rows_b, lenient=False):
    """Aplica el cambio en memoria y devuelve ({pid: {date: set(groups)}}, error).

    Las altas se validan contra el estado previo del receptor (detecta
    duplicados) y al final se recalculan derivados (D tras N, L en vacíos).
    """
    dmin, dmax = _window_bounds(rows_a + rows_b)
    state = {
        person_a: _db_day_state(conn, person_a, dmin, dmax),
        person_b: _db_day_state(conn, person_b, dmin, dmax),
    }

    def night_freed(rows, date_str):
        prev = (datetime.strptime(date_str, "%Y-%m-%d") - timedelta(days=1)).strftime("%Y-%m-%d")
        return any((r["shift_group"] or "") == "noche" and r["date"] == prev for r in rows)

    away = {
        person_a: away_days(conn, person_a, dmin, dmax),
        person_b: away_days(conn, person_b, dmin, dmax),
    }

    def add_shift(pid_dst, dst_day, group, date_str, giver_rows):
        # ese día no está: un permiso o una incapacidad no se cubren con un cambio
        if not lenient and date_str in away[pid_dst]:
            return f"ese día está de {AWAY_LABELS[away[pid_dst][date_str]]} ({date_str})"
        if not lenient and group in WORK_GROUPS and "descanso" in dst_day and not night_freed(giver_rows, date_str):
            return f"No se puede sustituir el Descanso del {date_str} sin cambiar la noche"
        return overlap_error_for_add(dst_day, group, date_str)

    # ni se da ni se recibe un turno de un día de permiso: ese día esa persona no está
    if not lenient:
        for pid, rows in ((person_a, rows_a), (person_b, rows_b)):
            for r in rows:
                if r["date"] in away[pid]:
                    return state, f"{pid}: ese día está de {AWAY_LABELS[away[pid][r['date']]]} ({r['date']})"
    for r in rows_a:
        group = r["shift_group"] or ""
        state[person_a][r["date"]].discard(group)
    for r in rows_b:
        group = r["shift_group"] or ""
        state[person_b][r["date"]].discard(group)
    for r in rows_a:
        group = r["shift_group"] or ""
        err = add_shift(person_b, state[person_b][r["date"]], group, r["date"], rows_b)
        if err:
            return state, f"{person_b}: {err}"
        state[person_b][r["date"]].add(group)
    for r in rows_b:
        group = r["shift_group"] or ""
        err = add_shift(person_a, state[person_a][r["date"]], group, r["date"], rows_a)
        if err:
            return state, f"{person_a}: {err}"
        state[person_a][r["date"]].add(group)
    _recalc_derived(state[person_a])
    _recalc_derived(state[person_b])
    return state, None


def overlap_error_for_add(dst_day, group, date_str):
    work = dst_day & set(WORK_GROUPS)
    if group in dst_day:
        return f"Solapamiento: ya tiene {GROUP_ABBR.get(group, group)} el {date_str}"
    if group == "noche" and ("tarde" in dst_day or work == {"mañana", "tarde"}):
        return f"Solapamiento: Noche no se combina con Tarde el {date_str}"
    if group == "tarde" and ("noche" in dst_day or work == {"mañana", "tarde"}):
        return f"Solapamiento: Tarde no se combina con Noche o Mañana-Tarde el {date_str}"
    if group == "mañana" and work == {"mañana", "tarde"}:
        return f"Solapamiento: Mañana no se combina con Mañana-Tarde el {date_str}"
    return None


def after_night_error(state, pid, dmin, dmax, received=None):
    received = received or set()
    day = dmin
    while day <= dmax:
        ds = day.strftime("%Y-%m-%d")
        if "noche" in state[pid].get(ds, set()):
            nxt = (day + timedelta(days=1)).strftime("%Y-%m-%d")
            groups = state[pid].get(nxt, set())
            for g, label in (("mañana", "Mañana"), ("tarde", "Tarde"), ("noche", "Noche")):
                if g in groups and (nxt, g) not in received:
                    return f"Después de una Noche no puede haber {label}: día {nxt}"
        day += timedelta(days=1)
    return None


def max_work_run(conn, person_id, anchor_dates, mods):
    dmin = min(datetime.strptime(x, "%Y-%m-%d") for x in anchor_dates) - timedelta(days=35)
    dmax = max(datetime.strptime(x, "%Y-%m-%d") for x in anchor_dates) + timedelta(days=35)
    per_date = person_day_units(conn, person_id, dmin, dmax, mods)
    best = 0
    run = 0
    day = dmin
    while day <= dmax:
        units = sum(v for _, v in per_date.get(day.strftime("%Y-%m-%d"), []))
        run = run + units if units > 0 else 0
        best = max(best, run)
        day += timedelta(days=1)
    return best


def candidate_error(conn, person_a, person_b, rows_a, rows_b, people_names, lenient=False):
    if same_swap_check(rows_a, rows_b):
        return "Ese cambio no cambia nada: es el mismo turno y horario que ya trabaja"
    state, err = apply_exchange_in_memory(conn, person_a, person_b, rows_a, rows_b, lenient)
    if err:
        pid_str, msg = err.split(": ", 1)
        return f"{people_names.get(int(pid_str), pid_str)}: {msg}"
    dmin, dmax = _window_bounds(rows_a + rows_b)
    if not lenient:
        received_a = {(r["date"], r["shift_group"] or "") for r in rows_b}
        received_b = {(r["date"], r["shift_group"] or "") for r in rows_a}
        for pid, received in ((person_a, received_a), (person_b, received_b)):
            err = after_night_error(state, pid, dmin, dmax, received)
            if err:
                return f"{people_names.get(pid, 'La persona')}: {err}"
    dates = [r["date"] for r in rows_a + rows_b]
    mods_a = swap_mods(rows_a, rows_b)
    mods_b = swap_mods(rows_b, rows_a)
    if not lenient:
        if swap_streak_violation(conn, person_a, dates, mods_a):
            return f"{people_names.get(person_a, 'La persona que propone')} pasaría de {MAX_RUN} turnos seguidos (la noche cuenta como 2)"
        if swap_streak_violation(conn, person_b, dates, mods_b):
            return f"{people_names.get(person_b, 'La otra persona')} pasaría de {MAX_RUN} turnos seguidos (la noche cuenta como 2)"
        if off_run_violation(conn, person_a, dates, mods_a):
            return f"{people_names.get(person_a, 'La persona que propone')} tendría 5 libres seguidos"
        if off_run_violation(conn, person_b, dates, mods_b):
            return f"{people_names.get(person_b, 'La otra persona')} tendría 5 libres seguidos"
    return None


def validate_exchange(conn, person_a, person_b, rows_a, rows_b, forced=None, people_names=None, lenient=False):
    """Valida un cambio completo (pasos 1-8) y devuelve candidatos válidos.

    En modo lenient (registro de cambios pasados) se omiten las reglas de
    derivados (D tras N), rachas de 6 turnos y 5 libres seguidos.
    """
    people_names = people_names or {person_a: "La persona A", person_b: "La persona B"}
    err = same_month_error(rows_a + rows_b)
    if err:
        return {"ok": False, "error": err}
    hours_a = sum(row_hours(r) for r in rows_a)
    hours_b = sum(row_hours(r) for r in rows_b)
    cands = build_candidates(rows_a, rows_b)
    if not cands:
        return {
            "ok": False,
            "error": (
                f"Horas no equivalentes: das {hours_label(rows_a)} y recibes {hours_label(rows_b)}. "
                "Agrega o quita M o T para compensar."
            ),
        }
    results = []
    for ids_a, ids_b, option, note in cands:
        if forced is not None and option != forced:
            continue
        ra = [r for r in rows_a if r["id"] in ids_a]
        rb = [r for r in rows_b if r["id"] in ids_b]
        err = candidate_error(conn, person_a, person_b, ra, rb, people_names, lenient)
        if err:
            results.append({"ok": False, "option": option, "note": note, "error": err})
            continue
        dates = [r["date"] for r in ra + rb]
        run = max(
            max_work_run(conn, person_a, dates, swap_mods(ra, rb)),
            max_work_run(conn, person_b, dates, swap_mods(rb, ra)),
        )
        sim_state, _ = apply_exchange_in_memory(conn, person_a, person_b, ra, rb, lenient)
        warn_24 = any(
            "noche" in groups and "mañana" in groups
            for pid in sim_state
            for groups in sim_state[pid].values()
        )
        results.append(
            {
                "ok": True,
                "option": option,
                "note": note,
                "ids_a": ids_a,
                "ids_b": ids_b,
                "max_run": run,
                "hours_a": hours_a,
                "hours_b": hours_b,
                "warn_24": warn_24,
            }
        )
    good = [r for r in results if r["ok"]]
    if forced is not None:
        if not good:
            detail = results[0]["error"] if results else "Opción no válida"
            return {"ok": False, "error": detail}
        return {"ok": True, "candidates": good, "resolved": good[0]}
    if not good:
        details = " | ".join(f"Opción {r['note'] or 'única'}: {r['error']}" for r in results)
        return {"ok": False, "error": f"Ninguna opción es válida. {details}"}
    good.sort(key=lambda c: c["max_run"])
    if len(good) == 1:
        return {"ok": True, "candidates": good, "resolved": good[0]}
    return {"ok": True, "candidates": good, "resolved": None, "ambiguous": True}
