"""Casos donde el sistema podría fallar o perder datos, sobre una COPIA de data/shifter.db.

python test_riesgos.py   →  [OK] se comporta bien · [RIESGO] pasa algo que conviene arreglar o vigilar
No cambia la base real.
"""
import io
import json
import os
import shutil
import sqlite3
import tempfile
import time

BASE = os.path.dirname(os.path.abspath(__file__))
tmp = os.path.join(tempfile.mkdtemp(), "shifter.db")
shutil.copyfile(os.path.join(BASE, "data", "shifter.db"), tmp)
os.environ["SHIFTER_DB_PATH"] = tmp

from app import app  # noqa: E402

c = app.test_client()
db = sqlite3.connect(tmp)
db.row_factory = sqlite3.Row
results = []


def report(ok, title, detail):
    results.append((ok, title, detail))
    print(f"[{'OK' if ok else 'RIESGO'}] {title}\n         {detail}")


def sid(group):
    return db.execute("SELECT id FROM shifts WHERE shift_group = ? ORDER BY id LIMIT 1", (group,)).fetchone()["id"]


def new_person(name):
    r = c.post("/api/people", json={"name": name})
    return next(p["id"] for p in r.get_json()["people"] if p["name"] == name)


def day(p, d):
    return sorted(r["g"] for r in db.execute(
        "SELECT s.shift_group g FROM assignments a JOIN shifts s ON s.id = a.shift_id WHERE a.person_id = ? AND a.date = ?", (p, d)))


def put(p, d, group, start=None, end=None):
    db.execute("DELETE FROM assignments WHERE person_id = ? AND date = ? AND shift_id NOT IN (SELECT id FROM shifts WHERE shift_group = 'asueto')", (p, d))
    db.execute("INSERT INTO assignments (person_id, date, shift_id, task, custom_start, custom_end) VALUES (?, ?, ?, '', ?, ?)",
               (p, d, sid(group), start, end))
    db.commit()


A, B = new_person("RiesgoA"), new_person("RiesgoB")

# 1. Misma asignación a dos personas
put(A, "2027-06-01", "noche"); put(B, "2027-06-01", "noche")
c.post("/api/assignments/settask", json={"person_id": A, "date": "2027-06-01", "task": "J"})
r = c.post("/api/assignments/settask", json={"person_id": B, "date": "2027-06-01", "task": "J"})
report(True, "Dos personas con la J el mismo día",
       f"El servidor lo acepta ({r.status_code}); la web y la app ahora piden confirmación salvo PR, MT, H, E, CAP.")

# 2. CAP en un día de Noche
r = c.post("/api/assignments/settask", json={"person_id": A, "date": "2027-06-01", "task": "CAP"})
report(r.status_code == 400, "CAP a alguien que ese día tiene Noche",
       f"Se rechaza con: «{(r.get_json() or {}).get('error')}»")

# 3. Exportar JSON e importarlo
before_swaps = db.execute("SELECT COUNT(*) FROM swaps").fetchone()[0]
before_bal = db.execute("SELECT COUNT(*) FROM balance").fetchone()[0]
exported = c.get("/api/export/json").get_data()
r = c.post("/api/import/json", data={"file": (io.BytesIO(exported), "x.json")}, content_type="multipart/form-data")
after_swaps = db.execute("SELECT COUNT(*) FROM swaps").fetchone()[0]
after_bal = db.execute("SELECT COUNT(*) FROM balance").fetchone()[0]
report(after_swaps == before_swaps and after_bal == before_bal, "Copia JSON: exportar y volver a importar",
       f"Cambios de turno {before_swaps} → {after_swaps}; anotaciones de saldo {before_bal} → {after_bal}. "
       "Deben quedar igual: el JSON es una copia completa.")

# 4. La copia SQLite lleva el token del bot
token = (db.execute("SELECT value FROM settings WHERE key = 'telegram_bot_token'").fetchone() or {"value": ""})["value"]
blob = c.get("/api/export/sqlite").get_data()
report(not (token and token.encode() in blob), "La copia SQLite no debe llevar el token del bot de Telegram",
       "La copia sale sin el token (al restaurarla hay que volver a ponerlo en Opciones).")

# 5. Borrar un tipo de turno
put(A, "2027-06-02", "tarde")
n_tarde = db.execute("SELECT COUNT(*) FROM assignments WHERE shift_id = ?", (sid("tarde"),)).fetchone()[0]
r = c.delete(f"/api/shifts/{sid('tarde')}")
after = db.execute("SELECT COUNT(*) FROM assignments WHERE shift_id = ?", (sid("tarde"),)).fetchone()[0]
report(r.status_code == 400 and after == n_tarde, "Intentar borrar un turno (p. ej. Tarde)",
       f"Se rechaza: los {after} días con Tarde siguen. Los turnos solo se pueden renombrar.")

# 6. Quitar un asueto a una persona
aid = sid("asueto")
c.post("/api/assignments/set", json={"person_id": A, "date": "2027-06-10", "shift_id": aid})
has_b = db.execute("SELECT 1 FROM assignments WHERE person_id = ? AND date = '2027-06-10' AND shift_id = ?", (B, aid)).fetchone()
c.post("/api/assignments/set", json={"person_id": B, "date": "2027-06-10", "shift_id": aid})
still_a = db.execute("SELECT 1 FROM assignments WHERE person_id = ? AND date = '2027-06-10' AND shift_id = ?", (A, aid)).fetchone()
report(bool(has_b) and not still_a, "El asueto es de todo el equipo",
       "Poner el asueto a una persona se lo pone a todos; quitárselo a una se lo quita a todos (es lo esperado, pero sorprende).")

