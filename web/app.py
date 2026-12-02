import os

from flask import Flask, render_template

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
