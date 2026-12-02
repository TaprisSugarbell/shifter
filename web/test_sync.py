"""Sincronización con el móvil sobre una base temporal: python test_sync.py"""
import os
import tempfile

os.environ["SHIFTER_DB_PATH"] = os.path.join(tempfile.mkdtemp(), "shifter.db")

from app import app  # noqa: E402
from database import get_db  # noqa: E402

c = app.test_client()
SH = {s["abbr"]: s["id"] for s in c.get("/api/state").get_json()["shifts"]}
ABBR = {v: k for k, v in SH.items()}
P = 1
n = 0


def now():
    return int(c.get("/api/sync").headers["X-Server-Time"])


def op(path, body=None, ts=None, keys=(), method="POST", temp=None):
    global n
    n += 1
    o = {"id": f"op{n}", "ts": ts if ts is not None else now(), "method": method, "path": path, "body": body, "keys": list(keys)}
    if temp:
        o["temp"] = temp
    return o


def paint(date, abbr, ts=None, pid=P):
    return op("/api/assignments/set", {"person_id": pid, "date": date, "shift_id": SH[abbr]}, ts, [["cell", f"{pid}|{date}"]])


def push(*ops):
    r = c.post("/api/sync", json={"ops": list(ops)})
    assert r.status_code == 200
    return [x["status"] for x in r.get_json()["results"]], r.get_json()


def at(date, pid=P):
    conn = get_db()
    rows = conn.execute("SELECT shift_id FROM assignments WHERE person_id = ? AND date = ?", (pid, date)).fetchall()
    conn.close()
    return sorted(ABBR[r["shift_id"]] for r in rows)


# instantánea completa con ETag
r = c.get("/api/sync")
assert r.status_code == 200 and c.get("/api/sync", headers={"If-None-Match": r.headers["ETag"]}).status_code == 304
z = c.get("/api/sync", headers={"Accept-Encoding": "gzip"})
import gzip, json  # noqa: E401
assert z.headers["Content-Encoding"] == "gzip" and json.loads(gzip.decompress(z.data)) == r.get_json() and len(z.data) < len(r.data)

# cola normal: varias ops sobre el mismo día, en orden; reglas de la web (Descanso tras Noche)
st, _ = push(paint("2026-12-01", "M"), paint("2026-12-01", "M"), paint("2026-12-02", "N"))
assert st == ["ok", "ok", "ok"] and at("2026-12-01") == [] and at("2026-12-03") == ["D"], (st, at("2026-12-01"))

# reintento: la misma op no se aplica dos veces
o = paint("2026-12-05", "M")
push(o)
assert push(o)[0] == ["ok"] and at("2026-12-05") == ["M"]

# gana el último: la web cambia el día DESPUÉS de que el móvil lo editara sin conexión
t_phone = now()
c.post("/api/assignments/set", json={"person_id": P, "date": "2026-12-08", "shift_id": SH["T"]})
assert push(paint("2026-12-08", "M", ts=t_phone))[0] == ["skipped"] and at("2026-12-08") == ["T"]
# ... y si el móvil lo editó después, gana el móvil
assert push(paint("2026-12-08", "L", ts=now() + 5))[0] == ["ok"] and at("2026-12-08") == ["L"]

# envío cortado a medias: la parte ya aplicada no bloquea el resto de la misma cola
t1 = now()
a, b = paint("2026-12-10", "M", ts=t1), paint("2026-12-10", "M", ts=t1 + 1)  # pintar y quitar
push(a)
assert push(a, b)[0] == ["ok", "ok"] and at("2026-12-10") == []

# reglas del servidor: si rechaza, la op vuelve con su error
c.post("/api/assignments/set", json={"person_id": P, "date": "2026-12-13", "shift_id": SH["M"]})
st, data = push(paint("2026-12-12", "N", ts=now() + 10))
assert st == ["error"] and "24h" in data["results"][0]["error"]

# persona creada sin conexión (id provisional) y usada después en la misma cola
st, data = push(
    op("/api/people", {"name": "Nuevo", "color": "#123456"}, temp={"table": "people", "id": -7}, keys=[["people", "-7"]]),
    paint("2026-12-15", "M", pid=-7),
    op("/api/people/-7", {"name": "Nuevo 2", "color": "#123456", "phone": "55"}, method="PUT", keys=[["people", "-7"]]),
)
real = data["results"][0]["id"]
assert st == ["ok", "ok", "ok"] and at("2026-12-15", real) == ["M"], st
people = c.get("/api/sync").get_json()["people"]
assert any(p["id"] == real and p["name"] == "Nuevo 2" and p["phone"] == "55" for p in people)
# otro envío más tarde con el mismo id provisional sigue funcionando
assert push(paint("2026-12-16", "T", pid=-7))[0] == ["ok"] and at("2026-12-16", real) == ["T"]

# ajustes y personas: gana el último
t_phone = now()
c.post("/api/settings", json={"pay_day_2026-12": "20"})
assert push(op("/api/settings", {"pay_day_2026-12": "18"}, ts=t_phone, keys=[["settings", "pay_day_2026-12"]]))[0] == ["skipped"]

# lo que necesita la PC (cambios de turno, importar) no se acepta en la cola
assert push(op("/api/swaps", {"person_a": 1}))[0] == ["error"]
assert push(op("/api/import/json"))[0] == ["error"]

# la base completa trae todas las asignaciones, no solo un mes
data = c.get("/api/sync").get_json()
assert {"people", "shifts", "assignments", "settings", "swaps", "manual_changes"} <= set(data)
print("OK: sincronización")
