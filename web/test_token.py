"""El token del bot sale de la base a su archivo, sobre una COPIA de data/shifter.db: python test_token.py"""
import os
import shutil
import sqlite3
import tempfile

BASE = os.path.dirname(os.path.abspath(__file__))
tmpdir = tempfile.mkdtemp()
tmp = os.path.join(tmpdir, "shifter.db")
src = os.path.join(BASE, "data", "shifter.db")
if os.path.exists(src):
    shutil.copyfile(src, tmp)
os.environ["SHIFTER_DB_PATH"] = tmp

FAKE = "123456:TOKEN-DE-PRUEBA"
db = sqlite3.connect(tmp)
db.execute("UPDATE settings SET value = ? WHERE key = 'telegram_bot_token'", (FAKE,))
db.commit()

# una copia de seguridad vieja que también lo lleva dentro
backups = os.path.join(tmpdir, "backups")
os.makedirs(backups, exist_ok=True)
old_backup = os.path.join(backups, "shifter_2026-01-01_00-00.db")
shutil.copyfile(tmp, old_backup)

from app import app  # noqa: E402  (al arrancar mueve el token)
from database import TOKEN_PATH, read_bot_token, write_bot_token  # noqa: E402

assert read_bot_token() == FAKE, "el token pasó a su archivo"
assert TOKEN_PATH == os.path.join(tmpdir, "bot_token.txt"), TOKEN_PATH
assert db.execute("SELECT value FROM settings WHERE key = 'telegram_bot_token'").fetchone()[0] == "", "ya no está en la base"
with open(tmp, "rb") as f:
    assert FAKE.encode() not in f.read(), "ni en las páginas libres del archivo"
with open(old_backup, "rb") as f:
    assert FAKE.encode() not in f.read(), "ni en las copias de seguridad ya hechas"
print("OK: el token sale de la base, de sus páginas libres y de las copias")

c = app.test_client()
st = c.get("/api/state").get_json()["settings"]
assert "telegram_bot_token" not in st and st["telegram_bot_set"] == "1"
assert FAKE.encode() not in c.get("/api/state").data
assert FAKE.encode() not in c.get("/api/export/json").data
assert FAKE.encode() not in c.get("/api/export/sqlite").data
pid = db.execute("SELECT id FROM people ORDER BY id LIMIT 1").fetchone()[0]
assert FAKE.encode() not in c.get(f"/api/export/plan?person_id={pid}").data
print("OK: no sale en el estado, ni en JSON, SQLite o el plan")

c.post("/api/settings", json={"telegram_bot_token": ""})
assert read_bot_token() == FAKE, "vacío no lo cambia"
c.post("/api/settings", json={"telegram_bot_token": "otro:123"})
assert read_bot_token() == "otro:123"
assert db.execute("SELECT value FROM settings WHERE key = 'telegram_bot_token'").fetchone()[0] == "", "nunca vuelve a la base"
c.post("/api/settings", json={"telegram_bot_token": "-"})
assert read_bot_token() == "" and not os.path.exists(TOKEN_PATH), "«-» lo quita"
assert c.get("/api/state").get_json()["settings"]["telegram_bot_set"] == "0"
write_bot_token("")
print("OK: se cambia y se quita desde Opciones > Avanzado")
