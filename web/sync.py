"""Sincronización con la app Android (trabaja sin conexión con su propia base).

GET  /api/sync  -> base completa (ETag: 304 si nada cambió). Cabecera X-Server-Time con la hora del servidor.
POST /api/sync  -> {"ops": [...]} cola de cambios hechos en el móvil.

Cada op es una llamada normal a la API ({method, path, body}) más:
  id     identificador único (reintentos: una op ya aplicada no se repite)
  ts     cuándo se hizo, en hora del servidor (ms)
  keys   qué toca: [["cell", "persona|fecha"], ["cell", "*|fecha"], ["people", "3"], ["shifts", "2"], ["settings", "pay_day"]]
  temp   {"table": "people", "id": -5} si crea algo con un id provisional

Gana el último cambio: si otro dispositivo cambió algo de "keys" después de "ts", la op se descarta.
Las marcas de tiempo las ponen triggers de SQLite, así que cuentan también las ediciones de la web.
Las reglas no se duplican: cada op se ejecuta con la misma vista de routes.py que usa la web.
"""

import gzip
import json

from flask import Blueprint, current_app, jsonify, make_response, request

from database import get_db
from routes import dump_state

sync = Blueprint("sync", __name__)

NOW_MS = "CAST(ROUND((julianday('now') - 2440587.5) * 86400000) AS INTEGER)"

SCHEMA = f"""
CREATE TABLE IF NOT EXISTS stamps (
    kind TEXT NOT NULL,
    key TEXT NOT NULL,
    ts INTEGER NOT NULL,
    PRIMARY KEY (kind, key)
);
CREATE TABLE IF NOT EXISTS sync_ops (id TEXT PRIMARY KEY, result TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS sync_ids (temp INTEGER NOT NULL, tbl TEXT NOT NULL, real INTEGER NOT NULL, PRIMARY KEY (temp, tbl));
CREATE TRIGGER IF NOT EXISTS st_a_ins AFTER INSERT ON assignments BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('cell', NEW.person_id || '|' || NEW.date, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_a_del AFTER DELETE ON assignments BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('cell', OLD.person_id || '|' || OLD.date, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_a_upd AFTER UPDATE ON assignments BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('cell', OLD.person_id || '|' || OLD.date, {NOW_MS});
    INSERT OR REPLACE INTO stamps VALUES ('cell', NEW.person_id || '|' || NEW.date, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_p_upd AFTER UPDATE ON people BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('people', NEW.id, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_p_del AFTER DELETE ON people BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('people', OLD.id, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_u_upd AFTER UPDATE ON users BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('people', NEW.person_id, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_s_upd AFTER UPDATE ON shifts BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('shifts', NEW.id, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_s_del AFTER DELETE ON shifts BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('shifts', OLD.id, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_set_ins AFTER INSERT ON settings BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('settings', NEW.key, {NOW_MS});
END;
CREATE TRIGGER IF NOT EXISTS st_set_upd AFTER UPDATE ON settings WHEN OLD.value IS NOT NEW.value BEGIN
    INSERT OR REPLACE INTO stamps VALUES ('settings', NEW.key, {NOW_MS});
END;
"""

# Lo que el móvil puede hacer sin conexión (los cambios de turno con otra persona y las importaciones, no).
ALLOWED = {
    "api.set_assignment", "api.set_task", "api.toggle_lead", "api.create_assignment", "api.update_assignment",
    "api.delete_assignment", "api.set_sequence", "api.set_task_sequence", "api.fill_month", "api.clear_month",
    "api.set_many",  # pintar varios dias de una vez: los huecos grandes de un mes
    "api.toggle_manual_change", "api.update_settings", "api.create_person", "api.update_person",
    "api.delete_person", "api.toggle_pin", "api.reorder_people", "api.create_shift", "api.update_shift",
    "api.delete_shift", "api.ensure_asuetos",
    # cambios «Solo yo», borrar/deshacer/rechazar cambios y saldo de horas hechos sin conexión
    # y también cambios con otra persona y aprobarlos: la PC los vuelve a validar al recibirlos
    "api.create_swap", "api.delete_swap", "api.reject_swap", "api.approve_swap", "api.create_balance", "api.delete_balance",
}
TABLES = {"people", "shifts", "assignments", "swaps", "balance"}


def init_sync(conn):
    conn.executescript(SCHEMA)


def now_ms(conn):
    return conn.execute(f"SELECT {NOW_MS}").fetchone()[0]


@sync.get("/api/sync")
def snapshot():
    conn = get_db()
    try:
        data = dump_state(conn, all_swaps=True)
        server_time = now_ms(conn)
    finally:
        conn.close()
    resp = make_response(jsonify(data))
    resp.add_etag()
    resp.headers["Cache-Control"] = "no-cache"
    resp.headers["X-Server-Time"] = str(server_time)
    resp = resp.make_conditional(request)
    # comprimida viaja ~10 veces más ligera (móviles de gama baja, Wi-Fi floja); Android la descomprime solo
    if resp.status_code == 200 and "gzip" in request.headers.get("Accept-Encoding", ""):
        resp.set_data(gzip.compress(resp.get_data(), compresslevel=6))
        resp.headers["Content-Encoding"] = "gzip"
        resp.headers["Vary"] = "Accept-Encoding"
    return resp


