import ipaddress
import os
import socket
from urllib.parse import urlsplit

from flask import Flask, jsonify, render_template, request

from backups import backups, ensure_daily
from database import get_db, init_db
from routes import api
from sync import init_sync, sync

app = Flask(__name__)
app.register_blueprint(api)
app.register_blueprint(sync)
app.register_blueprint(backups)
app.config["MAX_CONTENT_LENGTH"] = 64 * 1024 * 1024


@app.get("/")
def index():
    return render_template("index.html")


_LOCAL_NAMES = {"localhost", socket.gethostname().lower()}
_SAFE_METHODS = {"GET", "HEAD", "OPTIONS"}
CSP = (
    "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; "
    "img-src 'self' data: blob:; connect-src 'self'; object-src 'none'; base-uri 'none'; "
    "frame-ancestors 'none'; form-action 'self'"
)


def _host_name(host):
    host = (host or "").strip().lower()
    if host.startswith("["):  # [::1]:5050
        return host[1:].split("]", 1)[0]
    return host.rsplit(":", 1)[0] if host.count(":") == 1 else host


def _host_ok(host):
    """Solo IP, localhost o el nombre de esta PC: un dominio ajeno que apunte a la IP de casa
    (DNS rebinding) no puede usar la web desde el navegador de alguien de la red."""
    name = _host_name(host)
    if name in _LOCAL_NAMES or name.endswith(".local") or name.endswith(".localhost"):
        return True
    try:
        ipaddress.ip_address(name)
        return True
    except ValueError:
        return False


@app.before_request
def block_foreign_requests():
    if not _host_ok(request.host):
        return jsonify({"error": "Host no permitido"}), 403
    if request.method in _SAFE_METHODS:
        return None
    # Otra página abierta en el navegador no puede mandar cambios aquí (importar, restaurar, borrar…).
    # La app del móvil y la propia web sí: la app no manda Origin y la web manda el suyo.
    origin = request.headers.get("Origin")
    if origin is not None and (origin == "null" or urlsplit(origin).netloc.lower() != request.host.lower()):
        return jsonify({"error": "Petición de otra página bloqueada"}), 403
    if request.headers.get("Sec-Fetch-Site") == "cross-site":
        return jsonify({"error": "Petición de otra página bloqueada"}), 403
    return None


@app.after_request
def security_headers(resp):
    resp.headers.setdefault("X-Content-Type-Options", "nosniff")
    resp.headers.setdefault("X-Frame-Options", "DENY")
    resp.headers.setdefault("Referrer-Policy", "same-origin")
    if resp.mimetype == "text/html":
        resp.headers.setdefault("Content-Security-Policy", CSP)
    return resp


@app.before_request
def daily_backup():
    # copia de seguridad cada 24 h mientras la web esté en uso (se comprueba como mucho cada 10 min)
    try:
        ensure_daily()
    except Exception:  # una copia fallida nunca debe impedir usar la web
        app.logger.exception("No se pudo hacer la copia de seguridad diaria")


init_db()
_conn = get_db()
init_sync(_conn)  # marcas de tiempo para la sincronización con el móvil
_conn.close()

if __name__ == "__main__":
    from telegram_bot import start_bot_thread

    try:
        ensure_daily(force_check=True)  # copia al arrancar si la última tiene más de 24 h
    except Exception as e:
        print("No se pudo hacer la copia de seguridad:", e)
    start_bot_thread()
    # debug=True expone la consola de Werkzeug (ejecución de código) a toda la red: solo si se pide.
    debug = os.environ.get("SHIFTER_DEBUG") == "1"
    host = os.environ.get("SHIFTER_HOST", "0.0.0.0")
    app.run(host=host, port=int(os.environ.get("SHIFTER_PORT", "5050")), debug=debug, use_reloader=False)
