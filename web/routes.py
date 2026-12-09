import calendar
import csv
import io
import json
import os
import re
import shutil
import sqlite3
import tempfile
from collections import defaultdict
from datetime import date, datetime, timedelta

from flask import Blueprint, Response, jsonify, request, send_file

import finance
import plan_crypto
from database import DB_PATH, DEFAULT_SETTINGS, PEOPLE_SQL, get_db, init_db, read_bot_token, save_user, sync_users, write_bot_token
from exchange import (
    away_days,
    fetch_swap_rows,
    off_day_entries,
    row_hours,
    validate_exchange,
)

api = Blueprint("api", __name__)

ALLOWED_SETTINGS = {
    "theme",
    "first_day",
    "show_week_of_month",
    "show_week_hours",
    "highlight_weekends",
    "weekly_hours_target",
    "weekend_border_color",
    "weekend_letter_color",
    "pay_day",
    "meeting_day",
    "export_tasks",
    "show_adjacent_days",
    "mt_ask",
    "swap_overlay_letters",
    "swap_highlight_cells",
    "telegram_bot_token",
    "utc_clock",
    "utc_offset",
    "stats_v2",
    "finance_enabled",
    "finance",
    "asuetos_nacionales",
    "interinatos_beta",
    "interinatos",
    "interinos_internos",
}

TASK_GROUPS = {
    # CAP = capacitación: de día, no obligatoria y la pueden tener varias personas
    "mañana": ["A", "B", "E", "F", "G", "H", "MT", "PR", "FG", "CE", "HD", "CD", "CAP"],
    "tarde": ["REL"],
    "noche": ["I", "J", "K"],
}
GROUP_NAMES = {"mañana": "Día (Mañana)", "tarde": "Tarde", "noche": "Noche"}


def in_swap(conn, person_id, date):
    """¿Ese día de esa persona entra en algún cambio (pendiente o aplicado)?"""
    for sw in conn.execute(
        "SELECT ids_a, ids_b, targets, prev FROM swaps WHERE person_a = ? OR person_b = ?", (person_id, person_id)
    ):
        for key in ("targets", "prev"):
            if any(t.get("date") == date for t in json.loads(sw[key] or "[]")):
                return True
        ids = json.loads(sw["ids_a"] or "[]") + json.loads(sw["ids_b"] or "[]")
        if ids:
            marks = ",".join("?" * len(ids))
            # sin mirar de quién es la fila: al aplicar el cambio el turno que se dio pasa a la otra
            # persona, así que el día de quien lo dio solo se reconoce por la fecha
            row = conn.execute(
                f"SELECT 1 FROM assignments WHERE id IN ({marks}) AND date = ?", (*ids, date)
            ).fetchone()
            if row:
                return True
    return False


def task_group(task):
    for group, codes in TASK_GROUPS.items():
        if task.upper() in codes:
            return group
    return None

PERSON_COLORS = [
    "#4da3ff",
    "#f472b6",
    "#34d399",
    "#fbbf24",
    "#a78bfa",
    "#f87171",
    "#2dd4bf",
    "#fb923c",
]


def night_day_conflict(conn, person_id, date, shift_group):
    if shift_group not in ("mañana", "noche"):
        return None
    day = datetime.strptime(date, "%Y-%m-%d")
    if shift_group == "mañana":
        prev = (day - timedelta(days=1)).strftime("%Y-%m-%d")
        if conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'noche' "
            "AND NOT EXISTS (SELECT 1 FROM assignments a2 JOIN shifts s2 ON s2.id = a2.shift_id "
            "WHERE a2.person_id = a.person_id AND a2.date = a.date AND s2.shift_group = 'incapacidad')",
            (person_id, prev),
        ).fetchone():
            return "No se puede colocar: el día anterior hubo Noche (sumaría 24h)"
    else:
        nxt = (day + timedelta(days=1)).strftime("%Y-%m-%d")
        if conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'mañana' "
            "AND NOT EXISTS (SELECT 1 FROM assignments a2 JOIN shifts s2 ON s2.id = a2.shift_id "
            "WHERE a2.person_id = a.person_id AND a2.date = a.date AND s2.shift_group = 'incapacidad')",
            (person_id, nxt),
        ).fetchone():
            return "No se puede colocar: al día siguiente hay Mañana (sumaría 24h)"
    return None


COLOR_RE = re.compile(r"^#[0-9a-fA-F]{3,8}$")


def safe_color(value, default):
    """Solo colores #rgb/#rrggbb(aa): el color se pinta dentro de style="…" y no debe llevar otra cosa."""
    value = str(value or "").strip()
    return value if COLOR_RE.match(value) else default


def set_setting(conn, key, value):
    """Guarda una opción. Sin «INSERT … ON CONFLICT DO UPDATE»: ese ON CONFLICT anula el «OR REPLACE» de los
    triggers de sincronización (stamps) y la segunda vez que cambiaba una opción daba UNIQUE constraint failed."""
    if key.endswith("_color"):
        value = safe_color(value, DEFAULT_SETTINGS.get(key, "#888888"))
    if not conn.execute("UPDATE settings SET value = ? WHERE key = ?", (str(value), key)).rowcount:
        conn.execute("INSERT INTO settings (key, value) VALUES (?, ?)", (key, str(value)))


def shift_minutes(conn, shift_id):
    """Minutos de trabajo de un turno (0 si es libre, descanso, asueto, NT…)."""
    s = conn.execute(
        "SELECT start_time, end_time, is_off, shift_group FROM shifts WHERE id = ?", (shift_id,)
    ).fetchone()
    if not s or s["is_off"] or s["shift_group"] in ("asueto", "incapacidad", "permiso", "notrabajado", "promocion"):
        return 0
    return row_hours({"custom_start": None, "custom_end": None, "start_time": s["start_time"], "end_time": s["end_time"]})


def month_bounds(year, month):
    start = f"{year:04d}-{month:02d}-01"
    if month == 12:
        end = f"{year + 1:04d}-01-01"
    else:
        end = f"{year:04d}-{month + 1:02d}-01"
    return start, end


def resolve_swap_details(conn, swap_row):
    details = {"a": [], "b": []}
    for key, ids_field in (("a", "ids_a"), ("b", "ids_b")):
        ids = json.loads(swap_row[ids_field] or "[]")
        if not ids:
            continue
        marks = ",".join("?" * len(ids))
        rows = conn.execute(
            f"SELECT a.id, a.date, a.shift_id, s.name AS shift_name, s.abbr, s.color, "
            f"s.shift_group, s.is_off FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            f"WHERE a.id IN ({marks}) ORDER BY a.date",
            ids,
        ).fetchall()
        details[key] = [dict(row) for row in rows]
    return details


def dump_state(conn, year=None, month=None, all_swaps=False):
    settings = {row["key"]: row["value"] for row in conn.execute("SELECT * FROM settings")}
    # el token del bot vive aparte (data/bot_token.txt) y nunca sale de la PC
    settings.pop("telegram_bot_token", None)
    settings["telegram_bot_set"] = "1" if read_bot_token() else "0"
    shifts = [dict(row) for row in conn.execute("SELECT * FROM shifts ORDER BY sort_order, id")]
    people = [dict(row) for row in conn.execute(PEOPLE_SQL)]
    if year and month:
        start, end = month_bounds(year, month)
        rows = conn.execute(
            "SELECT * FROM assignments WHERE date >= ? AND date < ? ORDER BY date", (start, end)
        )
    else:
        rows = conn.execute("SELECT * FROM assignments ORDER BY date")
    assignments = [dict(row) for row in rows]
    swaps = []
    for row in conn.execute("SELECT * FROM swaps ORDER BY id DESC"):
        swap = dict(row)
        swap["ids_a"] = json.loads(swap["ids_a"] or "[]")
        swap["ids_b"] = json.loads(swap["ids_b"] or "[]")
        swap["targets"] = json.loads(swap.get("targets") or "[]")
        for t in swap["targets"]:
            srow = conn.execute("SELECT name, abbr, color, shift_group FROM shifts WHERE id = ?", (t.get("shift_id"),)).fetchone()
            if srow:
                t["shift_name"] = srow["name"]
                t["abbr"] = srow["abbr"]
                t["color"] = srow["color"]
                t["shift_group"] = srow["shift_group"]
        swap["prev"] = json.loads(swap.get("prev") or "[]")
        for t in swap["prev"]:
            srow = conn.execute("SELECT name, abbr, color, shift_group FROM shifts WHERE id = ?", (t.get("shift_id"),)).fetchone()
            if srow:
                t["shift_name"] = srow["name"]
                t["abbr"] = srow["abbr"]
                t["color"] = srow["color"]
                t["shift_group"] = srow["shift_group"]
        swap["details"] = resolve_swap_details(conn, row)
        dates = [x["date"] for x in swap["details"]["a"] + swap["details"]["b"]]
        dates += [t.get("date") for t in swap["targets"] if t.get("date")]
        dates += [t.get("date") for t in swap["prev"] if t.get("date")]
        in_month = False
        if year and month and dates:
            start, end = month_bounds(year, month)
            in_month = any(start <= d < end for d in dates)
        if all_swaps or row["status"] == "pendiente" or in_month:
            swaps.append(swap)
    if year and month:
        start, end = month_bounds(year, month)
        mc_rows = conn.execute(
            "SELECT * FROM manual_changes WHERE date >= ? AND date < ? ORDER BY date", (start, end)
        ).fetchall()
    else:
        mc_rows = conn.execute("SELECT * FROM manual_changes ORDER BY date").fetchall()
    # el saldo de horas va completo: es poco y el calendario muestra lo acumulado hasta el mes que se ve
    balance = [dict(row) for row in conn.execute("SELECT * FROM balance ORDER BY date, id")]
    return {
        "settings": settings,
        "shifts": shifts,
        "people": people,
        "assignments": assignments,
        "swaps": swaps,
        "manual_changes": [dict(row) for row in mc_rows],
        "balance": balance,
    }


@api.get("/api/state")
def state():
    year = request.args.get("year", type=int)
    month = request.args.get("month", type=int)
    conn = get_db()
    try:
        if year:
            # el año entero, no solo el mes que se mira: así los nacionales están en todos los años
            ensure_national_asuetos(conn, year)
        data = dump_state(conn, year, month)
        if year and month and request.args.get("adjacent") == "1":
            # La app móvil pinta los días visibles del mes anterior/siguiente (hasta 7 de cada lado).
            start, end = month_bounds(year, month)
            lo = (date.fromisoformat(start) - timedelta(days=7)).isoformat()
            hi = (date.fromisoformat(end) + timedelta(days=7)).isoformat()
            data["assignments"] += [
                dict(row)
                for row in conn.execute(
                    "SELECT * FROM assignments WHERE (date >= ? AND date < ?) OR (date >= ? AND date < ?) ORDER BY date",
                    (lo, start, end, hi),
                )
            ]
        resp = jsonify(data)
    finally:
        conn.close()
    # ETag: la web y la app Android sondean cada pocos segundos; si nada cambió responde 304 sin cuerpo.
    resp.add_etag()
    resp.headers["Cache-Control"] = "no-cache"
    return resp.make_conditional(request)


@api.get("/api/stats")
def stats_all():
    conn = get_db()
    try:
        return jsonify(
            {
                "shifts": [dict(row) for row in conn.execute("SELECT * FROM shifts ORDER BY sort_order, id")],
                "people": [dict(row) for row in conn.execute(PEOPLE_SQL)],
                "assignments": [dict(row) for row in conn.execute("SELECT * FROM assignments ORDER BY date")],
            }
        )
    finally:
        conn.close()


@api.post("/api/settings")
def update_settings():
    data = request.get_json(silent=True) or {}
    conn = get_db()
    try:
        for key, value in data.items():
            if key not in ALLOWED_SETTINGS and not re.match(r"^(pay_day|meeting_day)_\d{4}-\d{2}$", key):
                continue
            if key == "telegram_bot_token":
                value = str(value or "").strip()
                if not value:
                    continue  # vacío = no cambiarlo (la web ya no recibe el token guardado)
                write_bot_token("" if value == "-" else value)  # «-» lo quita y apaga el bot
                continue
            set_setting(conn, key, value)

        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


def shift_payload(data):
    return {
        "name": str(data.get("name", "")).strip(),
        "abbr": str(data.get("abbr", "")).strip()[:2],
        "color": safe_color(data.get("color"), "#888888"),
        "start_time": data.get("start_time") or None,
        "end_time": data.get("end_time") or None,
        "is_off": 1 if data.get("is_off") else 0,
    }


@api.post("/api/shifts")
def create_shift():
    data = request.get_json(silent=True) or {}
    payload = shift_payload(data)
    if not payload["name"]:
        return jsonify({"error": "El nombre es obligatorio"}), 400
    conn = get_db()
    try:
        order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
        cur = conn.execute(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off) "
            "VALUES (?, ?, ?, ?, ?, ?, ?)",
            (payload["name"], payload["abbr"] or payload["name"][0].upper(), payload["color"],
             payload["start_time"], payload["end_time"], order, payload["is_off"]),
        )
        conn.commit()
        return jsonify(dump_state(conn)), 201
    finally:
        conn.close()