def _remap(value, ids):
    if isinstance(value, bool):
        return value
    if isinstance(value, int) and value < 0:
        return ids.get(value, value)
    if isinstance(value, list):
        return [_remap(v, ids) for v in value]
    if isinstance(value, dict):
        return {k: _remap(v, ids) for k, v in value.items()}
    return value


def _remap_path(path, ids):
    parts = path.split("/")
    for i, p in enumerate(parts):
        if p.startswith("-") and p[1:].isdigit():
            parts[i] = str(ids.get(int(p), int(p)))
    return "/".join(parts)


def _newer_elsewhere(conn, keys, ids, since):
    """¿Algo de keys cambió después de since?"""
    for kind, key in keys:
        if kind == "cell":
            pid, _, date = str(key).partition("|")
            pid = str(_remap(int(pid), ids)) if pid.lstrip("-").isdigit() else pid
            if pid == "*":
                row = conn.execute(
                    "SELECT MAX(ts) FROM stamps WHERE kind = 'cell' AND key LIKE ? AND ts > ?",
                    (f"%|{date}", since),
                ).fetchone()
            else:
                row = conn.execute(
                    "SELECT ts FROM stamps WHERE kind = 'cell' AND key = ? AND ts > ?",
                    (f"{pid}|{date}", since),
                ).fetchone()
        else:
            k = str(_remap(int(key), ids)) if str(key).lstrip("-").isdigit() else str(key)
            row = conn.execute(
                "SELECT ts FROM stamps WHERE kind = ? AND key = ? AND ts > ?", (kind, k, since)
            ).fetchone()
        if row and row[0]:
            return True
    return False


def _apply(op):
    method = str(op.get("method", "POST")).upper()
    op_ts = int(op.get("ts") or 0)
    conn = get_db()
    try:
        ids = {r["temp"]: r["real"] for r in conn.execute("SELECT temp, real FROM sync_ids")}
        if _newer_elsewhere(conn, op.get("keys") or [], ids, op_ts):
            return {"status": "skipped", "error": "Otro dispositivo lo cambió después"}
        temp = op.get("temp") or {}
        table = temp.get("table") if temp.get("table") in TABLES else None
        before = conn.execute(f"SELECT COALESCE(MAX(id), 0) FROM {table}").fetchone()[0] if table else 0
        started = now_ms(conn)
    finally:
        conn.close()
    path = _remap_path(str(op.get("path", "")), ids)
    body = _remap(op.get("body"), ids)
    try:
        endpoint, args = current_app.url_map.bind("localhost").match(path, method)
    except Exception:
        return {"status": "error", "error": f"Ruta no válida: {path}"}
    if endpoint not in ALLOWED:
        return {"status": "error", "error": "Esta acción necesita conexión con la PC"}
    kwargs = {"json": body} if body is not None else {}
    with current_app.test_request_context(path, method=method, **kwargs):
        resp = make_response(current_app.view_functions[endpoint](**args))
    if resp.status_code >= 400:
        err = (resp.get_json(silent=True) or {}).get("error") or f"Error {resp.status_code}"
        return {"status": "error", "error": err}
    result = {"status": "ok"}
    conn = get_db()
    try:
        # lo que cambió esta op lleva la hora en que se hizo en el móvil: así gana el cambio más reciente,
        # aunque la cola llegue tarde o en varios envíos
        conn.execute("UPDATE stamps SET ts = ? WHERE ts >= ?", (op_ts, started))
        conn.commit()
    finally:
        conn.close()
    if table:
        conn = get_db()
        try:
            after = conn.execute(f"SELECT COALESCE(MAX(id), 0) FROM {table}").fetchone()[0]
            if after > before:
                conn.execute("INSERT OR REPLACE INTO sync_ids VALUES (?, ?, ?)", (int(temp["id"]), table, after))
                conn.commit()
                result["id"] = after
        finally:
            conn.close()
    return result


@sync.post("/api/sync")
def push():
    ops = (request.get_json(silent=True) or {}).get("ops") or []
    results = []
    for op in ops:
        oid = str(op.get("id") or "")
        conn = get_db()
        try:
            done = conn.execute("SELECT result FROM sync_ops WHERE id = ?", (oid,)).fetchone()
        finally:
            conn.close()
        if done:
            result = json.loads(done["result"])
        else:
            result = _apply(op)
            conn = get_db()
            try:
                conn.execute("INSERT OR REPLACE INTO sync_ops VALUES (?, ?)", (oid, json.dumps(result)))
                conn.commit()
            finally:
                conn.close()
        results.append({"id": oid, **result})
    conn = get_db()
    try:
        server_time = now_ms(conn)
    finally:
        conn.close()
    return jsonify({"results": results, "server_time": server_time})
