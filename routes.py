import calendar
import csv
import io
import json
import os
import shutil
import sqlite3
import tempfile
from collections import defaultdict
from datetime import date, datetime, timedelta

from flask import Blueprint, Response, jsonify, request, send_file

from database import DB_PATH, get_db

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
}

TASK_GROUPS = {
    "mañana": ["A", "B", "E", "F", "G", "H", "MT", "PR", "FG", "CE", "HD", "CD"],
    "tarde": ["REL"],
    "noche": ["I", "J", "K"],
}
GROUP_NAMES = {"mañana": "Día (Mañana)", "tarde": "Tarde", "noche": "Noche"}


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


def to_minutes(value):
    if not value:
        return None
    hours, minutes = value.split(":")
    return int(hours) * 60 + int(minutes)


def night_day_conflict(conn, person_id, date, shift_group):
    if shift_group not in ("mañana", "noche"):
        return None
    day = datetime.strptime(date, "%Y-%m-%d")
    if shift_group == "mañana":
        prev = (day - timedelta(days=1)).strftime("%Y-%m-%d")
        if conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'noche'",
            (person_id, prev),
        ).fetchone():
            return "No se puede colocar: el día anterior hubo Noche (sumaría 24h)"
    else:
        nxt = (day + timedelta(days=1)).strftime("%Y-%m-%d")
        if conn.execute(
            "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.shift_group = 'mañana'",
            (person_id, nxt),
        ).fetchone():
            return "No se puede colocar: al día siguiente hay Mañana (sumaría 24h)"
    return None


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


def dump_state(conn, year=None, month=None):
    settings = {row["key"]: row["value"] for row in conn.execute("SELECT * FROM settings")}
    shifts = [dict(row) for row in conn.execute("SELECT * FROM shifts ORDER BY sort_order, id")]
    people = [dict(row) for row in conn.execute("SELECT * FROM people ORDER BY is_primary DESC, name")]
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
        swap["details"] = resolve_swap_details(conn, row)
        dates = [x["date"] for x in swap["details"]["a"] + swap["details"]["b"]]
        in_month = False
        if year and month and dates:
            start, end = month_bounds(year, month)
            in_month = any(start <= d < end for d in dates)
        if row["status"] == "pendiente" or in_month:
            swaps.append(swap)
    return {
        "settings": settings,
        "shifts": shifts,
        "people": people,
        "assignments": assignments,
        "swaps": swaps,
    }


@api.get("/api/state")
def state():
    year = request.args.get("year", type=int)
    month = request.args.get("month", type=int)
    conn = get_db()
    try:
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


