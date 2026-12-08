"""La letra en un día de un cambio aplicado es solo una nota, no devuelve el turno que se dio.

python test_nota_cambio.py   ·   base temporal vacía, no toca la real.
"""
import os
import tempfile

os.environ["SHIFTER_DB_PATH"] = os.path.join(tempfile.mkdtemp(), "shifter.db")

from app import app  # noqa: E402  (importa después de fijar la ruta de la BD)
from database import get_db  # noqa: E402

c = app.test_client()
SH = {s["abbr"]: s["id"] for s in c.get("/api/state").get_json()["shifts"]}
D7, D8 = "2027-07-07", "2027-07-08"


def person(name):
    r = c.post("/api/people", json={"name": name})
    return next(p["id"] for p in r.get_json()["people"] if p["name"] == name)


def put(pid, date, abbr):
    conn = get_db()
    conn.execute("DELETE FROM assignments WHERE person_id = ? AND date = ?", (pid, date))
    conn.execute("INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')", (pid, date, SH[abbr]))
    conn.commit()
    conn.close()


def cell(pid, date):
    conn = get_db()
    rows = conn.execute(
        "SELECT s.abbr, a.task FROM assignments a JOIN shifts s ON s.id = a.shift_id "
        "WHERE a.person_id = ? AND a.date = ? ORDER BY a.id", (pid, date)).fetchall()
    conn.close()
    return [(r["abbr"], r["task"]) for r in rows]


def row_id(pid, date):
    conn = get_db()
    r = conn.execute("SELECT id FROM assignments WHERE person_id = ? AND date = ?", (pid, date)).fetchone()
    conn.close()
    return r["id"]


a, b = person("CambioA"), person("CambioB")
# A trabaja el 7 y está libre el 8; B al contrario
put(a, D7, "M"); put(a, D8, "L"); put(b, D8, "M"); put(b, D7, "L")
r = c.post("/api/swaps", json={"person_a": a, "person_b": b, "ids_a": [row_id(a, D7)], "ids_b": [row_id(b, D8)]})
assert r.status_code == 200, r.get_json()
sw = r.get_json()["swaps"][0]["id"]
assert c.post(f"/api/swaps/{sw}/approve", json={}).status_code == 200
assert cell(a, D7) == [("L", "")] and cell(a, D8) == [("M", "")], cell(a, D7)

# la letra de aquel turno: solo se anota, el día sigue libre (antes pintaba una Mañana entera)
r = c.post("/api/assignments/settask", json={"person_id": a, "date": D7, "task": "B", "year": 2027, "month": 7})
assert r.status_code == 200, r.get_json()
assert cell(a, D7) == [("L", "B")], cell(a, D7)
# y volver a ponerla la quita
assert c.post("/api/assignments/settask", json={"person_id": a, "date": D7, "task": "B", "year": 2027, "month": 7}).status_code == 200
assert cell(a, D7) == [("L", "")], cell(a, D7)

# en un día normal sin turno la letra sí pinta el turno de su grupo
r = c.post("/api/assignments/settask", json={"person_id": a, "date": "2027-07-20", "task": "B", "year": 2027, "month": 7})
assert r.status_code == 200 and cell(a, "2027-07-20") == [("M", "B")], cell(a, "2027-07-20")

print("OK: la letra en el día de un cambio es solo nota y en un día vacío sigue pintando el turno")