@api.put("/api/shifts/<int:shift_id>")
def update_shift(shift_id):
    data = request.get_json(silent=True) or {}
    payload = shift_payload(data)
    if not payload["name"]:
        return jsonify({"error": "El nombre es obligatorio"}), 400
    conn = get_db()
    try:
        row = conn.execute("SELECT * FROM shifts WHERE id = ?", (shift_id,)).fetchone()
        if not row:
            return jsonify({"error": "Turno no encontrado"}), 404
        # Solo se cambia el nombre: letra, color, horario y tipo se quedan, y todas sus asignaciones
        # siguen siendo el mismo turno (mismo id).
        conn.execute("UPDATE shifts SET name = ? WHERE id = ?", (payload["name"], shift_id))
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.delete("/api/shifts/<int:shift_id>")
def delete_shift(shift_id):
    # Borrar un turno borraría todos sus días de todas las personas: no se permite, solo renombrarlo.
    return jsonify({"error": "Los turnos no se pueden borrar: solo se puede cambiar su nombre"}), 400


def free_person_color(conn):
    """Color para alguien nuevo cuando no viene ninguno: el primero de la paleta que no tenga nadie."""
    usados = {str(row["color"] or "").lower() for row in conn.execute("SELECT color FROM people")}
    libre = next((c for c in PERSON_COLORS if c.lower() not in usados), None)
    return libre or PERSON_COLORS[len(usados) % len(PERSON_COLORS)]


def person_payload(data):
    return {
        "name": str(data.get("name", "")).strip(),
        "color": safe_color(data.get("color"), ""),
        "is_primary": 1 if data.get("is_primary") else 0,
        "emoji": str(data.get("emoji", "")).strip()[:8],
        "nick": str(data.get("nick", "")).strip()[:24],
    }


@api.post("/api/people")
def create_person():
    data = request.get_json(silent=True) or {}
    payload = person_payload(data)
    if not payload["name"]:
        return jsonify({"error": "El nombre es obligatorio"}), 400
    conn = get_db()
    try:
        if not payload["color"]:
            payload["color"] = free_person_color(conn)
        if payload["is_primary"]:
            conn.execute("UPDATE people SET is_primary = 0")
        cur = conn.execute(
            "INSERT INTO people (name, color, is_primary, emoji, nick) VALUES (?, ?, ?, ?, ?)",
            (payload["name"], payload["color"], payload["is_primary"], payload["emoji"], payload["nick"]),
        )
        save_user(conn, cur.lastrowid, data)
        asueto_shift = conn.execute(
            "SELECT id FROM shifts WHERE shift_group = 'asueto' LIMIT 1"
        ).fetchone()
        if asueto_shift:
            dates = conn.execute(
                "SELECT DISTINCT date FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                "WHERE s.shift_group = 'asueto'"
            ).fetchall()
            for d in dates:
                conn.execute(
                    "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                    (cur.lastrowid, d["date"], asueto_shift["id"]),
                )
        conn.commit()
        return jsonify(dump_state(conn)), 201
    finally:
        conn.close()


@api.post("/api/people/<int:person_id>/pin")
def toggle_pin(person_id):
    conn = get_db()
    try:
        row = conn.execute("SELECT pinned FROM people WHERE id = ?", (person_id,)).fetchone()
        if not row:
            return jsonify({"error": "Persona no encontrada"}), 404
        if row["pinned"]:
            conn.execute("UPDATE people SET pinned = 0, pin_order = 0 WHERE id = ?", (person_id,))
        else:
            nxt = conn.execute(
                "SELECT COALESCE(MAX(pin_order), 0) + 1 AS n FROM people WHERE pinned = 1"
            ).fetchone()["n"]
            conn.execute("UPDATE people SET pinned = 1, pin_order = ? WHERE id = ?", (nxt, person_id))
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.post("/api/people/reorder")
def reorder_people():
    data = request.get_json(silent=True) or {}
    ids = data.get("ids") or []
    conn = get_db()
    try:
        for index, pid in enumerate(ids):
            conn.execute(
                "UPDATE people SET pin_order = ? WHERE id = ? AND pinned = 1",
                (index + 1, pid),
            )
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.put("/api/people/<int:person_id>")
def update_person(person_id):
    data = request.get_json(silent=True) or {}
    payload = person_payload(data)
    if not payload["name"]:
        return jsonify({"error": "El nombre es obligatorio"}), 400
    conn = get_db()
    try:
        row = conn.execute("SELECT * FROM people WHERE id = ?", (person_id,)).fetchone()
        if not row:
            return jsonify({"error": "Persona no encontrada"}), 404
        if not payload["color"]:
            payload["color"] = row["color"]  # sin color en la peticion se queda el que ya tenia
        if payload["is_primary"]:
            conn.execute("UPDATE people SET is_primary = 0")
        conn.execute(
            "UPDATE people SET name = ?, color = ?, is_primary = ?, emoji = ?, nick = ? WHERE id = ?",
            (payload["name"], payload["color"], payload["is_primary"], payload["emoji"], payload["nick"], person_id),
        )
        save_user(conn, person_id, data)
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.delete("/api/people/<int:person_id>")
def delete_person(person_id):
    conn = get_db()
    try:
        # sus cambios de turno se conservan (son también de la otra persona): queda su nombre en el cambio
        row = conn.execute("SELECT name FROM people WHERE id = ?", (person_id,)).fetchone()
        if row:
            conn.execute("UPDATE swaps SET name_a = ? WHERE person_a = ?", (row["name"], person_id))
            conn.execute("UPDATE swaps SET name_b = ? WHERE person_b = ?", (row["name"], person_id))
        conn.execute("DELETE FROM people WHERE id = ?", (person_id,))
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.post("/api/assignments")
def create_assignment():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    date = data.get("date")
    shift_id = data.get("shift_id")
    if not person_id or not date or not shift_id:
        return jsonify({"error": "person_id, date y shift_id son obligatorios"}), 400
    conn = get_db()
    try:
        if not conn.execute("SELECT 1 FROM people WHERE id = ?", (person_id,)).fetchone():
            return jsonify({"error": "Persona no encontrada"}), 404
        if not conn.execute("SELECT 1 FROM shifts WHERE id = ?", (shift_id,)).fetchone():
            return jsonify({"error": "Turno no encontrado"}), 404
        shift = conn.execute("SELECT * FROM shifts WHERE id = ?", (shift_id,)).fetchone()
        conflict = night_day_conflict(conn, person_id, date, shift["shift_group"])
        if conflict:
            return jsonify({"error": conflict}), 400
        # mismas reglas que al pintar: sin repetir el turno, máximo 2 turnos y sin Tarde + Noche
        same_day = conn.execute(
            "SELECT a.shift_id, s.shift_group, s.is_off FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ?", (person_id, date)).fetchall()
        if any(r["shift_id"] == shift_id for r in same_day):
            return jsonify({"error": "Ya tiene ese turno ese día"}), 400
        if not shift["is_off"] and shift["shift_group"] not in ("asueto", "incapacidad", "permiso"):
            work = [r for r in same_day if not r["is_off"] and r["shift_group"] not in ("asueto", "incapacidad", "permiso")]
            if len(work) >= 2:
                return jsonify({"error": "Máximo 2 turnos por día"}), 400
            if work and {work[0]["shift_group"], shift["shift_group"]} == {"tarde", "noche"}:
                return jsonify({"error": "Tarde y Noche no se pueden combinar"}), 400
        cur = conn.execute(
            "INSERT INTO assignments (person_id, date, shift_id, task, custom_start, custom_end) "
            "VALUES (?, ?, ?, ?, ?, ?)",
            (person_id, date, shift_id, str(data.get("task", "")).strip(),
             data.get("custom_start") or None, data.get("custom_end") or None),
        )
        if shift["shift_group"] in ("mañana", "tarde", "noche"):
            conn.execute(
                "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'descanso')",
                (person_id, date),
            )
        descanso_after_night(conn, person_id, date, shift["shift_group"])
        conn.commit()
        row = conn.execute("SELECT * FROM assignments WHERE id = ?", (cur.lastrowid,)).fetchone()
        return jsonify(dict(row)), 201
    finally:
        conn.close()


ASUETO_NACIONAL = "NAC"
ASUETO_INSTITUCIONAL = "INST"


def national_days(conn):
    """Días «MM-DD» marcados como asueto nacional: se repiten todos los años."""
    raw = conn.execute("SELECT value FROM settings WHERE key = 'asuetos_nacionales'").fetchone()
    try:
        days = json.loads(raw["value"]) if raw and raw["value"] else []
    except ValueError:
        return []
    return sorted({d for d in days if isinstance(d, str) and re.fullmatch(r"\d{2}-\d{2}", d)})


def set_national_day(conn, date, add):
    days = set(national_days(conn))
    key = date[5:]
    if add:
        days.add(key)
    else:
        days.discard(key)
    set_setting(conn, "asuetos_nacionales", json.dumps(sorted(days)))


def ensure_national_asuetos(conn, year, month=None):
    """Pone los asuetos nacionales que falten en ese año (o solo en ese mes, si se pide).

    El nacional vale para todos los años: al abrir un año cualquiera, los suyos ya están puestos.
    """
    days = [d for d in national_days(conn) if month is None or int(d[:2]) == month]
    if not days:
        return
    changed = False
    for day in days:
        try:
            target = f"{year:04d}-{day}"
            datetime.strptime(target, "%Y-%m-%d")
        except ValueError:
            continue  # 02-29 en un año normal
        if conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.date = ? AND s.shift_group = 'asueto' LIMIT 1",
            (target,),
        ).fetchone():
            continue
        apply_asueto_global(conn, target, ASUETO_NACIONAL)
        changed = True
    if changed:
        conn.commit()


def apply_asueto_global(conn, date, kind=ASUETO_INSTITUCIONAL):
    """Pone el asueto a todo el equipo. kind: NAC (se repite cada año) o INST (solo ese año)."""
    asueto_shift = conn.execute(
        "SELECT id FROM shifts WHERE shift_group = 'asueto' LIMIT 1"
    ).fetchone()
    if not asueto_shift:
        return
    kind = ASUETO_NACIONAL if str(kind).upper() == ASUETO_NACIONAL else ASUETO_INSTITUCIONAL
    set_national_day(conn, date, kind == ASUETO_NACIONAL)
    people = conn.execute("SELECT id FROM people").fetchall()
    for p in people:
        has = conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'asueto'",
            (p["id"], date),
        ).fetchone()
        if has:
            continue
        conn.execute(
            "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
            (p["id"], date, asueto_shift["id"], kind),
        )


def remove_asueto_global(conn, date):
    set_national_day(conn, date, False)
    conn.execute(
        "DELETE FROM assignments WHERE date = ? AND shift_id IN "
        "(SELECT id FROM shifts WHERE shift_group = 'asueto')",
        (date,),
    )


@api.post("/api/asuetos/ensure")
def ensure_asuetos():
    """Pone los asuetos nacionales que falten en un año (lo pide el móvil al abrir ese año)."""
    data = request.get_json(silent=True) or {}
    year = data.get("year")
    try:
        year = int(year)
    except (TypeError, ValueError):
        return jsonify({"error": "Año no válido"}), 400
    if not 1900 <= year <= 2999:
        return jsonify({"error": "Año no válido"}), 400
    conn = get_db()
    try:
        ensure_national_asuetos(conn, year)
        return jsonify({"ok": True})
    finally:
        conn.close()