@api.get("/api/stats")
def stats_all():
    conn = get_db()
    try:
        return jsonify(
            {
                "shifts": [dict(row) for row in conn.execute("SELECT * FROM shifts ORDER BY sort_order, id")],
                "people": [dict(row) for row in conn.execute("SELECT * FROM people ORDER BY is_primary DESC, name")],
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
            if key not in ALLOWED_SETTINGS:
                continue
            conn.execute(
                "INSERT INTO settings (key, value) VALUES (?, ?) "
                "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                (key, str(value)),
            )
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


def shift_payload(data):
    return {
        "name": str(data.get("name", "")).strip(),
        "abbr": str(data.get("abbr", "")).strip()[:2],
        "color": str(data.get("color", "#888888")),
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
        conn.execute(
            "UPDATE shifts SET name = ?, abbr = ?, color = ?, start_time = ?, end_time = ?, is_off = ? "
            "WHERE id = ?",
            (payload["name"], payload["abbr"] or payload["name"][0].upper(), payload["color"],
             payload["start_time"], payload["end_time"], payload["is_off"], shift_id),
        )
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.delete("/api/shifts/<int:shift_id>")
def delete_shift(shift_id):
    conn = get_db()
    try:
        conn.execute("DELETE FROM shifts WHERE id = ?", (shift_id,))
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


def person_payload(data):
    return {
        "name": str(data.get("name", "")).strip(),
        "color": str(data.get("color", "#4da3ff")),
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
        if payload["is_primary"]:
            conn.execute("UPDATE people SET is_primary = 0")
        cur = conn.execute(
            "INSERT INTO people (name, color, is_primary, emoji, nick) VALUES (?, ?, ?, ?, ?)",
            (payload["name"], payload["color"], payload["is_primary"], payload["emoji"], payload["nick"]),
        )
        conn.commit()
        return jsonify(dump_state(conn)), 201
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
        if payload["is_primary"]:
            conn.execute("UPDATE people SET is_primary = 0")
        conn.execute(
            "UPDATE people SET name = ?, color = ?, is_primary = ?, emoji = ?, nick = ? WHERE id = ?",
            (payload["name"], payload["color"], payload["is_primary"], payload["emoji"], payload["nick"], person_id),
        )
        conn.commit()
        return jsonify(dump_state(conn))
    finally:
        conn.close()


@api.delete("/api/people/<int:person_id>")
def delete_person(person_id):
    conn = get_db()
    try:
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
        cur = conn.execute(
            "INSERT INTO assignments (person_id, date, shift_id, task, custom_start, custom_end) "
            "VALUES (?, ?, ?, ?, ?, ?)",
            (person_id, date, shift_id, str(data.get("task", "")).strip(),
             data.get("custom_start") or None, data.get("custom_end") or None),
        )
        conn.commit()
        row = conn.execute("SELECT * FROM assignments WHERE id = ?", (cur.lastrowid,)).fetchone()
        return jsonify(dict(row)), 201
    finally:
        conn.close()


def apply_asueto_global(conn, date):
    asueto_shift = conn.execute(
        "SELECT id FROM shifts WHERE shift_group = 'asueto' LIMIT 1"
    ).fetchone()
    if not asueto_shift:
        return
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
            "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
            (p["id"], date, asueto_shift["id"]),
        )


def remove_asueto_global(conn, date):
    conn.execute(
        "DELETE FROM assignments WHERE date = ? AND shift_id IN "
        "(SELECT id FROM shifts WHERE shift_group = 'asueto')",
        (date,),
    )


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
            conn.execute("DELETE FROM assignments WHERE person_id = ? AND date = ?", (person_id, date))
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
        if shift["shift_group"] == "asueto":
            asueto_rows = [a for a in existing if a["shift_group"] == "asueto"]
            if asueto_rows:
                remove_asueto_global(conn, date)
                conn.commit()
                return jsonify(dump_state(conn))
            apply_asueto_global(conn, date)
            conn.commit()
            return jsonify(dump_state(conn))
        existing = [a for a in existing if a["shift_group"] != "asueto"]
        same = [a for a in existing if a["shift_id"] == shift_id]
        if same:
            conn.execute("DELETE FROM assignments WHERE id = ?", (same[0]["aid"],))
            conn.commit()
            return jsonify(dump_state(conn))
        if shift["is_off"]:
            if check_off_run_set(conn, person_id, date):
                return jsonify({"error": "No puede haber 4 libres seguidos (incluye descanso)"}), 400
            conn.execute("DELETE FROM assignments WHERE person_id = ? AND date = ?", (person_id, date))
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                (person_id, date, shift_id),
            )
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
            "AND shift_id IN (SELECT id FROM shifts WHERE is_off = 1)",
            (person_id, date),
        )
        conn.execute(
            "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
            (person_id, date, shift_id),
        )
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
        year, month, day = (int(part) for part in start_date.split("-"))
        last_day = calendar.monthrange(year, month)[1]
        applied = 0
        cleared = 0
        for index, token in enumerate(tokens):
            token = token.strip().upper()
            if day + index > last_day:
                break
            target = f"{year:04d}-{month:02d}-{day + index:02d}"
            if token in shifts_by_abbr:
                shift_row = conn.execute(
                    "SELECT shift_group, is_off FROM shifts WHERE id = ?", (shifts_by_abbr[token],)
                ).fetchone()
                if shift_row["shift_group"] == "asueto":
                    apply_asueto_global(conn, target)
                    applied += 1
                    continue
            conn.execute(
                "DELETE FROM assignments WHERE person_id = ? AND date = ?", (person_id, target)
            )
            if token in shifts_by_abbr:
                shift_row = conn.execute(
                    "SELECT shift_group, is_off FROM shifts WHERE id = ?", (shifts_by_abbr[token],)
                ).fetchone()
                if shift_row["is_off"] and check_off_run_set(conn, person_id, target):
                    conn.rollback()
                    return jsonify({"error": f"{target}: no puede haber 4 libres seguidos"}), 400
                conflict = night_day_conflict(conn, person_id, target, shift_row["shift_group"] if shift_row else "")
                if conflict:
                    conn.rollback()
                    return jsonify({"error": f"{target}: {conflict}"}), 400
                conn.execute(
                    "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                    (person_id, target, shifts_by_abbr[token]),
                )
                applied += 1
            else:
                cleared += 1
        conn.commit()
        return jsonify({"applied": applied, "cleared": cleared, **dump_state(conn)})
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
            "DELETE FROM assignments WHERE person_id = ? AND date >= ? AND date < ?",
            (person_id, start, end),
        )
        conn.commit()
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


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