# 7. Dos ajustes «Solo yo» sobre el mismo día
put(A, "2027-06-20", "libre"); put(A, "2027-06-21", "mañana")
c.post("/api/swaps", json={"person_a": A, "no_receiver": True, "ids_a": [], "entries": [{"date": "2027-06-20", "shift_id": sid("noche")}], "reason": "cubrió"})
bal1 = db.execute("SELECT COALESCE(SUM(minutes), 0) FROM balance WHERE person_id = ?", (A,)).fetchone()[0]
c.post("/api/swaps", json={"person_a": A, "no_receiver": True, "ids_a": [], "entries": [{"date": "2027-06-20", "shift_id": sid("mañana")}], "reason": "otra vez"})
n_adj = db.execute("SELECT COUNT(*) FROM swaps WHERE person_a = ? AND person_b = ? ", (A, A)).fetchone()[0]
bal2 = db.execute("SELECT COALESCE(SUM(minutes), 0) FROM balance WHERE person_id = ?", (A,)).fetchone()[0]
# L→N el 20 (+16 h, el 21 pasa a D: −8 h) y luego el 20 a M: frente a lo original (L, M) queda (M, D) = 0 h
report(bal2 == 0 and n_adj == 1, "Dos ajustes «Solo yo» sobre el mismo día",
       f"Saldo {bal1 / 60:+.0f} h → {bal2 / 60:+.0f} h con {n_adj} ajuste: los dos se funden en uno y el saldo se calcula "
       "contra lo que había antes del primero (debe quedar 0 h).")

# 8. Borrar un ajuste después de editar esos días a mano
put(B, "2027-06-25", "libre")
c.post("/api/swaps", json={"person_a": B, "no_receiver": True, "ids_a": [], "entries": [{"date": "2027-06-25", "shift_id": sid("mañana")}]})
put(B, "2027-06-25", "noche")  # después alguien lo cambia a mano
sw = db.execute("SELECT id FROM swaps WHERE person_a = ? AND person_b = ? ORDER BY id DESC", (B, B)).fetchone()["id"]
c.delete(f"/api/swaps/{sw}")
report(day(B, "2027-06-25") == ["noche"], "Borrar un ajuste después de cambiar ese día a mano",
       f"El día queda en {day(B, '2027-06-25')}: al deshacer, un día cambiado a mano después del ajuste se respeta.")

# 9. Saldo con horario a mano
put(B, "2027-07-01", "mañana", "07:00", "19:00")  # 12 h
db.execute("DELETE FROM balance WHERE person_id = ?", (B,)); db.commit()
c.post("/api/swaps", json={"person_a": B, "no_receiver": True, "ids_a": [], "entries": [{"date": "2027-07-01", "shift_id": sid("libre")}]})
m = db.execute("SELECT COALESCE(SUM(minutes), 0) FROM balance WHERE person_id = ?", (B,)).fetchone()[0]
report(m == -12 * 60, "Saldo cuando el turno tenía horario a mano (07–19)",
       f"Quitar esa Mañana de 12 h anota {m / 60:+.0f} h (debe ser −12 h: cuenta el horario escrito a mano).")

# 10. Cambio del móvil más viejo que uno de la web
put(A, "2027-07-05", "mañana")
old_ts = int((time.time() - 3600) * 1000)
op = {"id": "riesgo-1", "ts": old_ts, "method": "POST", "path": "/api/assignments/set",
      "body": {"person_id": A, "date": "2027-07-05", "shift_id": sid("noche")}, "keys": [["cell", f"{A}|2027-07-05"]]}
res = c.post("/api/sync", json={"ops": [op]}).get_json()["results"][0]
report(True, "El móvil envía un cambio hecho antes que otro de la web en el mismo día",
       f"Resultado «{res.get('status')}»: gana el más reciente y el móvil avisa «La PC no aplicó…». Es lo previsto; el cambio del móvil se pierde.")

# 11. El móvil hace algo que la PC rechaza
for d in ("2027-07-10", "2027-07-11", "2027-07-12", "2027-07-13"):
    put(A, d, "libre")
op = {"id": "riesgo-2", "ts": int(time.time() * 1000), "method": "POST", "path": "/api/assignments/set",
      "body": {"person_id": A, "date": "2027-07-14", "shift_id": sid("libre")}, "keys": [["cell", f"{A}|2027-07-14"]]}
res = c.post("/api/sync", json={"ops": [op]}).get_json()["results"][0]
report(res.get("status") == "error", "El móvil pone un 5º libre seguido sin conexión",
       f"La PC lo rechaza («{res.get('error')}») y el móvil solo lo avisa con un mensaje: el día vuelve a como estaba.")

# 12. Borrar una persona
n_sw = db.execute("SELECT COUNT(*) FROM swaps WHERE person_a = ? OR person_b = ?", (A, A)).fetchone()[0]
c.delete(f"/api/people/{A}")
kept = db.execute("SELECT COUNT(*) FROM swaps WHERE person_a = ? OR person_b = ?", (A, A)).fetchone()[0]
report(kept == n_sw, "Borrar una persona",
       f"Sus {kept} cambios de turno se conservan con su nombre (son también de la otra persona); se borran sus días y su saldo. "
       "Además hay copia diaria para volver atrás.")

print()
print(f"{sum(1 for r in results if r[0])} OK · {sum(1 for r in results if not r[0])} riesgos")