@api.post("/api/assignments/set")
def set_assignment():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    date = data.get("date")
    shift_id = data.get("shift_id")
    if not person_id or not date:
        return jsonify({"error": "person_id y date son obligatorios"}), 400
    conn = get_db()
    try:
        if shift_id is None:
            had_night = conn.execute(
                "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'noche' LIMIT 1",
                (person_id, date),
            ).fetchone()
            conn.execute("DELETE FROM assignments WHERE person_id = ? AND date = ?", (person_id, date))
            if had_night:
                drop_descanso_after_night(conn, person_id, date)
            conn.commit()
            return jsonify(dump_state(conn))
        shift = conn.execute("SELECT * FROM shifts WHERE id = ?", (shift_id,)).fetchone()
        if not shift:
            return jsonify({"error": "Turno no encontrado"}), 404
        existing = conn.execute(
            "SELECT a.id AS aid, a.shift_id, s.is_off, s.shift_group "
            "FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ?",
            (person_id, date),
        ).fetchall()
        if shift["shift_group"] in ("asueto", "incapacidad", "permiso"):
            marker_rows = [a for a in existing if a["shift_group"] == shift["shift_group"]]
            if marker_rows:
                if shift["shift_group"] == "asueto":
                    remove_asueto_global(conn, date)
                else:
                    conn.execute("DELETE FROM assignments WHERE id = ?", (marker_rows[0]["aid"],))
                conn.commit()
                return jsonify(dump_state(conn))
            if shift["shift_group"] == "asueto":
                apply_asueto_global(conn, date, data.get("kind"))
            else:
                conn.execute(
                    "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                    (person_id, date, shift_id),
                )
            conn.commit()
            return jsonify(dump_state(conn))
        existing = [a for a in existing if a["shift_group"] not in ("asueto", "incapacidad", "permiso")]
        same = [a for a in existing if a["shift_id"] == shift_id]
        if same:
            conn.execute("DELETE FROM assignments WHERE id = ?", (same[0]["aid"],))
            if shift["shift_group"] == "noche":
                drop_descanso_after_night(conn, person_id, date)
            conn.commit()
            return jsonify(dump_state(conn))
        if shift["is_off"]:
            if shift["shift_group"] not in ("vacacion", "notrabajado", "permiso", "promocion") and check_off_run_set(conn, person_id, date, shift["shift_group"]):
                return jsonify({"error": "No puede haber 5 libres seguidos (incluye descanso)"}), 400
            had_night = any(a["shift_group"] == "noche" for a in existing)
            conn.execute(
                "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                "AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group = 'asueto')",
                (person_id, date),
            )
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                (person_id, date, shift_id),
            )
            if had_night:
                drop_descanso_after_night(conn, person_id, date)
            conn.commit()
            return jsonify(dump_state(conn))
        others = [a for a in existing if not a["is_off"]]
        if len(others) >= 2:
            return jsonify({"error": "Máximo 2 turnos por día"}), 400
        if others:
            groups = {others[0]["shift_group"], shift["shift_group"]}
            if {"tarde", "noche"}.issubset(groups):
                return jsonify({"error": "Tarde y Noche no se pueden combinar"}), 400
        conflict = night_day_conflict(conn, person_id, date, shift["shift_group"])
        if conflict:
            return jsonify({"error": conflict}), 400
        conn.execute(
            "DELETE FROM assignments WHERE person_id = ? AND date = ? "
            "AND shift_id IN (SELECT id FROM shifts WHERE is_off = 1 "
            "AND shift_group NOT IN ('asueto', 'incapacidad'))",
            (person_id, date),
        )
        conn.execute(
            "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
            (person_id, date, shift_id, "REL" if shift["shift_group"] == "tarde" else ""),
        )
        descanso_after_night(conn, person_id, date, shift["shift_group"])
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.post("/api/assignments/sequence")
def set_sequence():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    start_date = data.get("start_date")
    tokens = data.get("tokens") or []
    if not person_id or not start_date:
        return jsonify({"error": "person_id y start_date son obligatorios"}), 400
    conn = get_db()
    try:
        shifts_by_abbr = {
            row["abbr"].upper(): row["id"]
            for row in conn.execute("SELECT id, abbr FROM shifts WHERE abbr IS NOT NULL AND abbr != ''")
        }
        descanso_id = get_or_create_descanso(conn)
        year, month, day = (int(part) for part in start_date.split("-"))
        last_day = calendar.monthrange(year, month)[1]
        applied = 0
        cleared = 0
        cursor = day
        prev_group = None

        def place(target, shift_id, shift_group, is_off):
            conn.execute(
                "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                "AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group IN ('asueto', 'incapacidad', 'permiso'))",
                (person_id, target),
            )
            if is_off and check_off_run_set(conn, person_id, target, shift_group or ""):
                return f"{target}: no puede haber 5 libres seguidos"
            conflict = night_day_conflict(conn, person_id, target, shift_group or "")
            if conflict:
                return f"{target}: {conflict}"
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
                (person_id, target, shift_id, "REL" if shift_group == "tarde" else ""),
            )
            return None

        for token in tokens:
            token = token.strip().upper()
            if not token:
                continue
            if cursor > last_day:
                break
            group = None
            shift_row = None
            if token in shifts_by_abbr:
                shift_row = conn.execute(
                    "SELECT shift_group, is_off FROM shifts WHERE id = ?", (shifts_by_abbr[token],)
                ).fetchone()
                group = shift_row["shift_group"]
            if prev_group == "noche" and group != "descanso":
                if cursor > last_day:
                    break
                d_target = f"{year:04d}-{month:02d}-{cursor:02d}"
                err = place(d_target, descanso_id, "descanso", 1)
                if err:
                    conn.rollback()
                    return jsonify({"error": err}), 400
                applied += 1
                cursor += 1
            if cursor > last_day:
                break
            target = f"{year:04d}-{month:02d}-{cursor:02d}"
            if token in shifts_by_abbr:
                if group == "asueto":
                    apply_asueto_global(conn, target)
                    applied += 1
                    cursor += 1
                    prev_group = None
                    continue
                err = place(target, shifts_by_abbr[token], group, shift_row["is_off"])
                if err:
                    conn.rollback()
                    return jsonify({"error": err}), 400
                applied += 1
                prev_group = group
            else:
                conn.execute(
                    "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                    "AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group IN ('asueto', 'incapacidad', 'permiso'))",
                    (person_id, target),
                )
                cleared += 1
                prev_group = None
            cursor += 1
        if prev_group == "noche":  # las Noches intermedias ya reciben su Descanso arriba
            descanso_after_night(conn, person_id, f"{year:04d}-{month:02d}-{cursor - 1:02d}", "noche")
        conn.commit()
        return jsonify({"applied": applied, "cleared": cleared, **dump_state(conn)})
    finally:
        conn.close()


@api.post("/api/assignments/task_sequence")
def set_task_sequence():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    start_date = data.get("start_date")
    tokens = data.get("tokens") or []
    if not person_id or not start_date:
        return jsonify({"error": "person_id y start_date son obligatorios"}), 400
    conn = get_db()
    try:
        year, month, day = (int(part) for part in start_date.split("-"))
        last_day = calendar.monthrange(year, month)[1]
        applied = 0
        di = 0
        for token in tokens:
            token = str(token).strip().upper()
            if not token:
                continue
            group = task_group(token)
            if not group:
                return jsonify({"error": f"Asignación desconocida: {token}"}), 400
            while day + di <= last_day:
                target = f"{year:04d}-{month:02d}-{day + di:02d}"
                di += 1
                rows = conn.execute(
                    "SELECT a.id, s.shift_group, s.is_off FROM assignments a "
                    "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date = ?",
                    (person_id, target),
                ).fetchall()
                work = [r for r in rows if not r["is_off"] and r["shift_group"] not in ("asueto", "incapacidad", "permiso")]
                if not work:
                    continue
                match = [r for r in work if r["shift_group"] == group]
                if not match:
                    others = ", ".join(
                        {GROUP_NAMES.get(r["shift_group"], r["shift_group"] or "otro") for r in work}
                    )
                    return jsonify(
                        {"error": f"{token} ({target}): la asignación es de {GROUP_NAMES[group]}, pero ese día es {others}"}
                    ), 400
                applied_token = fg_on_weekend_or_asueto(conn, person_id, target, token)
                conn.execute("UPDATE assignments SET task = ? WHERE id = ?", (applied_token, match[0]["id"]))
                applied += 1
                break
            else:
                return jsonify({"error": f"{token}: no hay más turnos que rellenar este mes"}), 400
        conn.commit()
        return jsonify({"applied": applied, **dump_state(conn)})
    finally:
        conn.close()


@api.post("/api/assignments/clear")
def clear_month():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    year = data.get("year")
    month = data.get("month")
    if not person_id or not year or not month:
        return jsonify({"error": "person_id, year y month son obligatorios"}), 400
    conn = get_db()
    try:
        start, end = month_bounds(year, month)
        conn.execute(
            "DELETE FROM assignments WHERE person_id = ? AND date >= ? AND date < ? "
            "AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group = 'asueto')",
            (person_id, start, end),
        )
        conn.commit()
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


def person_name(conn, person_id):
    row = conn.execute("SELECT name FROM people WHERE id = ?", (person_id,)).fetchone()
    return row["name"] if row else f"#{person_id}"


def ensure_descanso_day(conn, person_id, date_str, descanso_id):
    """Garantiza Descanso el día siguiente a una Noche si no hay turno de trabajo."""
    has_work = conn.execute(
        "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
        "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group NOT IN ('asueto', 'incapacidad')",
        (person_id, date_str),
    ).fetchone()
    if has_work:
        return
    row_off = conn.execute(
        "SELECT a.id FROM assignments a JOIN shifts s ON s.id = a.shift_id "
        "WHERE a.person_id = ? AND a.date = ? AND s.shift_group IN ('libre', 'descanso') LIMIT 1",
        (person_id, date_str),
    ).fetchone()
    if row_off:
        conn.execute("UPDATE assignments SET shift_id = ? WHERE id = ?", (descanso_id, row_off["id"]))
        return
    has_any = conn.execute(
        "SELECT 1 FROM assignments WHERE person_id = ? AND date = ? LIMIT 1", (person_id, date_str)
    ).fetchone()
    if not has_any:
        conn.execute(
            "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
            (person_id, date_str, descanso_id),
        )


def descanso_on_asueto(conn, person_id, date_str, descanso_id):
    """Si el día solo tiene Asueto, añade Descanso junto a él."""
    groups = {
        row["shift_group"]
        for row in conn.execute(
            "SELECT s.shift_group FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ?",
            (person_id, date_str),
        )
    }
    if groups == {"asueto"}:
        conn.execute(
            "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
            (person_id, date_str, descanso_id),
        )


WORK_GROUPS = ("mañana", "tarde", "noche")


def extend_marker_run(conn, person_id, start, end, group):
    """Extiende No trabajado / Permiso sobre libres y días vacíos, día a día desde cada marca.

    Se detiene al encontrar otra marca del mismo tipo —que cierra la racha y por eso no abre otra—
    o un turno de Mañana, Tarde o Noche. Los asuetos se conservan y la marca va encima."""
    shift = conn.execute("SELECT id FROM shifts WHERE shift_group = ? LIMIT 1", (group,)).fetchone()
    if not shift:
        return
    marks = [
        r["date"]
        for r in conn.execute(
            "SELECT DISTINCT date FROM assignments WHERE person_id = ? AND date >= ? AND date < ? AND shift_id = ? ORDER BY date",
            (person_id, start, end, shift["id"]),
        )
    ]
    closing = set()
    for mark in marks:
        if mark in closing:
            continue  # esta marca cerró la racha anterior: no empieza otra
        cur = datetime.strptime(mark, "%Y-%m-%d") + timedelta(days=1)
        while cur.strftime("%Y-%m-%d") < end:
            ds = cur.strftime("%Y-%m-%d")
            other = conn.execute(
                "SELECT a.id, s.shift_group FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                "WHERE a.person_id = ? AND a.date = ?",
                (person_id, ds),
            ).fetchall()
            if any(o["shift_group"] == group for o in other):
                closing.add(ds)
                break
            if any(o["shift_group"] in WORK_GROUPS for o in other):
                break
            if any(o["shift_group"] not in ("libre", "asueto") for o in other):
                cur += timedelta(days=1)
                continue
            libre = next((o for o in other if o["shift_group"] == "libre"), None)
            if libre:
                conn.execute("UPDATE assignments SET shift_id = ? WHERE id = ?", (shift["id"], libre["id"]))
            else:
                conn.execute(
                    "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                    (person_id, ds, shift["id"]),
                )
            cur += timedelta(days=1)


def fg_on_weekend_or_asueto(conn, person_id, date, task):
    """F y G se guardan como FG en fines de semana y asuetos: ese día cubre las dos."""
    if task not in ("F", "G"):
        return task
    try:
        if datetime.strptime(date, "%Y-%m-%d").weekday() in (5, 6):
            return "FG"
    except ValueError:
        return task
    asueto = conn.execute(
        "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
        "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'asueto' LIMIT 1",
        (person_id, date),
    ).fetchone()
    return "FG" if asueto else task