def fetch_swap_rows(conn, ids, person_id):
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
        if row["is_off"]:
            return None, "Los cambios deben ser sobre turnos de trabajo (no libre/descanso)"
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


def receiver_conflict(conn, receiver_id, rows_received, rows_given):
    given_by_date = defaultdict(int)
    for r in rows_given:
        given_by_date[r["date"]] += 1
    for r in rows_received:
        work_count = conn.execute(
            "SELECT COUNT(*) AS c FROM assignments a JOIN shifts s ON s.id = a.shift_id "
            "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group != 'asueto'",
            (receiver_id, r["date"]),
        ).fetchone()["c"]
        if work_count - given_by_date[r["date"]] > 0:
            return f"la persona que recibe no está libre el {r['date']}"
    return None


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
    for row in rows:
        if row["is_off"]:
            continue
        if row["shift_group"] == "asueto":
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
        if run >= 5:
            return True
        day += timedelta(days=1)
    return False


def off_day_entries(conn, person_id, dmin, dmax):
    per_date = defaultdict(list)
    rows = conn.execute(
        "SELECT a.id AS aid, a.date, s.is_off FROM assignments a "
        "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date >= ? AND a.date <= ?",
        (person_id, dmin.strftime("%Y-%m-%d"), dmax.strftime("%Y-%m-%d")),
    ).fetchall()
    for row in rows:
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
        if run >= 4:
            return True
        day += timedelta(days=1)
    return False


def check_off_run_set(conn, person_id, date):
    d = datetime.strptime(date, "%Y-%m-%d")
    dmin = d - timedelta(days=10)
    dmax = d + timedelta(days=10)
    per_date = off_day_entries(conn, person_id, dmin, dmax)
    per_date[date] = [(None, 1)]
    run = 0
    day = dmin
    while day <= dmax:
        entries = per_date.get(day.strftime("%Y-%m-%d"), [])
        off = bool(entries) and all(e[1] for e in entries)
        run = run + 1 if off else 0
        if run >= 4:
            return True
        day += timedelta(days=1)
    return False


