"""Saldo de horas y No trabajado sobre asueto, en una COPIA de data/shifter.db: python test_saldo.py"""
import os
import shutil
import sqlite3
import tempfile

BASE = os.path.dirname(os.path.abspath(__file__))
tmp = os.path.join(tempfile.mkdtemp(), "shifter.db")
src = os.path.join(BASE, "data", "shifter.db")
if os.path.exists(src):
    shutil.copyfile(src, tmp)
os.environ["SHIFTER_DB_PATH"] = tmp

from app import app  # noqa: E402

c = app.test_client()
db = sqlite3.connect(tmp)
db.row_factory = sqlite3.Row


def sid(group):
    return db.execute("SELECT id FROM shifts WHERE shift_group = ? ORDER BY id LIMIT 1", (group,)).fetchone()["id"]


def pid(name):
    row = db.execute("SELECT id FROM people WHERE name = ?", (name,)).fetchone()
    if row:
        return row["id"]
    r = c.post("/api/people", json={"name": name})
    return next(p["id"] for p in r.get_json()["people"] if p["name"] == name)


def day(p, d):
    return sorted(r["shift_group"] for r in db.execute(
        "SELECT s.shift_group FROM assignments a JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date = ?", (p, d)))


def put(p, d, group):
    db.execute("DELETE FROM assignments WHERE person_id = ? AND date = ? AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group = 'asueto')", (p, d))
    db.execute("INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, ?, ?, '')", (p, d, sid(group)))
    db.commit()


def saldo(p):
    return sum(r["minutes"] for r in db.execute("SELECT minutes FROM balance WHERE person_id = ?", (p,)))


# --- No trabajado: se extiende hasta el turno que cierra la racha y queda encima del asueto ---
y = pid("PruebaNT")
db.execute("DELETE FROM assignments WHERE person_id = ? AND date LIKE '2027-03-%'", (y,))
put(y, "2027-03-10", "notrabajado")
db.execute("INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, '2027-03-12', ?, '')", (y, sid("asueto")))
put(y, "2027-03-20", "mañana")
db.commit()
r = c.post("/api/assignments/fill", json={"person_id": y, "year": 2027, "month": 3})
assert r.status_code == 200, r.get_data(as_text=True)
assert day(y, "2027-03-11") == ["notrabajado"]
assert day(y, "2027-03-12") == ["asueto", "notrabajado"], day(y, "2027-03-12")
assert day(y, "2027-03-19") == ["notrabajado"], "sigue hasta el día antes del turno"
assert day(y, "2027-03-20") == ["mañana"], "un turno de trabajo cierra la racha y se respeta"
assert day(y, "2027-03-21") == ["libre"], "después del turno ya no sigue"
assert day(y, "2027-03-31") == ["libre"], "no llega hasta fin de mes"
assert day(y, "2027-03-09") == ["libre"]
print("OK: No trabajado hasta el turno que lo cierra y encima del asueto")

# --- Ajuste propio: cubre una Noche teniendo Libre -> +16h, el día siguiente Descanso (-8h) = +8h ---
a = pid("PruebaSaldo")
db.execute("DELETE FROM assignments WHERE person_id = ? AND date LIKE '2027-04-%'", (a,))
db.execute("DELETE FROM balance WHERE person_id = ?", (a,))
db.commit()
put(a, "2027-04-05", "libre")
put(a, "2027-04-06", "mañana")
put(a, "2027-04-07", "libre")
put(a, "2027-04-08", "mañana")
r = c.post("/api/swaps", json={
    "person_a": a, "no_receiver": True, "ids_a": [], "allow_past": True,
    "entries": [{"date": "2027-04-05", "shift_id": sid("noche")}],
    "reason": "Cubrió la noche de una incapacidad",
})
assert r.status_code == 200, r.get_data(as_text=True)
assert day(a, "2027-04-05") == ["noche"] and day(a, "2027-04-06") == ["descanso"]
assert saldo(a) == 8 * 60, saldo(a)
sw = db.execute("SELECT * FROM swaps WHERE person_a = ? ORDER BY id DESC LIMIT 1", (a,)).fetchone()
assert sw["reason"] == "Cubrió la noche de una incapacidad" and sw["minutes"] == 480
state = r.get_json()
assert any(b["person_id"] == a and b["minutes"] == 480 and b["swap_id"] == sw["id"] for b in state["balance"])
print("OK: Noche por 2 Mañanas deja +8 h a favor")