def drop_descanso_after_night(conn, person_id, date_str):
    """Al quitar una Noche, quita también el Descanso que se puso solo al día siguiente.

    Solo si ya no queda ninguna Noche ese día y el Descanso está solo (si hay algo más, se respeta)."""
    if conn.execute(
        "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
        "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'noche' LIMIT 1",
        (person_id, date_str),
    ).fetchone():
        return
    nxt = (datetime.strptime(date_str, "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
    rows = conn.execute(
        "SELECT a.id, s.shift_group FROM assignments a JOIN shifts s ON s.id = a.shift_id "
        "WHERE a.person_id = ? AND a.date = ?",
        (person_id, nxt),
    ).fetchall()
    descanso = [r["id"] for r in rows if r["shift_group"] == "descanso"]
    if descanso and len(rows) == len(descanso):
        conn.execute("DELETE FROM assignments WHERE id IN (%s)" % ",".join("?" * len(descanso)), descanso)


def descanso_after_night(conn, person_id, date_str, shift_group):
    """Al añadir una Noche, coloca el Descanso del día siguiente sin pisar trabajo ni otras marcas.

    El Descanso es obligatorio: va aunque haga cinco días libres seguidos. Ese límite es para los
    libres que se eligen, no para el descanso que impone la Noche (y cuando el día ya tenía un Libre
    siempre se ha puesto, así que antes era desigual)."""
    if shift_group != "noche":
        return
    nxt = (datetime.strptime(date_str, "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
    descanso_id = get_or_create_descanso(conn)
    descanso_on_asueto(conn, person_id, nxt, descanso_id)
    ensure_descanso_day(conn, person_id, nxt, descanso_id)


def get_or_create_descanso(conn):
    row = conn.execute("SELECT id FROM shifts WHERE shift_group = 'descanso' LIMIT 1").fetchone()
    if row:
        return row["id"]
    order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
    cur = conn.execute(
        "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
        "VALUES ('Descanso', 'D', '#7b8794', NULL, NULL, ?, 1, 'descanso')",
        (order,),
    )
    return cur.lastrowid


def check_off_run_set(conn, person_id, date, placed_group=None):
    """Poner un libre en date, ¿deja 5 libres seguidos?

    Cuenta solo la racha que toca ese dia: antes se miraba una ventana de +-10 dias y cualquier
    racha suelta la daba por buena, asi que con una vacacion de tres semanas cerca no se podia
    poner (ni rellenar) un libre que no pegaba con ella."""
    d = datetime.strptime(date, "%Y-%m-%d")
    per_date = off_day_entries(conn, person_id, d - timedelta(days=10), d + timedelta(days=10))

    def is_off(day):
        entries = per_date.get(day.strftime("%Y-%m-%d"), [])
        return bool(entries) and all(e[1] for e in entries)

    run = 1
    for step in (-1, 1):
        i = 1
        while i <= 10 and is_off(d + timedelta(days=step * i)):
            run += 1
            i += 1
    return run >= 5


@api.post("/api/manual-changes/toggle")
def toggle_manual_change():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    date = data.get("date")
    if not person_id or not date:
        return jsonify({"error": "person_id y date son obligatorios"}), 400
    conn = get_db()
    try:
        row = conn.execute(
            "SELECT id FROM manual_changes WHERE person_id = ? AND date = ?", (person_id, date)
        ).fetchone()
        if row:
            conn.execute("DELETE FROM manual_changes WHERE id = ?", (row["id"],))
        else:
            conn.execute(
                "INSERT INTO manual_changes (person_id, date) VALUES (?, ?)", (person_id, date)
            )
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.post("/api/balance")
def create_balance():
    """Anota horas a mano en el saldo: + se le deben a la persona, − la persona debe (o se salda lo pendiente)."""
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    day = str(data.get("date") or "")
    try:
        minutes = int(round(float(data.get("minutes") or 0)))
    except (TypeError, ValueError):
        minutes = 0
    reason = str(data.get("reason") or "").strip()[:300]
    if not person_id or not re.match(r"^\d{4}-\d{2}-\d{2}$", day) or not minutes:
        return jsonify({"error": "Indica persona, fecha y horas (distintas de 0)"}), 400
    # la justificación es opcional
    conn = get_db()
    try:
        if not conn.execute("SELECT 1 FROM people WHERE id = ?", (person_id,)).fetchone():
            return jsonify({"error": "Persona no encontrada"}), 404
        conn.execute(
            "INSERT INTO balance (person_id, date, minutes, reason) VALUES (?, ?, ?, ?)",
            (person_id, day, minutes, reason),
        )
        conn.commit()
        return jsonify(dump_state(conn, data.get("year"), data.get("month")))
    finally:
        conn.close()


@api.delete("/api/balance/<int:entry_id>")
def delete_balance(entry_id):
    conn = get_db()
    try:
        row = conn.execute("SELECT swap_id FROM balance WHERE id = ?", (entry_id,)).fetchone()
        if not row:
            return jsonify({"error": "Anotación no encontrada"}), 404
        if row["swap_id"]:
            return jsonify({"error": "Esta anotación viene de un cambio: borra el cambio en Cambios"}), 400
        conn.execute("DELETE FROM balance WHERE id = ?", (entry_id,))
        conn.commit()
        return jsonify({"ok": True, **dump_state(conn)})
    finally:
        conn.close()


@api.post("/api/swaps")
def create_swap():
    data = request.get_json(silent=True) or {}
    person_a = data.get("person_a")
    person_b = data.get("person_b")
    ids_a = [int(x) for x in (data.get("ids_a") or []) if x is not None]
    ids_b = [int(x) for x in (data.get("ids_b") or []) if x is not None]
    year = data.get("year")
    month = data.get("month")
    option = data.get("option")
    allow_past = 1 if data.get("allow_past") else 0
    force = 1 if data.get("force") else 0
    no_receiver = 1 if data.get("no_receiver") else 0
    reason = str(data.get("reason") or "").strip()[:300]
    entries = [e for e in (data.get("entries") or []) if isinstance(e, dict) and e.get("date") and e.get("shift_id")]
    if no_receiver:
        person_b = person_a
        ids_b = []
    if not person_a:
        return jsonify({"error": "Datos incompletos para el cambio"}), 400
    if no_receiver:
        if not entries and not ids_a:
            return jsonify({"error": "Datos incompletos para el cambio"}), 400
    else:
        if not person_b or person_a == person_b or not ids_a or not ids_b:
            return jsonify({"error": "Datos incompletos para el cambio"}), 400
    if not no_receiver and (len(ids_a) > 2 or len(ids_b) > 2) and not force:
        return jsonify({"error": "Máximo 2 turnos por lado"}), 400
    conn = get_db()
    try:
        if no_receiver and entries:
            rows_a = []
            for e in entries:
                srow = conn.execute("SELECT * FROM shifts WHERE id = ?", (int(e["shift_id"]),)).fetchone()
                if not srow:
                    return jsonify({"error": "Turno no encontrado"}), 404
                if srow["shift_group"] in ("asueto", "incapacidad", "permiso", "notrabajado", "promocion"):
                    return jsonify({"error": f"No se puede usar {srow['name']} en la excepción"}), 400
                rows_a.append({
                    "id": None,
                    "person_id": person_a,
                    "date": e["date"],
                    "shift_id": srow["id"],
                    "custom_start": None,
                    "custom_end": None,
                    "shift_group": srow["shift_group"],
                    "is_off": srow["is_off"],
                    "start_time": srow["start_time"],
                    "end_time": srow["end_time"],
                    "shift_name": srow["name"],
                    "abbr": srow["abbr"],
                    "color": srow["color"],
                })
        else:
            rows_a, err = fetch_swap_rows(conn, ids_a, person_a, lenient_rows=bool(no_receiver))
            if err:
                return jsonify({"error": err}), 400
        rows_b = []
        if not no_receiver:
            rows_b, err = fetch_swap_rows(conn, ids_b, person_b)
            if err:
                return jsonify({"error": err}), 400
        all_rows = rows_a + rows_b
        today = date.today().isoformat()
        is_past = any(row["date"] < today for row in all_rows)
        if is_past and not allow_past:
            return jsonify({"error": "No se pueden usar días pasados"}), 400
        dates = [row["date"] for row in all_rows]
        span = (datetime.strptime(max(dates), "%Y-%m-%d") - datetime.strptime(min(dates), "%Y-%m-%d")).days
        if span > SWAP_SPAN_DAYS:
            return jsonify({"error": f"Los turnos del cambio deben estar dentro de {SWAP_SPAN_DAYS} días"}), 400
        hours_a = sum(row_hours(r) for r in rows_a)
        hours_b = sum(row_hours(r) for r in rows_b)
        if not no_receiver and (hours_a > 16 * 60 or hours_b > 16 * 60) and not force:
            return jsonify({"error": "Máximo 16h de turnos por lado"}), 400
        if no_receiver:
            targets = [
                {
                    "date": r["date"],
                    "shift_id": r["shift_id"],
                    "shift_group": r["shift_group"],
                    "name": r["shift_name"],
                    "abbr": r["abbr"],
                    "color": r["color"],
                }
                for r in rows_a
            ]
            prev_list = []

            def capture_prev(pdate):
                for row in conn.execute(
                    "SELECT s.id AS sid, s.name, s.abbr, s.color, s.shift_group, s.is_off, s.start_time, s.end_time, "
                    "a.custom_start, a.custom_end FROM assignments a "
                    "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date = ? "
                    "AND s.shift_group NOT IN ('asueto', 'incapacidad', 'permiso')",
                    (person_a, pdate),
                ):
                    prev_list.append({
                        "date": pdate,
                        "shift_id": row["sid"],
                        "shift_group": row["shift_group"],
                        "name": row["name"],
                        "abbr": row["abbr"],
                        "color": row["color"],
                        # horas reales de lo que había (respeta un horario escrito a mano, p. ej. 07–19)
                        "minutes": 0 if row["is_off"] or row["shift_group"] in ("notrabajado", "promocion") else row_hours(row),
                    })

            new_ids = []
            affected = {r["date"] for r in rows_a}
            for r in rows_a:
                capture_prev(r["date"])
                # la letra de ese día dice de qué iba el turno: se conserva al cambiarlo
                antes = conn.execute(
                    "SELECT a.task FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.shift_group NOT IN ('asueto', 'incapacidad', 'permiso') "
                    "AND TRIM(COALESCE(a.task, '')) <> '' LIMIT 1",
                    (person_a, r["date"]),
                ).fetchone()
                conn.execute(
                    "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                    "AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group IN ('asueto', 'incapacidad', 'permiso'))",
                    (person_a, r["date"]),
                )
                cur2 = conn.execute(
                    "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
                    (person_a, r["date"], r["shift_id"],
                     (antes["task"].strip() if antes else "") or ("REL" if r["shift_group"] == "tarde" else "")),
                )
                new_ids.append(cur2.lastrowid)
            descanso_id = None
            for r in rows_a:
                if r["shift_group"] != "noche":
                    continue
                nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
                if nxt in affected:
                    continue
                capture_prev(nxt)
                if descanso_id is None:
                    descanso_id = get_or_create_descanso(conn)
                conn.execute(
                    "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                    "AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group IN ('asueto', 'incapacidad', 'permiso'))",
                    (person_a, nxt),
                )
                cur3 = conn.execute(
                    "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                    (person_a, nxt, descanso_id),
                )
                new_ids.append(cur3.lastrowid)
                drows = conn.execute("SELECT name, abbr, color FROM shifts WHERE id = ?", (descanso_id,)).fetchone()
                targets.append({
                    "date": nxt,
                    "shift_id": descanso_id,
                    "shift_group": "descanso",
                    "name": drows["name"] if drows else "Descanso",
                    "abbr": drows["abbr"] if drows else "D",
                    "color": drows["color"] if drows else "#7b8794",
                })
            # Ajustes propios anteriores de esta persona sobre estos días: se funden en este. Así «lo de antes» es lo
            # que había de verdad antes del primero y el saldo no cuenta dos veces (antes daba −8 h en vez de 0).
            new_dates = {t["date"] for t in targets}
            merged_reasons = []
            for old in conn.execute(
                "SELECT * FROM swaps WHERE person_a = ? AND person_b = ? ORDER BY id", (person_a, person_a)
            ).fetchall():
                o_targets = json.loads(old["targets"] or "[]")
                o_prev = json.loads(old["prev"] or "[]")
                o_dates = {t.get("date") for t in o_targets if t.get("date")} | {p.get("date") for p in o_prev if p.get("date")}
                if not (o_dates & new_dates):
                    continue
                prev_list[:] = [p for p in prev_list if p["date"] not in o_dates] + o_prev
                targets.extend(t for t in o_targets if t.get("date") not in new_dates)
                new_ids.extend(json.loads(old["ids_a"] or "[]"))
                new_dates |= o_dates
                if old["reason"]:
                    merged_reasons.append(old["reason"])
                conn.execute("DELETE FROM swaps WHERE id = ?", (old["id"],))
            if merged_reasons:
                reason = "; ".join(merged_reasons + ([reason] if reason else []))[:300]
            # saldo: horas que quedan − horas que había (Noche 16 h = 2 Mañanas). + se le deben, − debe
            delta_minutes = sum(shift_minutes(conn, t["shift_id"]) for t in targets) - sum(
                p["minutes"] if "minutes" in p else shift_minutes(conn, p["shift_id"]) for p in prev_list
            )
            chosen = {"ids_a": new_ids, "ids_b": [], "note": "Ajuste propio (sin otra persona)", "option": "", "targets": targets, "prev": prev_list}
            my_dates = {r["date"] for r in rows_a}
            # solo los cambios de esta misma persona: el ajuste de otra que coincida en fechas no se toca
            for sw_row in conn.execute(
                "SELECT * FROM swaps WHERE person_a = ? OR person_b = ?", (person_a, person_a)
            ).fetchall():
                sids = json.loads(sw_row["ids_a"] or "[]") + json.loads(sw_row["ids_b"] or "[]")
                sdates = set()
                for t in json.loads(sw_row["targets"] or "[]"):
                    if t.get("date"):
                        sdates.add(t["date"])
                if not sids:
                    if sdates & my_dates:
                        conn.execute("DELETE FROM swaps WHERE id = ?", (sw_row["id"],))
                    continue
                marks = ",".join("?" * len(sids))
                sdates |= {
                    r["date"]
                    for r in conn.execute(f"SELECT DISTINCT date FROM assignments WHERE id IN ({marks})", sids)
                }
                if sdates & my_dates:
                    conn.execute("DELETE FROM swaps WHERE id = ?", (sw_row["id"],))
        else:
            names = {person_a: person_name(conn, person_a), person_b: person_name(conn, person_b)}
            res = validate_exchange(conn, person_a, person_b, rows_a, rows_b, forced=option, people_names=names, lenient=bool(allow_past) or bool(force))
            if not res["ok"]:
                return jsonify({"error": res["error"]}), 400
            chosen = res["resolved"] or res["candidates"][0]
        month_key = datetime.today().strftime("%Y-%m")
        if no_receiver:
            exception = 1
        else:
            count = conn.execute(
                "SELECT COUNT(*) AS c FROM swaps WHERE person_a = ? AND person_a != person_b "
                "AND status IN ('pendiente', 'aprobado') AND substr(created_at, 1, 7) = ? "
                "AND (note IS NULL OR note NOT LIKE 'Registro: cambio ocurrido en el pasado%')",
                (person_a, month_key),
            ).fetchone()["c"]
            exception = 1 if count >= 2 else 0
        if force:
            exception = 1
        note = chosen["note"] or ""
        if is_past:
            note = "Registro: cambio ocurrido en el pasado" + (f" · {note}" if note else "")
            if not no_receiver:
                exception = 0
        status = "aprobado" if no_receiver else "pendiente"
        minutes = delta_minutes if no_receiver else 0
        cur = conn.execute(
            "INSERT INTO swaps (person_a, person_b, ids_a, ids_b, status, exception, note, option, targets, prev, reason, minutes) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (person_a, person_b, json.dumps(chosen["ids_a"]), json.dumps(chosen["ids_b"]),
             status, exception, note, chosen["option"] or "", json.dumps(chosen.get("targets") or []),
             json.dumps(chosen.get("prev") or []), reason, minutes),
        )
        if minutes:
            # qué cambió, p. ej. "1/12 L→N · 2/12 M→D": se ve en el plan aunque no haya justificación
            def short(d):
                return f"{int(d[8:])}/{int(d[5:7])}"
            before = {}
            for p in chosen.get("prev") or []:
                before.setdefault(p["date"], []).append(p.get("abbr") or "?")
            detail = " · ".join(
                f"{short(t['date'])} {'/'.join(before.get(t['date'], ['—']))}→{t.get('abbr') or '?'}"
                for t in sorted(chosen.get("targets") or [], key=lambda t: t["date"])
            )
            conn.execute(
                "INSERT INTO balance (person_id, date, minutes, reason, swap_id) VALUES (?, ?, ?, ?, ?)",
                (person_a, min(r["date"] for r in rows_a), minutes,
                 f"{reason} ({detail})" if reason else detail, cur.lastrowid),
            )
        if is_past and not no_receiver:
            new_id = cur.lastrowid
            row = conn.execute("SELECT * FROM swaps WHERE id = ?", (new_id,)).fetchone()
            ok, err = apply_swap_exchange(conn, row, lenient=True)
            if not ok:
                conn.rollback()
                return jsonify({"error": err}), 400
        conn.commit()
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


@api.post("/api/exchange/preview")
def exchange_preview():
    data = request.get_json(silent=True) or {}
    person_a = data.get("person_a")
    person_b = data.get("person_b")
    ids_a = [int(x) for x in (data.get("ids_a") or []) if x is not None]
    ids_b = [int(x) for x in (data.get("ids_b") or []) if x is not None]
    option = data.get("option")
    if not person_a or not person_b or not ids_a or not ids_b:
        return jsonify({"error": "Faltan datos"}), 400
    conn = get_db()
    try:
        rows_a, err = fetch_swap_rows(conn, ids_a, person_a)
        if err:
            return jsonify({"error": err}), 400
        rows_b, err = fetch_swap_rows(conn, ids_b, person_b)
        if err:
            return jsonify({"error": err}), 400
        names = {person_a: person_name(conn, person_a), person_b: person_name(conn, person_b)}
        res = validate_exchange(conn, person_a, person_b, rows_a, rows_b, forced=option, people_names=names)
        if not res["ok"]:
            return jsonify({"ok": False, "error": res["error"]})
        candidates = [
            {
                "option": c["option"],
                "note": c["note"],
                "max_run": c["max_run"],
                "ids_a": c["ids_a"],
                "ids_b": c["ids_b"],
                "hours_a": c["hours_a"],
                "hours_b": c["hours_b"],
            }
            for c in res["candidates"]
        ]
        return jsonify({"ok": True, "candidates": candidates, "ambiguous": bool(res.get("ambiguous"))})
    finally:
        conn.close()


#: cuántos días a cada lado del día elegido se miran al buscar cambios
SUGGEST_DAYS = 15
#: separación máxima entre los días de un mismo cambio
SWAP_SPAN_DAYS = 15


@api.post("/api/swaps/suggestions")
def swap_suggestions():
    data = request.get_json(silent=True) or {}
    person_a = data.get("person_a")
    ids_a = [int(x) for x in (data.get("ids_a") or []) if x is not None]
    person_b_filter = data.get("person_b")
    target_date = data.get("target_date")
    allow_past = 1 if data.get("allow_past") else 0
    if not person_a or not ids_a:
        return jsonify({"error": "Faltan datos"}), 400
    conn = get_db()
    try:
        rows_a, err = fetch_swap_rows(conn, ids_a, person_a)
        if err:
            return jsonify({"error": err}), 400
        my_hours = sum(row_hours(row) for row in rows_a)
        my_groups = tuple(sorted(row["shift_group"] for row in rows_a))
        anchor = min(row["date"] for row in rows_a)
        d_anchor = datetime.strptime(anchor, "%Y-%m-%d")
        today = datetime.today()
        # se buscan candidatos hasta SUGGEST_DAYS días antes y después del día elegido
        if allow_past:
            d_from = d_anchor - timedelta(days=SUGGEST_DAYS)
        else:
            d_from = max(d_anchor - timedelta(days=SUGGEST_DAYS), today)
        d_to = d_anchor + timedelta(days=SUGGEST_DAYS)
        people = conn.execute("SELECT * FROM people WHERE id != ?", (person_a,)).fetchall()
        if person_b_filter:
            people = [p for p in people if p["id"] == person_b_filter]
        swap_dates_by_person = {}
        for sw in conn.execute("SELECT person_a, person_b, ids_a, ids_b, targets, prev FROM swaps").fetchall():
            t_dates = {t.get("date") for t in json.loads(sw["targets"] or "[]") if t.get("date")}
            p_dates = {t.get("date") for t in json.loads(sw["prev"] or "[]") if t.get("date")}
            extra = t_dates | p_dates
            if extra:
                swap_dates_by_person.setdefault(sw["person_a"], set()).update(extra)
            ids_a = json.loads(sw["ids_a"] or "[]")
            ids_b = json.loads(sw["ids_b"] or "[]")
            for pid, ids in ((sw["person_a"], ids_a), (sw["person_b"], ids_b)):
                if not ids:
                    continue
                marks = ",".join("?" * len(ids))
                for row in conn.execute(f"SELECT DISTINCT date FROM assignments WHERE id IN ({marks})", ids):
                    swap_dates_by_person.setdefault(pid, set()).add(row["date"])
        now = datetime.now()

        def too_late(row):
            if allow_past:
                return False
            if not row["start_time"]:
                return False
            h, m = (int(x) for x in row["start_time"].split(":"))
            start = datetime.strptime(row["date"], "%Y-%m-%d").replace(hour=h, minute=m)
            if now < start - timedelta(hours=1):
                return False
            end = None
            if row["end_time"]:
                eh, em = (int(x) for x in row["end_time"].split(":"))
                end = start.replace(hour=eh, minute=em)
                if eh <= h and (eh != h or em <= m):
                    end += timedelta(days=1)
            if end and now >= end:
                return False
            return True
        result = []
        for person_b in people:
            if target_date:
                rows = conn.execute(
                    "SELECT a.id, a.person_id, a.date, a.shift_id, a.custom_start, a.custom_end, "
                    "s.shift_group, s.is_off, s.start_time, s.end_time, s.name AS shift_name, s.abbr, s.color "
                    "FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 "
                    "AND s.shift_group IN ('mañana', 'tarde', 'noche') "
                    "ORDER BY a.date",
                    (person_b["id"], target_date),
                ).fetchall()
            else:
                rows = conn.execute(
                    "SELECT a.id, a.person_id, a.date, a.shift_id, a.custom_start, a.custom_end, "
                    "s.shift_group, s.is_off, s.start_time, s.end_time, s.name AS shift_name, s.abbr, s.color "
                    "FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date >= ? AND a.date <= ? AND s.is_off = 0 "
                    "AND s.shift_group IN ('mañana', 'tarde', 'noche') "
                    "ORDER BY a.date",
                    (person_b["id"], d_from.strftime("%Y-%m-%d"), d_to.strftime("%Y-%m-%d")),
                ).fetchall()
            rows = [dict(row) for row in rows]
            # los días en los que esa persona está de permiso o incapacidad no se ofrecen
            d_away = datetime.strptime(target_date, "%Y-%m-%d") if target_date else None
            fuera = away_days(conn, person_b["id"], d_away or d_from, d_away or d_to)
            rows = [row for row in rows if row["date"] not in fuera]
            combos = []
            seen = set()
            for row in rows:
                combos.append([row])
            for i in range(len(rows)):
                for j in range(i + 1, len(rows)):
                    combos.append([rows[i], rows[j]])
            valid = []
            seen_results = set()
            names = {person_a: person_name(conn, person_a), person_b["id"]: person_b["name"]}
            for combo in combos:
                key = tuple(sorted(row["id"] for row in combo))
                if key in seen:
                    continue
                seen.add(key)
                if any(row["date"] in swap_dates_by_person.get(person_b["id"], set()) for row in combo):
                    continue
                if any(too_late(row) for row in combo):
                    continue
                combo_hours = sum(row_hours(row) for row in combo)
                if combo_hours <= 0 or combo_hours > 16 * 60:
                    continue
                res = validate_exchange(conn, person_a, person_b["id"], rows_a, combo, forced=None, people_names=names, lenient=bool(allow_past))
                if not res["ok"]:
                    continue
                chosen = res["resolved"] or res["candidates"][0]
                result_key = (tuple(sorted(chosen["ids_a"])), tuple(sorted(chosen["ids_b"])), chosen["option"])
                if result_key in seen_results:
                    continue
                seen_results.add(result_key)
                chosen_rows = [row for row in combo if row["id"] in chosen["ids_b"]]
                chosen_hours = sum(row_hours(row) for row in chosen_rows)
                combo_groups = tuple(sorted(row["shift_group"] for row in chosen_rows))
                direct = 0 if combo_groups == my_groups else (1 if len(combo_groups) == len(my_groups) else 2)
                valid.append(
                    {
                        "ids": chosen["ids_b"],
                        "entries": [
                            {
                                "id": row["id"],
                                "date": row["date"],
                                "shift_id": row["shift_id"],
                                "abbr": row["abbr"],
                                "color": row["color"],
                                "shift_name": row["shift_name"],
                                "shift_group": row["shift_group"],
                                "hours": row_hours(row),
                            }
                            for row in chosen_rows
                        ],
                        "hours": chosen_hours,
                        "compensa": True,
                        "note": chosen["note"],
                        "option": chosen["option"],
                        "direct": direct,
                        "warn_24": bool(chosen.get("warn_24")),
                    }
                )
            valid.sort(key=lambda c: (1 if c.get("warn_24") else 0, c["direct"], len(c["ids"])))
            if valid:
                result.append(
                    {
                        "person_b": person_b["id"],
                        "name": person_b["name"],
                        "nick": person_b["nick"],
                        "emoji": person_b["emoji"],
                        "color": person_b["color"],
                        "my_hours": my_hours,
                        "combos": valid[:6],
                    }
                )
        result.sort(key=lambda r: min(c["direct"] for c in r["combos"]))
        return jsonify(result)
    finally:
        conn.close()


@api.post("/api/swaps/<int:swap_id>/approve")
def approve_swap(swap_id):
    data = request.get_json(silent=True) or {}
    exception = 1 if data.get("exception") else 0
    conn = get_db()
    try:
        row = conn.execute("SELECT * FROM swaps WHERE id = ?", (swap_id,)).fetchone()
        if not row or row["status"] != "pendiente":
            return jsonify({"error": "Cambio no encontrado o ya procesado"}), 404
        if row["person_a"] == row["person_b"]:
            return jsonify({"error": "Este cambio no tiene receptor y no se aprueba manualmente"}), 400
        ok, err = apply_swap_exchange(conn, row, exception)
        if not ok:
            return jsonify({"error": err}), 400
        conn.commit()
        return jsonify({"ok": True, **dump_state(conn)})
    finally:
        conn.close()


def apply_swap_exchange(conn, row, exception=0, lenient=False):
    """Aplica un cambio aprobado/registrado: intercambia las asignaciones,
    deriva Descanso/Libre y marca el cambio como aprobado."""
    ids_a = json.loads(row["ids_a"] or "[]")
    ids_b = json.loads(row["ids_b"] or "[]")
    rows_a, err = fetch_swap_rows(conn, ids_a, row["person_a"])
    if err:
        return False, err
    rows_b, err = fetch_swap_rows(conn, ids_b, row["person_b"])
    if err:
        return False, err
    names = {row["person_a"]: person_name(conn, row["person_a"]), row["person_b"]: person_name(conn, row["person_b"])}
    res = validate_exchange(conn, row["person_a"], row["person_b"], rows_a, rows_b, forced=None, people_names=names, lenient=lenient)
    if not res["ok"]:
        return False, f"El cambio ya no es válido: {res['error']}"
    chosen = res["resolved"] or res["candidates"][0]
    if set(chosen["ids_a"]) != set(ids_a) or set(chosen["ids_b"]) != set(ids_b):
        return False, "El cambio ya no es válido: la resolución no coincide"
    for r in rows_a:
        conn.execute("UPDATE assignments SET person_id = ? WHERE id = ?", (row["person_b"], r["id"]))
    for r in rows_b:
        conn.execute("UPDATE assignments SET person_id = ? WHERE id = ?", (row["person_a"], r["id"]))
    libre = conn.execute("SELECT id FROM shifts WHERE shift_group = 'libre' LIMIT 1").fetchone()
    libre_id = libre["id"] if libre else None
    off_rows = conn.execute("SELECT id FROM shifts WHERE shift_group IN ('libre', 'descanso')").fetchall()
    off_ids = [o["id"] for o in off_rows]
    receive_dates_a = {r["date"] for r in rows_b}
    receive_dates_b = {r["date"] for r in rows_a}
    if off_ids:
        off_marks = ",".join("?" * len(off_ids))
        for d in receive_dates_a:
            conn.execute(
                f"DELETE FROM assignments WHERE person_id = ? AND date = ? AND shift_id IN ({off_marks})",
                [row["person_a"], d] + off_ids,
            )
        for d in receive_dates_b:
            conn.execute(
                f"DELETE FROM assignments WHERE person_id = ? AND date = ? AND shift_id IN ({off_marks})",
                [row["person_b"], d] + off_ids,
            )
    if libre_id:
        for r in rows_a:
            if r["date"] not in receive_dates_a:
                has_work = conn.execute(
                    "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group NOT IN ('asueto', 'incapacidad')",
                    (row["person_a"], r["date"]),
                ).fetchone()
                if not has_work:
                    conn.execute(
                        "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                        (row["person_a"], r["date"], libre_id),
                    )
            if r["shift_group"] == "noche":
                nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
                has_work_nxt = conn.execute(
                    "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group NOT IN ('asueto', 'incapacidad')",
                    (row["person_a"], nxt),
                ).fetchone()
                if has_work_nxt:
                    conn.execute(
                        "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                        "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'descanso')",
                        (row["person_a"], nxt),
                    )
                else:
                    conn.execute(
                        "UPDATE assignments SET shift_id = ? WHERE person_id = ? AND date = ? "
                        "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'descanso')",
                        (libre_id, row["person_a"], nxt),
                    )
        for r in rows_b:
            if r["date"] not in receive_dates_b:
                has_work = conn.execute(
                    "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group NOT IN ('asueto', 'incapacidad')",
                    (row["person_b"], r["date"]),
                ).fetchone()
                if not has_work:
                    conn.execute(
                        "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                        (row["person_b"], r["date"], libre_id),
                    )
            if r["shift_group"] == "noche":
                nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
                has_work_nxt = conn.execute(
                    "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group NOT IN ('asueto', 'incapacidad')",
                    (row["person_b"], nxt),
                ).fetchone()
                if has_work_nxt:
                    conn.execute(
                        "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                        "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'descanso')",
                        (row["person_b"], nxt),
                    )
                else:
                    conn.execute(
                        "UPDATE assignments SET shift_id = ? WHERE person_id = ? AND date = ? "
                        "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'descanso')",
                        (libre_id, row["person_b"], nxt),
                    )
    descanso_id = get_or_create_descanso(conn)
    for r in rows_a:
        if r["shift_group"] == "noche":
            nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
            conn.execute(
                "UPDATE assignments SET shift_id = ? WHERE person_id = ? AND date = ? "
                "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'libre')",
                (descanso_id, row["person_b"], nxt),
            )
            ensure_descanso_day(conn, row["person_b"], nxt, descanso_id)
    for r in rows_b:
        if r["shift_group"] == "noche":
            nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
            conn.execute(
                "UPDATE assignments SET shift_id = ? WHERE person_id = ? AND date = ? "
                "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'libre')",
                (descanso_id, row["person_a"], nxt),
            )
            ensure_descanso_day(conn, row["person_a"], nxt, descanso_id)
    conn.execute(
        "UPDATE swaps SET status = 'aprobado', exception = CASE WHEN ? THEN 1 ELSE exception END "
        "WHERE id = ?",
        (exception, row["id"]),
    )
    return True, None