@api.post("/api/swaps")
def create_swap():
    data = request.get_json(silent=True) or {}
    person_a = data.get("person_a")
    person_b = data.get("person_b")
    ids_a = [int(x) for x in (data.get("ids_a") or []) if x is not None]
    ids_b = [int(x) for x in (data.get("ids_b") or []) if x is not None]
    year = data.get("year")
    month = data.get("month")
    if not person_a or not person_b or person_a == person_b or not ids_a or not ids_b:
        return jsonify({"error": "Datos incompletos para el cambio"}), 400
    if len(ids_a) > 2 or len(ids_b) > 2:
        return jsonify({"error": "Máximo 2 turnos por lado"}), 400
    conn = get_db()
    try:
        rows_a, err = fetch_swap_rows(conn, ids_a, person_a)
        if err:
            return jsonify({"error": err}), 400
        rows_b, err = fetch_swap_rows(conn, ids_b, person_b)
        if err:
            return jsonify({"error": err}), 400
        all_rows = rows_a + rows_b
        today = date.today().isoformat()
        if any(row["date"] < today for row in all_rows):
            return jsonify({"error": "No se pueden usar días pasados"}), 400
        dates = [row["date"] for row in all_rows]
        span = (datetime.strptime(max(dates), "%Y-%m-%d") - datetime.strptime(min(dates), "%Y-%m-%d")).days
        if span > 7:
            return jsonify({"error": "Los turnos del cambio deben estar dentro de 7 días"}), 400
        hours_a = sum(row_hours(row) for row in rows_a)
        hours_b = sum(row_hours(row) for row in rows_b)
        if hours_a > 16 * 60 or hours_b > 16 * 60:
            return jsonify({"error": "Máximo 16h de turnos por lado"}), 400
        if same_swap_check(rows_a, rows_b):
            return jsonify({"error": "Ese cambio no cambia nada: es el mismo turno y horario que ya trabaja"}), 400
        conflict = receiver_conflict(conn, person_b, rows_a, rows_b)
        if conflict:
            return jsonify({"error": f"No puede tomarlo: {conflict}"}), 400
        conflict = receiver_conflict(conn, person_a, rows_b, rows_a)
        if conflict:
            return jsonify({"error": f"No puedes tomarlo: {conflict}"}), 400
        mods_a = swap_mods(rows_a, rows_b)
        mods_b = swap_mods(rows_b, rows_a)
        if swap_streak_violation(conn, person_a, dates, mods_a):
            return jsonify({"error": "La persona que propone sumaría 5 turnos seguidos (la noche cuenta como 2)"}), 400
        if swap_streak_violation(conn, person_b, dates, mods_b):
            return jsonify({"error": "La otra persona sumaría 5 turnos seguidos (la noche cuenta como 2)"}), 400
        if off_run_violation(conn, person_a, dates, mods_a):
            return jsonify({"error": "La persona que propone tendría 4 libres seguidos"}), 400
        if off_run_violation(conn, person_b, dates, mods_b):
            return jsonify({"error": "La otra persona tendría 4 libres seguidos"}), 400
        anchor = min(r["date"] for r in rows_a)
        month_key = datetime.today().strftime("%Y-%m")
        count = conn.execute(
            "SELECT COUNT(*) AS c FROM swaps WHERE person_a = ? "
            "AND status IN ('pendiente', 'aprobado') AND substr(created_at, 1, 7) = ?",
            (person_a, month_key),
        ).fetchone()["c"]
        exception = 1 if count >= 2 else 0
        conn.execute(
            "INSERT INTO swaps (person_a, person_b, ids_a, ids_b, status, exception) "
            "VALUES (?, ?, ?, ?, 'pendiente', ?)",
            (person_a, person_b, json.dumps(ids_a), json.dumps(ids_b), exception),
        )
        conn.commit()
        return jsonify(dump_state(conn, year, month))
    finally:
        conn.close()


