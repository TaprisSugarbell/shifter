"""Turnos repetidos con «Añadir» del panel del día, sobre una COPIA de data/shifter.db: python test_duplicados.py"""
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

db = sqlite3.connect(tmp)
db.row_factory = sqlite3.Row
pid = db.execute("SELECT id FROM people ORDER BY id LIMIT 1").fetchone()["id"]
sid = {r["shift_group"]: r["id"] for r in db.execute("SELECT id, shift_group FROM shifts ORDER BY id DESC")}
# repetidos como los que dejaba el botón: 3 Mañanas el mismo día
for _ in range(3):
    db.execute("INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, '2030-01-15', ?, '')", (pid, sid["mañana"]))
db.commit()

from app import app  # noqa: E402  (al arrancar limpia los repetidos)

dups = db.execute("SELECT COUNT(*) FROM (SELECT 1 FROM assignments GROUP BY person_id, date, shift_id HAVING COUNT(*) > 1)").fetchone()[0]
assert dups == 0, f"quedan {dups} repetidos"
assert db.execute("SELECT COUNT(*) FROM assignments WHERE person_id = ? AND date = '2030-01-15'", (pid,)).fetchone()[0] == 1

c = app.test_client()
body = {"person_id": pid, "date": "2030-01-16", "shift_id": sid["mañana"]}
assert c.post("/api/assignments", json=body).status_code == 201
r = c.post("/api/assignments", json=body)
assert r.status_code == 400 and "Ya tiene" in r.get_json()["error"], r.get_json()
assert c.post("/api/assignments", json=body | {"shift_id": sid["tarde"]}).status_code == 201
r = c.post("/api/assignments", json=body | {"shift_id": sid["noche"]})
assert r.status_code == 400, "máximo 2 turnos"
r = c.post("/api/assignments", json={"person_id": pid, "date": "2030-01-20", "shift_id": sid["tarde"]})
r = c.post("/api/assignments", json={"person_id": pid, "date": "2030-01-20", "shift_id": sid["noche"]})
assert r.status_code == 400 and "Tarde y Noche" in r.get_json()["error"], r.get_json()
print("OK: sin turnos repetidos (se limpian al arrancar y «Añadir» ya no repite)")