@api.delete("/api/swaps/<int:swap_id>")
def delete_swap(swap_id):
    conn = get_db()
    try:
        row = conn.execute("SELECT * FROM swaps WHERE id = ?", (swap_id,)).fetchone()
        if row and row["status"] == "aprobado" and row["person_a"] != row["person_b"]:
            undo_swap_changes(conn, row)
        elif row and row["person_a"] == row["person_b"]:
            undo_own_adjust(conn, row)
        conn.execute("DELETE FROM swaps WHERE id = ?", (swap_id,))
        conn.commit()
        return jsonify({"ok": True, **dump_state(conn)})
    finally:
        conn.close()


def undo_own_adjust(conn, row):
    """Deshace un ajuste propio (sin otra persona): los días vuelven a lo que tenían antes.
    Su anotación en el saldo se borra sola con el cambio (ON DELETE CASCADE)."""
    targets = json.loads(row["targets"] or "[]")
    prev = json.loads(row["prev"] or "[]")
    if not targets:
        return
    person = row["person_a"]
    for day in {t.get("date") for t in targets if t.get("date")}:
        # si ese día se cambió a mano después del ajuste, se respeta lo nuevo (no se pisa)
        now = {
            r["shift_id"] for r in conn.execute(
                "SELECT shift_id FROM assignments WHERE person_id = ? AND date = ? "
                "AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group IN ('asueto', 'incapacidad', 'permiso'))",
                (person, day),
            )
        }
        if now != {t.get("shift_id") for t in targets if t.get("date") == day}:
            continue
        conn.execute(
            "DELETE FROM assignments WHERE person_id = ? AND date = ? "
            "AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group IN ('asueto', 'incapacidad', 'permiso'))",
            (person, day),
        )
        for p in prev:
            if p.get("date") != day or not conn.execute("SELECT 1 FROM shifts WHERE id = ?", (p.get("shift_id"),)).fetchone():
                continue
            group = p.get("shift_group") or ""
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
                (person, day, p["shift_id"], "REL" if group == "tarde" else ""),
            )