@api.post("/api/swaps/suggestions")
def swap_suggestions():
    data = request.get_json(silent=True) or {}
    person_a = data.get("person_a")
    ids_a = [int(x) for x in (data.get("ids_a") or []) if x is not None]
    if not person_a or not ids_a:
        return jsonify({"error": "Faltan datos"}), 400
    conn = get_db()
    try:
        rows_a, err = fetch_swap_rows(conn, ids_a, person_a)
        if err:
            return jsonify({"error": err}), 400
        my_hours = sum(row_hours(row) for row in rows_a)
        anchor = min(row["date"] for row in rows_a)
        d_anchor = datetime.strptime(anchor, "%Y-%m-%d")
        today = datetime.today()
        d_from = max(d_anchor - timedelta(days=7), today)
        d_to = d_anchor + timedelta(days=7)
        people = conn.execute("SELECT * FROM people WHERE id != ?", (person_a,)).fetchall()
        result = []
        for person_b in people:
            rows = conn.execute(
                "SELECT a.id, a.person_id, a.date, a.shift_id, a.custom_start, a.custom_end, "
                "s.shift_group, s.is_off, s.start_time, s.end_time, s.name AS shift_name, s.abbr, s.color "
                "FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                "WHERE a.person_id = ? AND a.date >= ? AND a.date <= ? AND s.is_off = 0 "
                "ORDER BY a.date",
                (person_b["id"], d_from.strftime("%Y-%m-%d"), d_to.strftime("%Y-%m-%d")),
            ).fetchall()
            rows = [dict(row) for row in rows]
            combos = []
            seen = set()
            for row in rows:
                combos.append([row])
            for i in range(len(rows)):
                for j in range(i + 1, len(rows)):
                    combos.append([rows[i], rows[j]])
            valid = []
            for combo in combos:
                key = tuple(sorted(row["id"] for row in combo))
                if key in seen:
                    continue
                seen.add(key)
                combo_hours = sum(row_hours(row) for row in combo)
                if combo_hours <= 0 or combo_hours > 16 * 60:
                    continue
                if same_swap_check(rows_a, combo):
                    continue
                if receiver_conflict(conn, person_b["id"], rows_a, combo):
                    continue
                if receiver_conflict(conn, person_a, combo, rows_a):
                    continue
                dates = [row["date"] for row in rows_a] + [row["date"] for row in combo]
                mods_a = swap_mods(rows_a, combo)
                mods_b = swap_mods(combo, rows_a)
                if swap_streak_violation(conn, person_a, dates, mods_a):
                    continue
                if swap_streak_violation(conn, person_b["id"], dates, mods_b):
                    continue
                if off_run_violation(conn, person_a, dates, mods_a):
                    continue
                if off_run_violation(conn, person_b["id"], dates, mods_b):
                    continue
                valid.append(
                    {
                        "ids": [row["id"] for row in combo],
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
                            for row in combo
                        ],
                        "hours": combo_hours,
                        "compensa": combo_hours == my_hours,
                    }
                )
            valid.sort(key=lambda c: (0 if c["compensa"] else 1, abs(c["hours"] - my_hours), len(c["ids"])))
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
        ids_a = json.loads(row["ids_a"] or "[]")
        ids_b = json.loads(row["ids_b"] or "[]")
        rows_a, err = fetch_swap_rows(conn, ids_a, row["person_a"])
        if err:
            return jsonify({"error": err}), 400
        rows_b, err = fetch_swap_rows(conn, ids_b, row["person_b"])
        if err:
            return jsonify({"error": err}), 400
        dates = [r["date"] for r in rows_a + rows_b]
        conflict = receiver_conflict(conn, row["person_b"], rows_a, rows_b)
        if conflict:
            return jsonify({"error": f"El cambio ya no es válido: {conflict}"}), 400
        conflict = receiver_conflict(conn, row["person_a"], rows_b, rows_a)
        if conflict:
            return jsonify({"error": f"El cambio ya no es válido: {conflict}"}), 400
        mods_a = swap_mods(rows_a, rows_b)
        mods_b = swap_mods(rows_b, rows_a)
        if swap_streak_violation(conn, row["person_a"], dates, mods_a) or swap_streak_violation(conn, row["person_b"], dates, mods_b):
            return jsonify({"error": "El cambio ya no es válido: 5 turnos seguidos"}), 400
        if off_run_violation(conn, row["person_a"], dates, mods_a):
            return jsonify({"error": "El cambio ya no es válido: 4 libres seguidos"}), 400
        if off_run_violation(conn, row["person_b"], dates, mods_b):
            return jsonify({"error": "El cambio ya no es válido: 4 libres seguidos"}), 400
        for r in rows_a:
            conn.execute("UPDATE assignments SET person_id = ? WHERE id = ?", (row["person_b"], r["id"]))
        for r in rows_b:
            conn.execute("UPDATE assignments SET person_id = ? WHERE id = ?", (row["person_a"], r["id"]))
        libre = conn.execute("SELECT id FROM shifts WHERE shift_group = 'libre' LIMIT 1").fetchone()
        libre_id = libre["id"] if libre else None
        if libre_id:
            receive_dates_a = {r["date"] for r in rows_b}
            for r in rows_a:
                if r["date"] in receive_dates_a:
                    continue
                has_work = conn.execute(
                    "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group != 'asueto'",
                    (row["person_a"], r["date"]),
                ).fetchone()
                if not has_work:
                    conn.execute(
                        "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                        (row["person_a"], r["date"], libre_id),
                    )
                if r["shift_group"] == "noche":
                    nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
                    conn.execute(
                        "UPDATE assignments SET shift_id = ? WHERE person_id = ? AND date = ? "
                        "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'descanso')",
                        (libre_id, row["person_a"], nxt),
                    )
            receive_dates_b = {r["date"] for r in rows_a}
            for r in rows_b:
                if r["date"] in receive_dates_b:
                    continue
                has_work = conn.execute(
                    "SELECT 1 FROM assignments a JOIN shifts s ON s.id = a.shift_id "
                    "WHERE a.person_id = ? AND a.date = ? AND s.is_off = 0 AND s.shift_group != 'asueto'",
                    (row["person_b"], r["date"]),
                ).fetchone()
                if not has_work:
                    conn.execute(
                        "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')",
                        (row["person_b"], r["date"], libre_id),
                    )
                if r["shift_group"] == "noche":
                    nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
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
        for r in rows_b:
            if r["shift_group"] == "noche":
                nxt = (datetime.strptime(r["date"], "%Y-%m-%d") + timedelta(days=1)).strftime("%Y-%m-%d")
                conn.execute(
                    "UPDATE assignments SET shift_id = ? WHERE person_id = ? AND date = ? "
                    "AND shift_id IN (SELECT id FROM shifts WHERE shift_group = 'libre')",
                    (descanso_id, row["person_a"], nxt),
                )
        conn.execute(
            "UPDATE swaps SET status = 'aprobado', exception = CASE WHEN ? THEN 1 ELSE exception END "
            "WHERE id = ?",
            (exception, swap_id),
        )
        conn.commit()
        return jsonify({"ok": True, **dump_state(conn)})
    finally:
        conn.close()