# --- mover un turno (M del 8 al 7): saldo 0, no se anota ---
r = c.post("/api/swaps", json={
    "person_a": a, "no_receiver": True, "ids_a": [], "allow_past": True,
    "entries": [{"date": "2027-04-07", "shift_id": sid("mañana")}, {"date": "2027-04-08", "shift_id": sid("libre")}],
    "reason": "Movido del 8 al 7",
})
assert r.status_code == 200, r.get_data(as_text=True)
assert day(a, "2027-04-07") == ["mañana"] and day(a, "2027-04-08") == ["libre"]
assert saldo(a) == 8 * 60
print("OK: mover un turno no cambia el saldo")

# --- el ajuste de OTRA persona en las mismas fechas no anula el de esta ---
o = pid("PruebaOtra")
put(o, "2027-04-05", "mañana")
r = c.post("/api/swaps", json={"person_a": o, "no_receiver": True, "ids_a": [], "allow_past": True,
                               "entries": [{"date": "2027-04-05", "shift_id": sid("libre")}]})
assert r.status_code == 200, r.get_data(as_text=True)
assert db.execute("SELECT COUNT(*) FROM swaps WHERE person_a = ? AND minutes = 480", (a,)).fetchone()[0] == 1
assert saldo(a) == 8 * 60 and saldo(o) == -8 * 60
print("OK: el ajuste de otra persona no borra el propio")

# --- se le quita el otro turno pendiente: -8h, saldo 0 ---
put(a, "2027-04-20", "mañana")
r = c.post("/api/swaps", json={
    "person_a": a, "no_receiver": True, "ids_a": [], "allow_past": True,
    "entries": [{"date": "2027-04-20", "shift_id": sid("libre")}], "reason": "Se le quita la mañana que se le debía",
})
assert r.status_code == 200, r.get_data(as_text=True)
assert saldo(a) == 0
print("OK: quitar el turno salda la deuda")

# --- anotación a mano y borrado ---
r = c.post("/api/balance", json={"person_id": a, "date": "2026-11-25", "minutes": 480, "reason": "Mañana extra no reclamada"})
assert r.status_code == 200, r.get_data(as_text=True)
assert saldo(a) == 480
r = c.post("/api/balance", json={"person_id": a, "date": "2026-11-25", "minutes": -480, "reason": ""})
assert r.status_code == 200, "la justificación es opcional"
assert saldo(a) == 0
for row in db.execute("SELECT id FROM balance WHERE person_id = ? AND swap_id IS NULL", (a,)).fetchall():
    assert c.delete(f"/api/balance/{row['id']}").status_code == 200
assert saldo(a) == 0
linked = db.execute("SELECT id FROM balance WHERE person_id = ? AND swap_id IS NOT NULL", (a,)).fetchone()["id"]
assert c.delete(f"/api/balance/{linked}").status_code == 400, "la de un cambio se borra borrando el cambio"
print("OK: anotación manual con justificación")

# --- borrar el ajuste deshace el calendario y su saldo ---
first = db.execute("SELECT id FROM swaps WHERE person_a = ? AND minutes = 480", (a,)).fetchone()["id"]
assert c.delete(f"/api/swaps/{first}").status_code == 200
assert day(a, "2027-04-05") == ["libre"] and day(a, "2027-04-06") == ["mañana"], (day(a, "2027-04-05"), day(a, "2027-04-06"))
assert saldo(a) == -480
print("OK: borrar el ajuste lo deshace")
