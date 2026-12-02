import os

from flask import Flask, render_template

from database import get_db, init_db
from routes import api
from sync import init_sync, sync

app = Flask(__name__)
app.register_blueprint(api)
app.register_blueprint(sync)
app.config["MAX_CONTENT_LENGTH"] = 64 * 1024 * 1024


@app.get("/")
def index():
    return render_template("index.html")


init_db()
_conn = get_db()
init_sync(_conn)  # marcas de tiempo para la sincronización con el móvil
_conn.close()

if __name__ == "__main__":
    from telegram_bot import start_bot_thread

    start_bot_thread()
    # debug=True expone la consola de Werkzeug (ejecución de código) a toda la red: solo si se pide.
    debug = os.environ.get("SHIFTER_DEBUG") == "1"
    host = os.environ.get("SHIFTER_HOST", "0.0.0.0")
    app.run(host=host, port=int(os.environ.get("SHIFTER_PORT", "5050")), debug=debug, use_reloader=False)