@api.delete("/api/swaps/<int:swap_id>")
def delete_swap(swap_id):
    conn = get_db()
    try:
        conn.execute("DELETE FROM swaps WHERE id = ?", (swap_id,))
        conn.commit()
        return jsonify({"ok": True, **dump_state(conn)})
    finally:
        conn.close()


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
        descanso = conn.execute("SELECT id FROM shifts WHERE shift_group = 'descanso' LIMIT 1").fetchone()
        if descanso:
            descanso_id = descanso["id"]
        else:
            order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
            cur = conn.execute(
                "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
                "VALUES ('Descanso', 'D', '#7b8794', NULL, NULL, ?, 1, 'descanso')",
                (order,),
            )
            descanso_id = cur.lastrowid
        start, end = month_bounds(year, month)
        last_day = calendar.monthrange(year, month)[1]
        filled = set()
        for day in range(1, last_day + 1):
            date = f"{year:04d}-{month:02d}-{day:02d}"
            count = conn.execute(
                "SELECT COUNT(*) AS c FROM assignments WHERE person_id = ? AND date = ?",
                (person_id, date),
            ).fetchone()["c"]
            if count == 0:
                if check_off_run_set(conn, person_id, date):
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
        for row in noche_rows:
            next_date = datetime.strptime(row["date"], "%Y-%m-%d") + timedelta(days=1)
            nxt = next_date.strftime("%Y-%m-%d")
            if start <= nxt < end and nxt in filled:
                conn.execute(
                    "UPDATE assignments SET shift_id = ? "
                    "WHERE person_id = ? AND date = ? AND shift_id = ?",
                    (descanso_id, person_id, nxt, libre["id"]),
                )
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
        rows = conn.execute(
            "SELECT a.id, s.shift_group, s.is_off, a.task FROM assignments a "
            "JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date = ?",
            (person_id, date),
        ).fetchall()
        work = [r for r in rows if not r["is_off"] and r["shift_group"] != "asueto"]
        if not work:
            shift_row = conn.execute(
                "SELECT id FROM shifts WHERE shift_group = ? AND is_off = 0 LIMIT 1",
                (group,),
            ).fetchone()
            if not shift_row:
                return jsonify({"error": f"No hay turno de {GROUP_NAMES[group]} configurado"}), 400
            conflict = night_day_conflict(conn, person_id, date, group)
            if conflict:
                return jsonify({"error": conflict}), 400
            conn.execute(
                "INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, ?)",
                (person_id, date, shift_row["id"], task),
            )
            conn.commit()
            return jsonify(dump_state(conn, year, month))
        match = [r for r in work if r["shift_group"] == group]
        if not match:
            others = ", ".join(
                {GROUP_NAMES.get(r["shift_group"], r["shift_group"] or "otro") for r in work}
            )
            return jsonify({"error": f"La asignación {task} es de {GROUP_NAMES[group]}, pero ese día es {others}"}), 400
        if (match[0]["task"] or "").strip().upper() == task:
            conn.execute("DELETE FROM assignments WHERE id = ?", (match[0]["id"],))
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
        work = [r for r in rows if not r["is_off"]]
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
        conn.execute(
            "UPDATE assignments SET shift_id = ?, task = ?, custom_start = ?, custom_end = ?, is_lead = ? WHERE id = ?",
            (
                shift_id,
                str(data.get("task", row["task"])).strip(),
                data.get("custom_start", row["custom_start"]) or None,
                data.get("custom_end", row["custom_end"]) or None,
                1 if data.get("is_lead") else 0,
                assignment_id,
            ),
        )
        conn.commit()
        row = conn.execute("SELECT * FROM assignments WHERE id = ?", (assignment_id,)).fetchone()
        return jsonify(dict(row))
    finally:
        conn.close()


