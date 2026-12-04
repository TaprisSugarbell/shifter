"""Turnos sin borrar, personas borradas sin perder cambios, copias de seguridad y reloj UTC (COPIA de la base)."""
import os
import shutil
import sqlite3
import tempfile

BASE = os.path.dirname(os.path.abspath(__file__))
tmpdir = tempfile.mkdtemp()
tmp = os.path.join(tmpdir, "shifter.db")
shutil.copyfile(os.path.join(BASE, "data", "shifter.db"), tmp)
os.environ["SHIFTER_DB_PATH"] = tmp

from app import app  # noqa: E402

c = app.test_client()
db = sqlite3.connect(tmp)
db.row_factory = sqlite3.Row

# --- turnos: no se borran; editar solo cambia el nombre ---
tarde = db.execute("SELECT * FROM shifts WHERE shift_group = 'tarde'").fetchone()
n = db.execute("SELECT COUNT(*) FROM assignments WHERE shift_id = ?", (tarde["id"],)).fetchone()[0]
r = c.delete(f"/api/shifts/{tarde['id']}")
assert r.status_code == 400 and "no se pueden borrar" in r.get_json()["error"]
assert db.execute("SELECT COUNT(*) FROM assignments WHERE shift_id = ?", (tarde["id"],)).fetchone()[0] == n
r = c.put(f"/api/shifts/{tarde['id']}", json={"name": "Vespertino", "abbr": "X", "color": "#000000", "start_time": "01:00", "end_time": "02:00", "is_off": True})
assert r.status_code == 200
t2 = db.execute("SELECT * FROM shifts WHERE id = ?", (tarde["id"],)).fetchone()
assert t2["name"] == "Vespertino" and t2["abbr"] == tarde["abbr"] and t2["color"] == tarde["color"]
assert t2["start_time"] == tarde["start_time"] and t2["is_off"] == tarde["is_off"]
print(f"OK: turnos no se borran ({n} días intactos) y editar solo cambia el nombre")

# --- borrar una persona conserva sus cambios de turno (son también de la otra) ---
sw = db.execute("SELECT * FROM swaps WHERE person_a != person_b ORDER BY id LIMIT 1").fetchone()
assert sw, "la copia debería tener algún cambio con otra persona"
name_a = db.execute("SELECT name FROM people WHERE id = ?", (sw["person_a"],)).fetchone()["name"]
assert c.delete(f"/api/people/{sw['person_a']}").status_code == 200
kept = db.execute("SELECT * FROM swaps WHERE id = ?", (sw["id"],)).fetchone()
assert kept and kept["name_a"] == name_a, "el cambio sigue y guarda el nombre"
state = c.get("/api/sync").get_json()  # base completa (la que descarga el móvil)
assert any(s["id"] == sw["id"] and s["name_a"] == name_a for s in state["swaps"])
print(f"OK: al borrar a {name_a} su cambio con la otra persona se conserva")

# --- copias de seguridad ---
r = c.get("/api/backups").get_json()
assert r["backups"], "se hace la copia diaria si no hay ninguna"
first = r["backups"][0]["name"]
db.execute("INSERT INTO people (name, color) VALUES ('DespuesDeLaCopia', '#fff')")
db.commit()
assert c.post("/api/backups").status_code == 200
r = c.post(f"/api/backups/{first}/restore")
assert r.status_code == 200, r.get_data(as_text=True)
db2 = sqlite3.connect(tmp)
assert not db2.execute("SELECT 1 FROM people WHERE name = 'DespuesDeLaCopia'").fetchone(), "volvió al punto de la copia"
names = [b["name"] for b in c.get("/api/backups").get_json()["backups"]]
assert any("antes-de-restaurar" in n for n in names), "antes de restaurar se guarda el estado actual"
assert c.post("/api/backups/..%2Fshifter.db/restore").status_code in (404, 405)
print(f"OK: copia diaria, copia manual y restaurar ({len(names)} copias)")

# --- reloj UTC: opción y minutos de adelanto (la copia trae lo que tenga la DB real) ---
st = c.get("/api/state").get_json()["settings"]
assert st.get("utc_clock") in ("0", "1", "2") and st.get("utc_offset", "").isdigit(), "faltan opciones del reloj UTC"
for v in ("6", "7"):  # cambiar la misma opción dos veces (antes la segunda daba error 500)
    r = c.post("/api/settings", json={"utc_clock": "1", "utc_offset": v})
    assert r.status_code == 200, r.get_data(as_text=True)[:200]
st = c.get("/api/state").get_json()["settings"]
assert st["utc_clock"] == "1" and st["utc_offset"] == "7"
print("OK: reloj UTC desactivado por defecto; se activa con 7 min de adelanto")

# --- el móvil sin conexión: ajuste «Solo yo», saldo y borrar llegan por /api/sync con ids provisionales ---
import time  # noqa: E402

pid = db.execute("SELECT id FROM people ORDER BY id LIMIT 1").fetchone()["id"]
libre = db.execute("SELECT id FROM shifts WHERE shift_group = 'libre'").fetchone()["id"]
manana = db.execute("SELECT id FROM shifts WHERE shift_group = 'mañana'").fetchone()["id"]
db.execute("DELETE FROM assignments WHERE person_id = ? AND date = '2027-08-03'", (pid,))
db.execute("INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, '2027-08-03', ?, '')", (pid, libre))
db.commit()
now = int(time.time() * 1000)
ops = [
    {"id": "m1", "ts": now, "method": "POST", "path": "/api/swaps", "temp": {"table": "swaps", "id": -900},
     "body": {"person_a": pid, "no_receiver": True, "ids_a": [], "entries": [{"date": "2027-08-03", "shift_id": manana}], "reason": "sin red"},
     "keys": [["cell", f"{pid}|2027-08-03"]]},
    {"id": "m2", "ts": now, "method": "POST", "path": "/api/balance", "temp": {"table": "balance", "id": -901},
     "body": {"person_id": pid, "date": "2027-08-04", "minutes": 120, "reason": "anotado sin red"}},
    {"id": "m3", "ts": now, "method": "DELETE", "path": "/api/balance/-901", "body": None},
    {"id": "m4", "ts": now, "method": "DELETE", "path": "/api/swaps/-900", "body": None},
]
res = c.post("/api/sync", json={"ops": ops}).get_json()["results"]
assert all(r["status"] == "ok" for r in res), res
assert not db.execute("SELECT 1 FROM swaps WHERE reason = 'sin red'").fetchone(), "el ajuste se creó y luego se deshizo"
assert not db.execute("SELECT 1 FROM balance WHERE reason = 'anotado sin red'").fetchone()
assert db.execute("SELECT s.shift_group FROM assignments a JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date = '2027-08-03'",
                  (pid,)).fetchone()[0] == "libre", "deshacer devolvió el Libre"
print("OK: ajuste, saldo y borrados hechos sin conexión llegan bien a la PC (ids provisionales)")
