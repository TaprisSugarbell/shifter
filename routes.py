import calendar
import csv
import io
import json
import os
import shutil
import sqlite3
import tempfile

from flask import Blueprint, Response, jsonify, request, send_file

from database import DB_PATH, get_db

api = Blueprint("api", __name__)

ALLOWED_SETTINGS = {
    "theme",
    "first_day",
    "show_week_of_month",
    "highlight_weekends",
    "weekly_hours_target",
}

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


def month_bounds(year, month):
    start = f"{year:04d}-{month:02d}-01"
    if month == 12:
        end = f"{year + 1:04d}-01-01"
    else:
        end = f"{year:04d}-{month + 1:02d}-01"
    return start, end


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
    return {"settings": settings, "shifts": shifts, "people": people, "assignments": assignments}


@api.get("/api/state")
def state():
    year = request.args.get("year", type=int)
    month = request.args.get("month", type=int)
    conn = get_db()
    try:
        return jsonify(dump_state(conn, year, month))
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
            "INSERT INTO people (name, color, is_primary) VALUES (?, ?, ?)",
            (payload["name"], payload["color"], payload["is_primary"]),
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
            "UPDATE people SET name = ?, color = ?, is_primary = ? WHERE id = ?",
            (payload["name"], payload["color"], payload["is_primary"], person_id),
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
        conn.execute("DELETE FROM assignments WHERE person_id = ? AND date = ?", (person_id, date))
        if shift_id is not None:
            if not conn.execute("SELECT 1 FROM shifts WHERE id = ?", (shift_id,)).fetchone():
                conn.rollback()
                return jsonify({"error": "Turno no encontrado"}), 404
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
            conn.execute(
                "DELETE FROM assignments WHERE person_id = ? AND date = ?", (person_id, target)
            )
            if token in shifts_by_abbr:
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
        conn.execute(
            "UPDATE assignments SET shift_id = ?, task = ?, custom_start = ?, custom_end = ? WHERE id = ?",
            (
                shift_id,
                str(data.get("task", row["task"])).strip(),
                data.get("custom_start", row["custom_start"]) or None,
                data.get("custom_end", row["custom_end"]) or None,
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
                "INSERT INTO shifts (id, name, abbr, color, start_time, end_time, sort_order, is_off) "
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                (shift.get("id"), shift.get("name", ""), shift.get("abbr", ""),
                 shift.get("color", "#888888"), shift.get("start_time"), shift.get("end_time"),
                 shift.get("sort_order", 0), 1 if shift.get("is_off") else 0),
            )
        for person in people:
            conn.execute(
                "INSERT INTO people (id, name, color, is_primary) VALUES (?, ?, ?, ?)",
                (person.get("id"), person.get("name", ""), person.get("color", "#4da3ff"),
                 1 if person.get("is_primary") else 0),
            )
        for assignment in assignments:
            conn.execute(
                "INSERT INTO assignments (id, person_id, date, shift_id, task, custom_start, custom_end) "
                "VALUES (?, ?, ?, ?, ?, ?, ?)",
                (assignment.get("id"), assignment.get("person_id"), assignment.get("date"),
                 assignment.get("shift_id"), assignment.get("task", ""),
                 assignment.get("custom_start"), assignment.get("custom_end")),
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