@api.delete("/api/assignments/<int:assignment_id>")
def delete_assignment(assignment_id):
    conn = get_db()
    try:
        conn.execute("DELETE FROM assignments WHERE id = ?", (assignment_id,))
        conn.commit()
        return jsonify({"ok": True})
    finally:
        conn.close()


@api.get("/api/export/json")
def export_json():
    conn = get_db()
    try:
        payload = {"version": 1, **dump_state(conn)}
    finally:
        conn.close()
    body = json.dumps(payload, ensure_ascii=False, indent=2)
    return Response(
        body,
        mimetype="application/json",
        headers={"Content-Disposition": "attachment; filename=shifter_export.json"},
    )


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
        headers={"Content-Disposition": "attachment; filename=shifter_asignaciones.csv"},
    )


@api.get("/api/export/sqlite")
def export_sqlite():
    return send_file(DB_PATH, as_attachment=True, download_name="shifter.db")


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
                 shift.get("color", "#888888"), shift.get("start_time"), shift.get("end_time"),
                 shift.get("sort_order", 0), 1 if shift.get("is_off") else 0,
                 shift.get("shift_group", "")),
            )
        for person in people:
            conn.execute(
                "INSERT INTO people (id, name, color, is_primary, emoji, nick) VALUES (?, ?, ?, ?, ?, ?)",
                (person.get("id"), person.get("name", ""), person.get("color", "#4da3ff"),
                 1 if person.get("is_primary") else 0, person.get("emoji", ""), person.get("nick", "")),
            )
        for assignment in assignments:
            conn.execute(
                "INSERT INTO assignments (id, person_id, date, shift_id, task, custom_start, custom_end, is_lead) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                (assignment.get("id"), assignment.get("person_id"), assignment.get("date"),
                 assignment.get("shift_id"), assignment.get("task", ""),
                 assignment.get("custom_start"), assignment.get("custom_end"),
                 1 if assignment.get("is_lead") else 0),
            )
        if data.get("settings"):
            for key, value in data["settings"].items():
                if key in ALLOWED_SETTINGS:
                    conn.execute(
                        "INSERT INTO settings (key, value) VALUES (?, ?) "
                        "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
                        (key, str(value)),
                    )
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
        probe.close()
        required = {"settings", "shifts", "people", "assignments"}
        if not required.issubset(tables):
            return jsonify({"error": "El archivo no es una base de datos de Shifter"}), 400
        shutil.copyfile(temp.name, DB_PATH)
        return jsonify({"ok": True})
    except sqlite3.Error:
        return jsonify({"error": "El archivo no es una base de datos válida"}), 400
    finally:
        try:
            os.remove(temp.name)
        except OSError:
            pass
