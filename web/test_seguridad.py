"""Defensas contra inyección y peticiones ajenas, sobre una COPIA de data/shifter.db: python test_seguridad.py"""
import io
import os
import re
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
db.execute("UPDATE settings SET value = 'TOKEN-DE-PRUEBA' WHERE key = 'telegram_bot_token'")
db.commit()

from app import app  # noqa: E402
from database import read_bot_token  # noqa: E402  (el token vive en su archivo, no en la base)

c = app.test_client()
tok = read_bot_token

# --- otra página del navegador no puede mandar cambios (CSRF) ---
evil = {"Origin": "http://pagina-mala.example"}
assert c.post("/api/settings", json={"theme": "light"}, headers=evil).status_code == 403
assert c.post("/api/settings", json={"theme": "light"}, headers={"Origin": "null"}).status_code == 403
r = c.post("/api/import/json", data={"file": (io.BytesIO(b"{}"), "x.json")}, headers={"Sec-Fetch-Site": "cross-site"})
assert r.status_code == 403, "un formulario de otra web no puede importar"
assert c.post("/api/settings", json={"theme": "dark"}, headers={"Origin": "http://localhost"}).status_code == 200
assert c.post("/api/settings", json={"theme": "dark"}).status_code == 200, "la app del móvil no manda Origin"
assert c.get("/api/state", headers=evil).status_code == 200, "leer no cambia nada"
print("OK: peticiones de otras páginas bloqueadas; la web y la app siguen funcionando")

# --- DNS rebinding: un dominio ajeno que apunte a la PC ---
assert c.get("/api/state", headers={"Host": "pagina-mala.example:5050"}).status_code == 403
for host in ("192.168.1.168:5050", "127.0.0.1:5051", "10.0.2.2:5051", "[::1]:5050", "localhost:5050"):
    assert c.get("/api/state", headers={"Host": host}).status_code == 200, host
print("OK: solo se aceptan IP, localhost y el nombre de la PC")

# --- cabeceras: sin scripts de fuera, sin incrustar la web en otra página ---
h = c.get("/").headers
assert "script-src 'self'" in h["Content-Security-Policy"] and "frame-ancestors 'none'" in h["Content-Security-Policy"]
assert h["X-Frame-Options"] == "DENY" and h["X-Content-Type-Options"] == "nosniff"
print("OK: Content-Security-Policy y cabeceras de seguridad")

# --- el token del bot no sale de la PC ---
st = c.get("/api/state").get_json()["settings"]
assert "telegram_bot_token" not in st and st["telegram_bot_set"] == "1", "el estado no lleva el token"
assert b"TOKEN-DE-PRUEBA" not in c.get("/api/state").data
assert c.post("/api/settings", json={"telegram_bot_token": ""}).status_code == 200 and tok() == "TOKEN-DE-PRUEBA", "vacío no lo borra"
c.post("/api/settings", json={"telegram_bot_token": "-"})
assert tok() == "" and c.get("/api/state").get_json()["settings"]["telegram_bot_set"] == "0", "«-» lo quita"
c.post("/api/settings", json={"telegram_bot_token": "TOKEN-DE-PRUEBA"})
assert tok() == "TOKEN-DE-PRUEBA"
print("OK: el token del bot no se envía a la web ni al móvil")

# --- colores: solo #hex (se pintan dentro de style="…") ---
bad = 'red;background:url(http://x)" onmouseover="alert(1)'
r = c.post("/api/people", json={"name": "Prueba color", "color": bad})
assert r.status_code in (200, 201), r.get_data(as_text=True)
color_guardado = db.execute("SELECT color FROM people WHERE name = 'Prueba color'").fetchone()[0]
# un color inválido se cambia por uno de la paleta (ya no siempre el azul: se busca uno libre)
assert re.fullmatch(r"#[0-9a-fA-F]{6}", color_guardado), color_guardado
c.post("/api/settings", json={"weekend_letter_color": bad})
assert db.execute("SELECT value FROM settings WHERE key = 'weekend_letter_color'").fetchone()[0].startswith("#")
c.post("/api/settings", json={"weekend_letter_color": "#e74c3c"})
assert db.execute("SELECT value FROM settings WHERE key = 'weekend_letter_color'").fetchone()[0] == "#e74c3c"
print("OK: colores no válidos se cambian por el de defecto")

# --- importar una base preparada: sin triggers ajenos y sin cambiar el token ---
evil_db = os.path.join(tempfile.mkdtemp(), "mala.db")
shutil.copyfile(tmp, evil_db)
e = sqlite3.connect(evil_db)
e.execute("CREATE TRIGGER malo AFTER INSERT ON assignments BEGIN DELETE FROM people; END")
e.execute("CREATE VIEW vista_mala AS SELECT 1")
e.execute("UPDATE settings SET value = 'TOKEN-AJENO' WHERE key = 'telegram_bot_token'")
e.commit()
e.close()
with open(evil_db, "rb") as f:
    r = c.post("/api/import/sqlite", data={"file": (io.BytesIO(f.read()), "mala.db")})
assert r.status_code == 200, r.get_data(as_text=True)
db.close()
db = sqlite3.connect(tmp)
names = {row[0] for row in db.execute("SELECT name FROM sqlite_master WHERE type IN ('trigger', 'view')")}
assert "malo" not in names and "vista_mala" not in names, names
assert any(n.startswith("st_") for n in names), "los triggers de sincronización se vuelven a crear"
assert tok() == "TOKEN-DE-PRUEBA", "se conserva el token de esta PC"
print("OK: importar SQLite quita triggers y vistas ajenos y conserva el token")