def undo_swap_changes(conn, row):
    """Deshace un cambio aprobado: devuelve las asignaciones a sus dueños
    y re-deriva Descanso/Libre de las noches movidas."""
    ids_a = json.loads(row["ids_a"] or "[]")
    ids_b = json.loads(row["ids_b"] or "[]")
    marks = ",".join("?" * len(ids_a + ids_b))
    rows = conn.execute(
        f"SELECT a.id, a.date, a.person_id, s.shift_group FROM assignments a "
        f"JOIN shifts s ON s.id = a.shift_id WHERE a.id IN ({marks})",
        ids_a + ids_b,
    ).fetchall()
    rows = [dict(r) for r in rows]
    rows_a = [r for r in rows if r["id"] in ids_a]
    rows_b = [r for r in rows if r["id"] in ids_b]
    libre_id = conn.execute("SELECT id FROM shifts WHERE shift_group = 'libre' LIMIT 1").fetchone()
    libre_id = libre_id["id"] if libre_id else None
    descanso_id = get_or_create_descanso(conn)
    for r in rows_a:
        conn.execute("UPDATE assignments SET person_id = ? WHERE id = ?", (row["person_a"], r["id"]))
    for r in rows_b:
        conn.execute("UPDATE assignments SET person_id = ? WHERE id = ?", (row["person_b"], r["id"]))
    for r in rows_a:
        has_work = conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group NOT IN ('asueto', 'incapacidad')",
            (row["person_a"], r["date"]),
        ).fetchone()
        if has_work and libre_id:
            conn.execute(
                "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'libre')",
                (row["person_a"], r["date"]),
            )
    for r in rows_b:
        has_work = conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group NOT IN ('asueto', 'incapacidad')",
            (row["person_b"], r["date"]),
        ).fetchone()
        if has_work and libre_id:
            conn.execute(
                "DELETE FROM assignments WHERE person_id = ? AND date = ? "
                "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'libre')",
                (row["person_b"], r["date"]),
            )
    for r in rows:
        if r["shift_group"] != "noche":
            continue
        owner = row["person_a"] if r["id"] in ids_a else row["person_b"]
        receiver = row["person_b"] if owner == row["person_a"] else row["person_a"]
        nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
        ensure_descanso_day(conn, owner, nxt, descanso_id)
        row_off = conn.execute(
            "SELECT a.id FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'descanso' LIMIT 1",
            (receiver, nxt),
        ).fetchone()
        if row_off and libre_id:
            has_work = conn.execute(
                "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group NOT IN ('asueto', 'incapacidad')",
                (receiver, nxt),
            ).fetchone()
            if not has_work:
                conn.execute("UPDATE assignments SET shift_id = ? WHERE id = ?", (libre_id, row_off["id"]))
            else:
                conn.execute("DELETE FROM assignments WHERE id = ?", (row_off["id"],))


@api.post("/api/swaps/<int:swap_id>/reject")
def reject_swap(swap_id):
    conn = get_db()
    try:
        row = conn.execute("SELECT * FROM swaps WHERE id = ?", (swap_id,)).fetchone()
        if not row or row["status"] != "pendiente":
            return jsonify({"error": "Cambio no encontrado o ya procesado"}), 404
        conn.execute("UPDATE swaps SET status = 'rechazado' WHERE id = ?", (swap_id,))
        conn.commit()
        return jsonify({"ok": True, **dump_state(conn)})
    finally:
        conn.close()


@api.post("/api/assignments/set_many")
def set_many():
    """Pone un turno en varios dias de una vez: los huecos grandes de un mes."""
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    shift_id = data.get("shift_id")
    dates = [str(d) for d in (data.get("dates") or [])]
    year = data.get("year")
    month = data.get("month")
    if not person_id or not shift_id or not dates:
        return jsonify({"error": "person_id, shift_id y dates son obligatorios"}), 400
    conn = get_db()
    try:
        shift = conn.execute("SELECT * FROM shifts WHERE id = ?", (shift_id,)).fetchone()
        if not shift:
            return jsonify({"error": "Turno no encontrado"}), 404
        task = "REL" if shift["shift_group"] == "tarde" else ""
        for date in dates:
            # el asueto, la incapacidad y el permiso se quedan y lo nuevo va encima; lo demas se
            # sustituye (y si se repite lo mismo, no se duplica)
            conn.execute(
                "DELETE FROM assignments WHERE person_id = ? AND date = ? AND (shift_id NOT IN "
                "(SELECT id FROM shifts WHERE shift_group IN ('asueto', 'incapacidad', 'permiso')) "
                "OR shift_id IN (SELECT id FROM shifts WHERE shift_group = ?))",
                (person_id, date, shift["shift_group"]),
            )
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
                (person_id, date, shift_id, task),
            )
            descanso_after_night(conn, person_id, date, shift["shift_group"])
        conn.commit()
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


