"""Prueba rápida sobre una COPIA de data/shifter.db: python test_smoke.py"""
import io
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

from app import app  # noqa: E402  (importa después de fijar la ruta de la BD)

c = app.test_client()
assert c.get("/").status_code == 200

state = c.get("/api/state?year=2026&month=11").get_json()
people = state["people"]
n_people, n_assign = len(people), len(c.get("/api/state").get_json()["assignments"])
assert all("phone" in p and "notes" in p for p in people), "cada persona debe traer su ficha"
db = sqlite3.connect(tmp)
assert db.execute("SELECT COUNT(*) FROM users").fetchone()[0] == n_people

# crear con ficha
r = c.post("/api/people", json={"name": "Prueba", "color": "#123456", "phone": "555-1234", "employee_no": "E9"})
assert r.status_code == 201, r.get_data(as_text=True)
new = next(p for p in r.get_json()["people"] if p["name"] == "Prueba")
assert new["phone"] == "555-1234" and new["employee_no"] == "E9"

# editar ficha
r = c.put(f"/api/people/{new['id']}", json={"name": "Prueba", "color": "#123456", "notes": "hola", "phone": "1"})
new = next(p for p in r.get_json()["people"] if p["id"] == new["id"])
assert new["notes"] == "hola" and new["phone"] == "1"

# exportar JSON e importarlo de vuelta conserva fichas y asignaciones
dump = c.get("/api/export/json").data
r = c.post("/api/import/json", data={"file": (io.BytesIO(dump), "x.json")}, content_type="multipart/form-data")
assert r.status_code == 200, r.get_data(as_text=True)
again = c.get("/api/state").get_json()
assert len(again["assignments"]) == n_assign + len(
    [a for a in again["assignments"] if a["person_id"] == new["id"]]
)
assert next(p for p in again["people"] if p["id"] == new["id"])["notes"] == "hola"

# borrar persona borra su ficha
c.delete(f"/api/people/{new['id']}")
assert db.execute("SELECT COUNT(*) FROM users WHERE person_id = ?", (new["id"],)).fetchone()[0] == 0
db.close()
print(f"OK: {n_people} personas con ficha, {n_assign} asignaciones intactas")

# sincronización con la app Android: ETag/304 y días del mes anterior/siguiente
r = c.get("/api/state?year=2026&month=11")
assert c.get("/api/state?year=2026&month=11", headers={"If-None-Match": r.headers["ETag"]}).status_code == 304
adj = c.get("/api/state?year=2026&month=11&adjacent=1").get_json()["assignments"]
assert all("2026-10-25" <= a["date"] < "2026-12-08" for a in adj)
assert len(adj) >= len(r.get_json()["assignments"])
print("OK: ETag 304 y días adyacentes")
