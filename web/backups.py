"""Copias de seguridad automáticas (snapshots) de la base: una cada 24 h para poder volver a ese punto.

- Se guardan en data/backups/ (junto a shifter.db) como shifter_AAAA-MM-DD_HH-MM[_motivo].db.
- La copia diaria se hace al arrancar y, mientras la web está abierta, en la primera petición tras 24 h.
- Se conservan las últimas KEEP copias automáticas; las manuales y las de «antes de restaurar» también se
  limitan para no llenar el disco.
- Restaurar hace antes una copia del estado actual, así que también se puede deshacer.
"""
import os
import re
import sqlite3
import time
from datetime import datetime

from flask import Blueprint, jsonify

from database import DB_PATH, init_db

backups = Blueprint("backups", __name__)

KEEP = 30  # copias automáticas (un mes)
KEEP_OTHER = 20  # manuales y «antes de restaurar»
EVERY = 24 * 3600
NAME_RE = re.compile(r"^shifter_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}(-\d{2})?(_[a-z-]+)?\.db$")
_last_check = 0.0


def backup_dir():
    d = os.path.join(os.path.dirname(DB_PATH), "backups")
    os.makedirs(d, exist_ok=True)
    return d


def list_backups():
    items = []
    for name in os.listdir(backup_dir()):
        if not NAME_RE.match(name):
            continue
        path = os.path.join(backup_dir(), name)
        kind = "auto"
        if "_manual" in name:
            kind = "manual"
        elif "_antes-de-restaurar" in name:
            kind = "antes de restaurar"
        items.append({"name": name, "kind": kind, "size": os.path.getsize(path), "mtime": os.path.getmtime(path)})
    items.sort(key=lambda x: x["mtime"], reverse=True)
    return items


def make_snapshot(reason=""):
    """Copia consistente de la base (API de backup de SQLite, aunque la web esté escribiendo)."""
    stamp = datetime.now().strftime("%Y-%m-%d_%H-%M-%S")
    name = f"shifter_{stamp}{'_' + reason if reason else ''}.db"
    dst_path = os.path.join(backup_dir(), name)
    src = sqlite3.connect(DB_PATH, timeout=10)
    dst = sqlite3.connect(dst_path)
    try:
        src.backup(dst)
    finally:
        dst.close()
        src.close()
    _prune()
    return name


def _prune():
    items = list_backups()
    autos = [i for i in items if i["kind"] == "auto"]
    others = [i for i in items if i["kind"] != "auto"]
    for i in autos[KEEP:] + others[KEEP_OTHER:]:
        try:
            os.remove(os.path.join(backup_dir(), i["name"]))
        except OSError:
            pass


def ensure_daily(force_check=False):
    """Hace la copia del día si la última automática tiene más de 24 h (se comprueba como mucho cada 10 min)."""
    global _last_check
    now = time.time()
    if not force_check and now - _last_check < 600:
        return None
    _last_check = now
    if not os.path.exists(DB_PATH):
        return None
    autos = [i for i in list_backups() if i["kind"] == "auto"]
    if autos and now - autos[0]["mtime"] < EVERY:
        return None
    return make_snapshot()


def restore(name):
    if not NAME_RE.match(name or ""):
        raise ValueError("Copia no válida")
    path = os.path.join(backup_dir(), name)
    if not os.path.exists(path):
        raise FileNotFoundError("Copia no encontrada")
    before = make_snapshot("antes-de-restaurar")
    src = sqlite3.connect(path)
    dst = sqlite3.connect(DB_PATH, timeout=10)
    try:
        src.backup(dst)  # se copia dentro de la base abierta: no hace falta parar la web
    finally:
        dst.close()
        src.close()
    init_db()  # por si la copia es de una versión anterior (columnas nuevas)
    return before


@backups.get("/api/backups")
def api_list():
    ensure_daily(force_check=True)
    return jsonify({"backups": list_backups(), "every_hours": EVERY // 3600, "keep": KEEP})


@backups.post("/api/backups")
def api_create():
    return jsonify({"created": make_snapshot("manual"), "backups": list_backups()})


@backups.post("/api/backups/<name>/restore")
def api_restore(name):
    try:
        before = restore(name)
    except (ValueError, FileNotFoundError) as e:
        return jsonify({"error": str(e)}), 404
    from sync import init_sync  # noqa: E402  (las marcas de sincronización vuelven con la copia)
    from database import get_db

    conn = get_db()
    try:
        init_sync(conn)
        # el móvil ve que todo cambió: así descarga la base restaurada
        conn.execute("UPDATE stamps SET ts = CAST(ROUND((julianday('now') - 2440587.5) * 86400000) AS INTEGER)")
        conn.commit()
    finally:
        conn.close()
    return jsonify({"ok": True, "restored": name, "saved_before": before})