@api.post("/api/assignments/fill")
def fill_month():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    year = data.get("year")
    month = data.get("month")
    if not person_id or not year or not month:
        return jsonify({"error": "person_id, year y month son obligatorios"}), 400
    conn = get_db()
    try:
        if not conn.execute("SELECT 1 FROM people WHERE id = ?", (person_id,)).fetchone():
            return jsonify({"error": "Persona no encontrada"}), 404
        libre = conn.execute("SELECT id FROM shifts WHERE shift_group = 'libre' LIMIT 1").fetchone()
        if not libre:
            return jsonify({"error": "No existe un turno Libre"}), 400
        descanso_id = get_or_create_descanso(conn)
        start, end = month_bounds(year, month)
        last_day = calendar.monthrange(year, month)[1]
        permiso = conn.execute("SELECT id FROM shifts WHERE shift_group = 'permiso' LIMIT 1").fetchone()
        if permiso:
            p_rows = conn.execute(
                "SELECT date FROM assignments WHERE person_id = ? AND date >= ? AND date < ? AND shift_id = ? ORDER BY date",
                (person_id, start, end, permiso["id"]),
            ).fetchall()
            if p_rows:
                p_dates = {row["date"] for row in p_rows}
                work_dates = {
                    row["date"]
                    for row in conn.execute(
                        "SELECT a.date FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                        "WHERE a.person_id = ? AND a.date >= ? AND a.date < ? "
                        "AND s.shift_group IN ('mañana', 'tarde', 'noche')",
                        (person_id, start, end),
                    ).fetchall()
                }
                for row in p_rows:
                    sd = datetime.strptime(row["date"], "%Y-%m-%d") + timedelta(days=1)
                    smax = min(
                        datetime.strptime(row["date"], "%Y-%m-%d") + timedelta(days=20),
                        datetime.strptime(end, "%Y-%m-%d") - timedelta(days=1),
                    )
                    day = sd
                    while day <= smax:
                        ds = day.strftime("%Y-%m-%d")
                        if ds in p_dates or ds in work_dates:
                            break
                        has_any = conn.execute(
                            "SELECT 1 FROM assignments WHERE person_id = ? AND date = ?", (person_id, ds)
                        ).fetchone()
                        if not has_any:
                            conn.execute(
                                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                                (person_id, ds, permiso["id"]),
                            )
                        day += timedelta(days=1)
        filled = set()
        for day in range(1, last_day + 1):
            date = f"{year:04d}-{month:02d}-{day:02d}"
            count = conn.execute(
                "SELECT COUNT(*) AS c FROM assignments WHERE person_id = ? AND date = ?",
                (person_id, date),
            ).fetchone()["c"]
            if count == 0:
                if check_off_run_set(conn, person_id, date, "libre"):
                    continue
                conn.execute(
                    "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                    (person_id, date, libre["id"]),
                )
                filled.add(date)
        noche_rows = conn.execute(
            "SELECT a.date FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date >= ? AND a.date < ? AND s.shift_group = 'noche'",
            (person_id, start, end),
        ).fetchall()

        def fill_descanso(conn, person_id, date):
            cur = conn.execute(
                "UPDATE assignments SET shift_id = ? "
                "WHERE person_id = ? AND date = ? AND shift_id = ?",
                (descanso_id, person_id, date, libre["id"]),
            )
            if cur.rowcount:
                return
            descanso_on_asueto(conn, person_id, date, descanso_id)

        for row in noche_rows:
            next_date = datetime.strptime(row["date"], "%Y-%m-%d") + timedelta(days=1)
            nxt = next_date.strftime("%Y-%m-%d")
            if start <= nxt < end:
                fill_descanso(conn, person_id, nxt)
        last_day_date = f"{year:04d}-{month:02d}-{last_day:02d}"
        if conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'noche'",
            (person_id, last_day_date),
        ).fetchone():
            next_first = (datetime.strptime(last_day_date, "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
            fill_descanso(conn, person_id, next_first)
        prev_last = (datetime.strptime(start, "%Y-%m-%d") - timedelta(days=1)).strftime("%Y-%m-%d")
        if conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'noche'",
            (person_id, prev_last),
        ).fetchone():
            month_first = f"{year:04d}-{month:02d}-01"
            fill_descanso(conn, person_id, month_first)
        def fill_span_shift(span_id):
            first = conn.execute(
                "SELECT MIN(a.date) AS d FROM assignments a WHERE a.person_id = ? "
                "AND a.date >= ? AND a.date < ? AND a.shift_id = ?",
                (person_id, start, end, span_id),
            ).fetchone()
            if not first or not first["d"]:
                return
            sd = datetime.strptime(first["d"], "%Y-%m-%d")
            smax = min(sd + timedelta(days=20), datetime.strptime(end, "%Y-%m-%d") - timedelta(days=1))
            day = sd
            while day <= smax:
                ds = day.strftime("%Y-%m-%d")
                row_off = conn.execute(
                    "SELECT a.id FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'libre'",
                    (person_id, ds),
                ).fetchone()
                if row_off:
                    conn.execute("UPDATE assignments SET shift_id = ? WHERE id = ?", (span_id, row_off["id"]))
                else:
                    # el asueto se conserva y la vacación va encima: si no, el día quedaba sin rellenar
                    groups = {
                        r["shift_group"]
                        for r in conn.execute(
                            "SELECT s.shift_group FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                            "WHERE a.person_id = ? AND a.date = ?",
                            (person_id, ds),
                        )
                    }
                    if groups <= {"asueto"}:
                        conn.execute(
                            "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                            (person_id, ds, span_id),
                        )
                day += timedelta(days=1)

        vacacion = conn.execute("SELECT id FROM shifts WHERE shift_group = 'vacacion' LIMIT 1").fetchone()
        if vacacion:
            fill_span_shift(vacacion["id"])
        # No trabajado y Permiso se extienden igual: desde cada marca hasta la siguiente del mismo tipo
        # (esa cierra la racha y no abre otra) o hasta un turno de Mañana/Tarde/Noche.
        for span_group in ("notrabajado", "permiso", "promocion"):
            extend_marker_run(conn, person_id, start, end, span_group)
        conn.commit()
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


@api.post("/api/assignments/settask")
def set_task():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    date = data.get("date")
    task = str(data.get("task", "")).strip().upper()
    year = data.get("year")
    month = data.get("month")
    group = task_group(task)
    if not group:
        return jsonify({"error": "Asignación desconocida"}), 400
    if not person_id or not date:
        return jsonify({"error": "person_id y date son obligatorios"}), 400
    conn = get_db()
    try:
        task = fg_on_weekend_or_asueto(conn, person_id, date, task)
        rows = conn.execute(
            "SELECT a.id, s.shift_group, s.is_off, a.task FROM assignments a "
            "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date = ?",
            (person_id, date),
        ).fetchall()
        work = [r for r in rows if not r["is_off"] and r["shift_group"] not in ("asueto", "incapacidad", "permiso")]
        if not work:
            # en un día de un cambio la asignación solo dice de qué iba: no devuelve el turno que se dio
            if in_swap(conn, person_id, date):
                if not rows:
                    return jsonify({"error": "Ese día no tiene turno: pon primero el turno y luego la asignación"}), 400
                host = rows[0]
                nuevo = "" if (host["task"] or "").strip().upper() == task else task
                conn.execute("UPDATE assignments SET task = ? WHERE id = ?", (nuevo, host["id"]))
                conn.commit()
                return jsonify(dump_state(conn, year, month))
            # día vacío normal: la letra pinta el turno de su grupo, como siempre
            shift_row = conn.execute(
                "SELECT id FROM shifts WHERE shift_group = ? AND is_off = 0 LIMIT 1",
                (group,),
            ).fetchone()
            if not shift_row:
                return jsonify({"error": f"No hay turno de {GROUP_NAMES[group]} configurado"}), 400
            conflict = night_day_conflict(conn, person_id, date, group)
            if conflict:
                return jsonify({"error": conflict}), 400
            if group in ("mañana", "tarde", "noche"):
                for r in rows:
                    if r["is_off"] and r["shift_group"] in ("libre", "descanso"):
                        conn.execute("DELETE FROM assignments WHERE id = ?", (r["id"],))
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
                (person_id, date, shift_row["id"], task),
            )
            descanso_after_night(conn, person_id, date, group)
            conn.commit()
            return jsonify(dump_state(conn, year, month))
        match = [r for r in work if r["shift_group"] == group]
        if not match:
            # en un día de un cambio la letra es solo una nota de qué iba el turno: se escribe en el
            # turno que quedó y no se añade otro (si no, una A sobre la Tarde dejaba el día «A/REL»)
            if in_swap(conn, person_id, date):
                host = work[-1]
                nuevo = "" if (host["task"] or "").strip().upper() == task else task
                conn.execute("UPDATE assignments SET task = ? WHERE id = ?", (nuevo, host["id"]))
                conn.commit()
                return jsonify(dump_state(conn, year, month))
            # Asignación de otro turno (p. ej. REL en una Mañana): se añade ese turno y el día queda Mañana/Tarde
            if len(work) >= 2:
                return jsonify({"error": "Máximo 2 turnos por día"}), 400
            if {work[0]["shift_group"], group} == {"tarde", "noche"}:
                return jsonify({"error": "Tarde y Noche no se pueden combinar"}), 400
            conflict = night_day_conflict(conn, person_id, date, group)
            if conflict:
                return jsonify({"error": conflict}), 400
            shift_row = conn.execute(
                "SELECT id FROM shifts WHERE shift_group = ? AND is_off = 0 LIMIT 1", (group,)
            ).fetchone()
            if not shift_row:
                return jsonify({"error": f"No hay turno de {GROUP_NAMES[group]} configurado"}), 400
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
                (person_id, date, shift_row["id"], task),
            )
            descanso_after_night(conn, person_id, date, group)
            conn.commit()
            return jsonify(dump_state(conn, year, month))
        if (match[0]["task"] or "").strip().upper() == task:
            if len(work) > 1 and match[0]["id"] != work[0]["id"]:
                # es el turno que acompaña (se añadió después, p. ej. la Tarde del REL): se quita entero
                conn.execute("DELETE FROM assignments WHERE id = ?", (match[0]["id"],))
                if match[0]["shift_group"] == "noche":
                    drop_descanso_after_night(conn, person_id, date)
            else:
                conn.execute("UPDATE assignments SET task = '' WHERE id = ?", (match[0]["id"],))
            conn.commit()
            return jsonify(dump_state(conn, year, month))
        conn.execute("UPDATE assignments SET task = ? WHERE id = ?", (task, match[0]["id"]))
        conn.commit()
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


@api.post("/api/assignments/togglelead")
def toggle_lead():
    data = request.get_json(silent=True) or {}
    person_id = data.get("person_id")
    date = data.get("date")
    group = data.get("group")
    year = data.get("year")
    month = data.get("month")
    if not person_id or not date:
        return jsonify({"error": "person_id y date son obligatorios"}), 400
    conn = get_db()
    try:
        rows = conn.execute(
            "SELECT a.id, s.shift_group, s.is_off FROM assignments a "
            "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date = ?",
            (person_id, date),
        ).fetchall()
        work = [r for r in rows if not r["is_off"] and r["shift_group"] not in ("asueto", "incapacidad", "permiso")]
        if not work:
            return jsonify({"error": "No hay turno de trabajo ese día"}), 400
        target = None
        if group:
            target = next((r for r in work if r["shift_group"] == group), None)
            if not target:
                return jsonify({"error": f"No hay turno de {GROUP_NAMES.get(group, group)} ese día"}), 400
        else:
            if len(work) > 1:
                return jsonify({"error": "Ese día tiene 2 turnos: selecciona una asignación (A/REL/I…) para indicar en cuál"}), 400
            target = work[0]
        row = conn.execute("SELECT is_lead FROM assignments WHERE id = ?", (target["id"],)).fetchone()
        new_value = 0 if row["is_lead"] else 1
        conn.execute("UPDATE assignments SET is_lead = ? WHERE id = ?", (new_value, target["id"]))
        conn.commit()
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


@api.put("/api/assignments/<int:assignment_id>")
def update_assignment(assignment_id):
    data = request.get_json(silent=True) or {}
    conn = get_db()
    try:
        row = conn.execute("SELECT * FROM assignments WHERE id = ?", (assignment_id,)).fetchone()
        if not row:
            return jsonify({"error": "Asignación no encontrada"}), 404
        shift_id = data.get("shift_id", row["shift_id"])
        if not conn.execute("SELECT 1 FROM shifts WHERE id = ?", (shift_id,)).fetchone():
            return jsonify({"error": "Turno no encontrado"}), 404
        shift = conn.execute("SELECT * FROM shifts WHERE id = ?", (shift_id,)).fetchone()
        conflict = night_day_conflict(conn, row["person_id"], row["date"], shift["shift_group"])
        if conflict:
            return jsonify({"error": conflict}), 400
        task = fg_on_weekend_or_asueto(conn, row["person_id"], row["date"], str(data.get("task", row["task"])).strip().upper())
        conn.execute(
            "UPDATE assignments SET shift_id = ?, task = ?, custom_start = ?, custom_end = ?, is_lead = ? WHERE id = ?",
            (
                shift_id,
                task,
                data.get("custom_start", row["custom_start"]) or None,
                data.get("custom_end", row["custom_end"]) or None,
                1 if data.get("is_lead") else 0,
                assignment_id,
            ),
        )
        if shift_id != row["shift_id"]:
            descanso_after_night(conn, row["person_id"], row["date"], shift["shift_group"])
        conn.commit()
        row = conn.execute("SELECT * FROM assignments WHERE id = ?", (assignment_id,)).fetchone()
        return jsonify(dict(row))
    finally:
        conn.close()


@api.delete("/api/assignments/<int:assignment_id>")
def delete_assignment(assignment_id):
    conn = get_db()
    try:
        row = conn.execute(
            "SELECT a.person_id, a.date, s.shift_group FROM assignments a JOIN shifts s ON s.id = a.shift_id WHERE a.id = ?",
            (assignment_id,),
        ).fetchone()
        conn.execute("DELETE FROM assignments WHERE id = ?", (assignment_id,))
        if row and row["shift_group"] == "noche":
            drop_descanso_after_night(conn, row["person_id"], row["date"])
        conn.commit()
        return jsonify({"ok": True})
    finally:
        conn.close()


def _export_name(fallback):
    raw = request.args.get("name", "")
    cleaned = re.sub(r"[^\w\- ]", "_", raw).strip().replace(" ", "_")
    cleaned = re.sub(r"_+", "_", cleaned).strip("_")[:60]
    return cleaned or fallback


@api.get("/api/export/json")
def export_json():
    conn = get_db()
    try:
        # copia completa: también el historial de cambios de turno (antes solo iban los pendientes)
        payload = {"version": 1, **dump_state(conn, all_swaps=True)}
    finally:
        conn.close()
    body = json.dumps(payload, ensure_ascii=False, indent=2)
    return Response(
        body,
        mimetype="application/json",
        headers={"Content-Disposition": f"attachment; filename=shifter_{_export_name('export')}.json"},
    )


# --- Plan de una persona (.shifter): se comparte para usar la app sin PC ---
# Solo lleva lo de esa persona: su nombre y color, los turnos, sus días, sus cambios (con el nombre de la otra
# persona del cambio), su saldo de horas y las opciones del calendario. No van apodos, emojis, fichas,
# el token del bot ni los planes de los demás.
PLAN_FORMAT = "shifter-plan"
PLAN_SETTINGS = {
    "first_day", "show_week_of_month", "show_week_hours", "highlight_weekends", "weekly_hours_target",
    "weekend_border_color", "weekend_letter_color", "pay_day", "meeting_day", "show_adjacent_days", "export_tasks",
    "finance_enabled", "asuetos_nacionales",
}


def plan_finance(settings, person_id):
    """Tarifas de Finanzas con solo los aumentos de esa persona (los de los demás no van en su plan)."""
    try:
        fin = json.loads(settings.get("finance") or "{}")
    except ValueError:
        return None
    if not isinstance(fin, dict) or not fin:
        return None
    people = fin.get("people") if isinstance(fin.get("people"), dict) else {}
    fin["people"] = {str(person_id): people[str(person_id)]} if str(person_id) in people else {}
    return json.dumps(fin, ensure_ascii=False)


def build_plan(conn, person_id):
    person = conn.execute("SELECT id, name, color FROM people WHERE id = ?", (person_id,)).fetchone()
    if not person:
        return None
    full = dump_state(conn, all_swaps=True)
    names = {p["id"]: p["name"] for p in full["people"]}
    swaps = []
    for sw in full["swaps"]:
        if person_id not in (sw["person_a"], sw["person_b"]):
            continue
        sw = dict(sw)
        other = sw["person_b"] if sw["person_a"] == person_id else sw["person_a"]
        sw["other_name"] = names.get(other, "") if other != person_id else ""
        swaps.append(sw)
    # asuetos: son de todo el equipo; van todos aunque a esta persona le falte alguno
    asueto_ids = {s["id"] for s in full["shifts"] if s.get("shift_group") == "asueto"}
    mine = {a["date"] for a in full["assignments"] if a["person_id"] == person_id and a["shift_id"] in asueto_ids}
    missing_asuetos = []
    if asueto_ids:
        aid = min(asueto_ids)
        for i, day in enumerate(sorted({a["date"] for a in full["assignments"] if a["shift_id"] in asueto_ids} - mine)):
            missing_asuetos.append({"id": -(i + 1), "person_id": person_id, "date": day, "shift_id": aid, "task": "",
                                    "custom_start": None, "custom_end": None, "is_lead": 0})
    return {
        "format": PLAN_FORMAT,
        "version": 1,
        "exported_at": datetime.now().strftime("%Y-%m-%d %H:%M"),
        "person_id": person_id,
        "settings": {
            **{k: v for k, v in full["settings"].items()
               if k in PLAN_SETTINGS or re.match(r"^(pay_day|meeting_day)_\d{4}-\d{2}$", k)},
            **({"finance": fin} if (fin := plan_finance(full["settings"], person_id)) else {}),
        },
        "shifts": full["shifts"],
        "people": [{"id": person["id"], "name": person["name"], "color": person["color"], "is_primary": 1}],
        "assignments": [a for a in full["assignments"] if a["person_id"] == person_id] + missing_asuetos,
        "swaps": swaps,
        "manual_changes": [m for m in full["manual_changes"] if m["person_id"] == person_id],
        "balance": [b for b in full["balance"] if b["person_id"] == person_id],
    }


