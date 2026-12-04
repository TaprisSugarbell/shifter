"""Archivo de plan (.shifter) sobre una COPIA de data/shifter.db: python test_plan.py"""
import json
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
import plan_crypto  # noqa: E402

c = app.test_client()
db = sqlite3.connect(tmp)
db.row_factory = sqlite3.Row

pid = db.execute("SELECT id FROM people ORDER BY id LIMIT 1").fetchone()["id"]
db.execute("UPDATE people SET nick = 'APODO_SECRETO', emoji = '🦄' WHERE id = ?", (pid,))
db.execute("INSERT OR REPLACE INTO settings (key, value) VALUES ('telegram_bot_token', 'TOKEN_SECRETO')")
db.execute("INSERT OR REPLACE INTO settings (key, value) VALUES ('finance', ?)",
           (json.dumps({"base": 500, "people": {str(pid): {"raises": [{"from": "2026-01", "amount": 10}]},
                                                 "99999": {"base": 777}}}),))
db.commit()


def open_plan(raw):
    """El archivo va cifrado: no se lee nada a simple vista, pero se descifra con la clave de la app."""
    outer = json.loads(raw)
    assert plan_crypto.is_encrypted(outer) and set(outer) == {"format", "enc", "nonce", "data", "tag"}, outer.keys()
    return plan_crypto.decrypt(outer)

r = c.get(f"/api/export/plan?person_id={pid}")
assert r.status_code == 200, r.get_data(as_text=True)
assert ".shifter" in r.headers["Content-Disposition"]
raw = r.get_data(as_text=True)
for visible in ("assignments", "Javier", "name"):
    assert visible not in raw, f"se ve «{visible}» sin descifrar"
text = open_plan(raw)
plan = json.loads(text)
fin = json.loads(plan["settings"]["finance"])
assert fin["base"] == 500 and list(fin["people"]) == [str(pid)], "solo los aumentos de esa persona"
# un archivo tocado no se abre
bad = json.loads(raw)
bad["data"] = bad["data"][:-8] + ("A" * 8 if not bad["data"].endswith("A" * 8) else "B" * 8)
try:
    plan_crypto.decrypt(bad)
    raise AssertionError("abrió un plan alterado")
except ValueError:
    pass
assert plan["format"] == "shifter-plan" and plan["person_id"] == pid
for secret in ("APODO_SECRETO", "🦄", "TOKEN_SECRETO", "telegram"):
    assert secret not in text, secret
assert [p["id"] for p in plan["people"]] == [pid] and plan["people"][0]["is_primary"] == 1
assert set(plan["people"][0]) == {"id", "name", "color", "is_primary"}, "sin ficha (teléfono, notas…)"
assert plan["assignments"] and all(a["person_id"] == pid for a in plan["assignments"])
assert len(plan["assignments"]) == db.execute("SELECT COUNT(*) FROM assignments WHERE person_id = ?", (pid,)).fetchone()[0]
assert all(pid in (s["person_a"], s["person_b"]) for s in plan["swaps"])
assert all(b["person_id"] == pid for b in plan["balance"])
assert plan["shifts"], "lleva los turnos para dibujar el calendario"
assert c.get("/api/export/plan?person_id=999999").status_code == 404

# asuetos: van todos los del equipo, aunque a la persona le falte alguno
asueto = db.execute("SELECT id FROM shifts WHERE shift_group = 'asueto' ORDER BY id LIMIT 1").fetchone()["id"]
other = db.execute("SELECT id FROM people WHERE id != ? ORDER BY id LIMIT 1", (pid,)).fetchone()["id"]
db.execute("INSERT INTO assignments (person_id, date, shift_id, task) VALUES (?, '2027-05-01', ?, '')", (other, asueto))
db.commit()
plan = json.loads(open_plan(c.get(f"/api/export/plan?person_id={pid}").get_data(as_text=True)))
team = {r["date"] for r in db.execute("SELECT DISTINCT date FROM assignments WHERE shift_id = ?", (asueto,))}
got = {a["date"] for a in plan["assignments"] if a["shift_id"] == asueto}
assert team == got and "2027-05-01" in got, (team - got)
print("OK: el plan va cifrado y solo lleva los aumentos de su persona")
print(f"OK: el plan lleva los {len(got)} asuetos del equipo")
print(f"OK: plan .shifter solo con lo de la persona ({len(plan['assignments'])} días, {len(plan['swaps'])} cambios, {len(text) // 1024} KB)")
