from flask import Flask, render_template

from database import init_db
from routes import api

app = Flask(__name__)
app.register_blueprint(api)
app.config["MAX_CONTENT_LENGTH"] = 64 * 1024 * 1024


@app.get("/")
def index():
    return render_template("index.html")


init_db()

if __name__ == "__main__":
    app.run(host="127.0.0.1", port=5050, debug=True, use_reloader=False)