@api.get("/api/export/plan")
def export_plan():
    person_id = request.args.get("person_id", type=int)
    conn = get_db()
    try:
        plan = build_plan(conn, person_id) if person_id else None
    finally:
        conn.close()
    if not plan:
        return jsonify({"error": "Persona no encontrada"}), 404
    safe = re.sub(r"[^A-Za-z0-9_-]+", "_", plan["people"][0]["name"]).strip("_") or "plan"
    # cifrado: la app lo abre, pero no se lee con un editor ni en la vista previa de un chat
    body = plan_crypto.encrypt(json.dumps(plan, ensure_ascii=False, separators=(",", ":")))
    return Response(
        body,
        mimetype="application/octet-stream",
        headers={"Content-Disposition": f"attachment; filename=plan_{safe}_{date.today().isoformat()}.shifter"},
    )


@api.get("/api/coverage")
def coverage():
    """Días pintados por mes de un año, para el mapa de calor del selector de meses: los mismos días que
    cuenta el número junto a la persona en la barra lateral (fechas distintas con algo puesto, asuetos incluidos)."""
    person_id = request.args.get("person_id", type=int)
    year = request.args.get("year", type=int)
    if not person_id or not year:
        return jsonify({"error": "person_id y year son obligatorios"}), 400
    conn = get_db()
    try:
        rows = conn.execute(
            "SELECT DISTINCT date FROM assignments WHERE person_id = ? AND date >= ? AND date < ?",
            (person_id, f"{year:04d}-01-01", f"{year + 1:04d}-01-01"),
        ).fetchall()
    finally:
        conn.close()
    months = [0] * 12
    for r in rows:
        months[int(r["date"][5:7]) - 1] += 1
    return jsonify({"year": year, "months": months, "days": [calendar.monthrange(year, m)[1] for m in range(1, 13)]})


@api.get("/api/finance/salary")
def finance_salary():
    """Salario aproximado de un pago (por defecto el próximo) con su desglose."""
    person_id = request.args.get("person_id", type=int)
    pay = request.args.get("pay", "")
    y = m = None
    if re.match(r"^\d{4}-\d{2}$", pay):
        y, m = int(pay[:4]), int(pay[5:])
        if not 1 <= m <= 12:
            return jsonify({"error": "Mes inválido"}), 400
    conn = get_db()
    try:
        if not person_id or not conn.execute("SELECT 1 FROM people WHERE id = ?", (person_id,)).fetchone():
            return jsonify({"error": "Persona no encontrada"}), 404
        return jsonify(finance.compute_db(conn, person_id, y, m))
    finally:
        conn.close()


@api.get("/api/finance/year")
def finance_year():
    """Los doce pagos del año sumados por concepto (vista anual de Finanzas)."""
    person_id = request.args.get("person_id", type=int)
    year = request.args.get("year", type=int) or date.today().year
    if not 1900 <= year <= 2999:
        return jsonify({"error": "Año inválido"}), 400
    conn = get_db()
    try:
        if not person_id or not conn.execute("SELECT 1 FROM people WHERE id = ?", (person_id,)).fetchone():
            return jsonify({"error": "Persona no encontrada"}), 404
        return jsonify(finance.compute_year_db(conn, person_id, year))
    finally:
        conn.close()


@api.get("/api/export/csv")
def export_csv():
    conn = get_db()
    try:
        rows = conn.execute(
            "SELECT p.name AS persona, a.date AS fecha, s.name AS turno, a.task AS tarea, "
            "COALESCE(a.custom_start, s.start_time) AS inicio, COALESCE(a.custom_end, s.end_time) AS fin "
            "FROM assignments a "
            "JOIN people p ON p.id = a.person_id "
            "JOIN shifts s ON s.id = a.shift_id "
            "ORDER BY a.date, p.name"
        )
        buffer = io.StringIO()
        writer = csv.writer(buffer, delimiter=";")
        writer.writerow(["persona", "fecha", "turno", "tarea", "inicio", "fin"])
        for row in rows:
            writer.writerow([row["persona"], row["fecha"], row["turno"], row["tarea"], row["inicio"], row["fin"]])
    finally:
        conn.close()
    body = "\ufeff" + buffer.getvalue()
    return Response(
        body,
        mimetype="text/csv; charset=utf-8",
        headers={"Content-Disposition": f"attachment; filename=shifter_{_export_name('asignaciones')}.csv"},
    )


@api.get("/api/export/sqlite")
def export_sqlite():
    # copia sin el token del bot de Telegram: quien la reciba no puede controlar el bot
    fd, tmp_path = tempfile.mkstemp(suffix=".db")
    os.close(fd)
    src = sqlite3.connect(DB_PATH)
    dst = sqlite3.connect(tmp_path)
    try:
        src.backup(dst)
        dst.execute("UPDATE settings SET value = '' WHERE key = 'telegram_bot_token'")
        dst.commit()
        dst.execute("VACUUM")  # que el token borrado no quede en páginas libres del archivo
    finally:
        dst.close()
        src.close()
    with open(tmp_path, "rb") as f:
        data = f.read()
    os.remove(tmp_path)
    return Response(
        data,
        mimetype="application/octet-stream",
        headers={"Content-Disposition": f"attachment; filename=shifter_{_export_name('backup')}.db"},
    )


@api.post("/api/import/json")
def import_json():
    file = request.files.get("file")
    if not file:
        return jsonify({"error": "Falta el archivo"}), 400
    try:
        data = json.loads(file.read().decode("utf-8"))
        shifts = data.get("shifts")
        people = data.get("people")
        assignments = data.get("assignments")
        if not isinstance(shifts, list) or not isinstance(people, list) or not isinstance(assignments, list):
            return jsonify({"error": "El JSON no tiene el formato esperado"}), 400
    except (ValueError, UnicodeDecodeError):
        return jsonify({"error": "No se pudo leer el JSON"}), 400
    conn = get_db()
    try:
        conn.execute("DELETE FROM assignments")
        conn.execute("DELETE FROM people")
        conn.execute("DELETE FROM shifts")
        for shift in shifts:
            conn.execute(
                "INSERT INTO shifts (id, name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                (shift.get("id"), shift.get("name", ""), shift.get("abbr", ""),
                 safe_color(shift.get("color"), "#888888"), shift.get("start_time"), shift.get("end_time"),
                 shift.get("sort_order", 0), 1 if shift.get("is_off") else 0,
                 shift.get("shift_group", "")),
            )
        for person in people:
            cur = conn.execute(
                "INSERT INTO people (id, name, color, is_primary, emoji, nick, pinned, pin_order) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                (person.get("id"), person.get("name", ""), safe_color(person.get("color"), "#4da3ff"),
                 1 if person.get("is_primary") else 0, person.get("emoji", ""), person.get("nick", ""),
                 1 if person.get("pinned") else 0, person.get("pin_order", 0)),
            )
            save_user(conn, cur.lastrowid, person)
        for assignment in assignments:
            conn.execute(
                "INSERT INTO assignments (id, person_id, date, shift_id, task, custom_start, custom_end, is_lead) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                (assignment.get("id"), assignment.get("person_id"), assignment.get("date"),
                 assignment.get("shift_id"), assignment.get("task", ""),
                 assignment.get("custom_start"), assignment.get("custom_end"),
                 1 if assignment.get("is_lead") else 0),
            )
        # cambios de turno y saldo: se restauran con sus ids (las asignaciones conservan los suyos)
        conn.execute("DELETE FROM swaps")
        conn.execute("DELETE FROM balance")
        swap_ids = set()
        for sw in data.get("swaps") or []:
            if not isinstance(sw, dict) or not sw.get("person_a") or not sw.get("person_b"):
                continue
            conn.execute(
                "INSERT INTO swaps (id, person_a, person_b, ids_a, ids_b, status, created_at, exception, note, option, "
                "targets, prev, reason, minutes) VALUES (?, ?, ?, ?, ?, ?, COALESCE(?, datetime('now', 'localtime')), ?, ?, ?, ?, ?, ?, ?)",
                (sw.get("id"), sw["person_a"], sw["person_b"], json.dumps(sw.get("ids_a") or []), json.dumps(sw.get("ids_b") or []),
                 sw.get("status") or "pendiente", sw.get("created_at"), 1 if sw.get("exception") else 0, sw.get("note") or "",
                 sw.get("option") or "", json.dumps(sw.get("targets") or []), json.dumps(sw.get("prev") or []),
                 str(sw.get("reason") or "")[:300], int(sw.get("minutes") or 0)),
            )
            swap_ids.add(sw.get("id"))
        for b in data.get("balance") or []:
            if isinstance(b, dict) and b.get("person_id") and b.get("date") and b.get("minutes"):
                conn.execute(
                    "INSERT INTO balance (person_id, date, minutes, reason, swap_id) VALUES (?, ?, ?, ?, ?)",
                    (b["person_id"], b["date"], int(b["minutes"]), str(b.get("reason") or "")[:300],
                     b.get("swap_id") if b.get("swap_id") in swap_ids else None),
                )
        if data.get("settings"):
            for key, value in data["settings"].items():
                if key in ALLOWED_SETTINGS:
                    set_setting(conn, key, value)

        conn.commit()
        return jsonify(dump_state(conn))
    except sqlite3.Error:
        conn.rollback()
        return jsonify({"error": "El JSON contiene datos inválidos"}), 400
    finally:
        conn.close()


@api.post("/api/import/csv")
def import_csv():
    file = request.files.get("file")
    if not file:
        return jsonify({"error": "Falta el archivo"}), 400
    try:
        text = file.read().decode("utf-8-sig")
        reader = csv.DictReader(io.StringIO(text), delimiter=";")
    except (ValueError, UnicodeDecodeError):
        return jsonify({"error": "No se pudo leer el CSV"}), 400
    conn = get_db()
    try:
        person_ids = {row["name"]: row["id"] for row in conn.execute("SELECT id, name FROM people")}
        shift_ids = {row["name"]: row["id"] for row in conn.execute("SELECT id, name FROM shifts")}
        order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) AS o FROM shifts").fetchone()["o"]
        added = 0
        for row in reader:
            name = (row.get("persona") or "").strip()
            turno = (row.get("turno") or "").strip()
            fecha = (row.get("fecha") or "").strip()
            if not name or not turno or not fecha:
                continue
            if name not in person_ids:
                color = PERSON_COLORS[len(person_ids) % len(PERSON_COLORS)]
                cur = conn.execute(
                    "INSERT INTO people (name, color, is_primary) VALUES (?, ?, 0)", (name, color)
                )
                person_ids[name] = cur.lastrowid
            if turno not in shift_ids:
                order += 1
                color = PERSON_COLORS[(len(shift_ids) + 2) % len(PERSON_COLORS)]
                cur = conn.execute(
                    "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off) "
                    "VALUES (?, ?, ?, ?, ?, ?, 0)",
                    (turno, turno[0].upper(), color, row.get("inicio") or None,
                     row.get("fin") or None, order),
                )
                shift_ids[turno] = cur.lastrowid
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task, custom_start, custom_end) "
                "VALUES (?, ?, ?, ?, ?, ?)",
                (person_ids[name], fecha, shift_ids[turno], (row.get("tarea") or "").strip(),
                 row.get("inicio") or None, row.get("fin") or None),
            )
            added += 1
        sync_users(conn)
        conn.commit()
        return jsonify({"added": added, **dump_state(conn)})
    except sqlite3.Error:
        conn.rollback()
        return jsonify({"error": "El CSV contiene datos inválidos"}), 400
    finally:
        conn.close()


@api.post("/api/import/sqlite")
def import_sqlite():
    file = request.files.get("file")
    if not file:
        return jsonify({"error": "Falta el archivo"}), 400
    temp = tempfile.NamedTemporaryFile(suffix=".db", delete=False)
    file.save(temp.name)
    temp.close()
    try:
        probe = sqlite3.connect(temp.name)
        tables = {
            row[0]
            for row in probe.execute("SELECT name FROM sqlite_master WHERE type = 'table'")
        }
        required = {"settings", "shifts", "people", "assignments"}
        if not required.issubset(tables):
            probe.close()
            return jsonify({"error": "El archivo no es una base de datos de Shifter"}), 400
        if probe.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            probe.close()
            return jsonify({"error": "El archivo está dañado"}), 400
        # triggers y vistas ajenos fuera: una base preparada no debe ejecutar SQL propio al usarla
        # (los de sincronización se vuelven a crear abajo con init_sync)
        for kind, name in probe.execute("SELECT type, name FROM sqlite_master WHERE type IN ('trigger', 'view')").fetchall():
            probe.execute(f'DROP {"TRIGGER" if kind == "trigger" else "VIEW"} IF EXISTS "{name.replace(chr(34), chr(34) * 2)}"')
        # el token del bot es de esta PC: se conserva el actual, nunca el que traiga el archivo
        cur = sqlite3.connect(DB_PATH)
        try:
            row = cur.execute("SELECT value FROM settings WHERE key = 'telegram_bot_token'").fetchone()
        finally:
            cur.close()
        probe.execute("DELETE FROM settings WHERE key = 'telegram_bot_token'")
        probe.execute("INSERT INTO settings (key, value) VALUES ('telegram_bot_token', ?)", (row[0] if row else "",))
        probe.commit()
        probe.close()
        shutil.copyfile(temp.name, DB_PATH)
        init_db()  # migra copias antiguas (columnas nuevas, tabla users)
        from sync import init_sync

        conn = get_db()
        init_sync(conn)  # la base importada no trae las marcas de sincronización
        conn.close()
        return jsonify({"ok": True})
    except sqlite3.Error:
        return jsonify({"error": "El archivo no es una base de datos válida"}), 400
    finally:
        try:
            os.remove(temp.name)
        except OSError:
            pass
