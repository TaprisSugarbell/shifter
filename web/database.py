import json
import os
import sqlite3

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.environ.get("SHIFTER_DB_PATH") or os.path.join(BASE_DIR, "data", "shifter.db")
# El token del bot vive en su propio archivo, nunca en la base: así no viaja en copias, exportaciones ni planes.
TOKEN_PATH = os.path.join(os.path.dirname(DB_PATH), "bot_token.txt")


def read_bot_token():
    try:
        with open(TOKEN_PATH, encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


def write_bot_token(value):
    value = str(value or "").strip()
    os.makedirs(os.path.dirname(TOKEN_PATH), exist_ok=True)
    if not value:
        try:
            os.remove(TOKEN_PATH)
        except OSError:
            pass
        return
    with open(TOKEN_PATH, "w", encoding="utf-8") as f:
        f.write(value)


def move_token_out_of_db(conn):
    """Saca el token de la base (y de las copias de seguridad) a su archivo: una vez y en silencio."""
    row = conn.execute("SELECT value FROM settings WHERE key = 'telegram_bot_token'").fetchone()
    token = (row["value"] if row and row["value"] else "").strip()
    if not token:
        return
    if not read_bot_token():
        write_bot_token(token)
    conn.execute("UPDATE settings SET value = '' WHERE key = 'telegram_bot_token'")
    conn.commit()
    conn.execute("VACUUM")  # que no quede en páginas libres del archivo
    scrub_backups(token)


def scrub_backups(token):
    """Borra el token de las copias ya hechas: estaban guardadas con él dentro."""
    folder = os.path.join(os.path.dirname(DB_PATH), "backups")
    if not os.path.isdir(folder):
        return
    for name in os.listdir(folder):
        if not name.endswith(".db"):
            continue
        path = os.path.join(folder, name)
        try:
            old = sqlite3.connect(path)
            try:
                if not old.execute("SELECT 1 FROM settings WHERE key = 'telegram_bot_token' AND value != ''").fetchone():
                    continue
                old.execute("UPDATE settings SET value = '' WHERE key = 'telegram_bot_token'")
                old.commit()
                old.execute("VACUUM")
            finally:
                old.close()
        except sqlite3.Error:
            continue

DEFAULT_SETTINGS = {
    "theme": "dark",
    "first_day": "monday",
    "show_week_of_month": "1",
    "show_week_hours": "1",
    "highlight_weekends": "1",
    "weekly_hours_target": "40",
    "weekend_border_color": "#f1c40f",
    "weekend_letter_color": "#e74c3c",
    "pay_day": "22",
    "meeting_day": "0",
    "export_tasks": "0",
    "show_adjacent_days": "1",
    "mt_ask": "0",
    "swap_overlay_letters": "1",
    "swap_highlight_cells": "1",
    "telegram_bot_token": "",
    "utc_clock": "0",  # reloj: 0 ninguno, 1 UTC, 2 el mío (UTC−6 + utc_offset min)
    "utc_offset": "5",  # minutos que va adelantado «mi UTC»
    "stats_v2": "0",  # estadísticas nuevas (experimental)
    "finance_enabled": "0",  # sección Finanzas (salario aproximado del día de pago)
    "finance": "",  # JSON: tarifas y, por persona, su base y aumentos (ver finance.py)
}

DEFAULT_SHIFTS = [
    ("Mañana", "M", "#f6a92b", "07:00", "15:00", 1, 0, "mañana"),
    ("Tarde", "T", "#e8753a", "15:00", "23:00", 2, 0, "tarde"),
    ("Noche", "N", "#7b6cf0", "15:00", "07:00", 3, 0, "noche"),
    ("Libre", "L", "#9aa0a6", None, None, 4, 1, "libre"),
    ("Descanso", "D", "#7b8794", None, None, 5, 1, "descanso"),
    ("Asueto", "A", "#2dd4bf", "00:00", "23:59", 6, 0, "asueto"),
    ("Incapacidad", "I", "#94a3b8", None, None, 7, 0, "incapacidad"),
    ("Vacación", "V", "#10b981", None, None, 8, 1, "vacacion"),
    ("No trabajado", "NT", "#64748b", None, None, 9, 1, "notrabajado"),
    ("Permiso", "P", "#f59e0b", None, None, 10, 0, "permiso"),
    ("Promoción", "PM", "#c084fc", None, None, 11, 1, "promocion"),
]


def get_db():
    conn = sqlite3.connect(DB_PATH, timeout=10)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


def init_db():
    os.makedirs(os.path.dirname(DB_PATH), exist_ok=True)
    conn = get_db()
    conn.executescript(
        """
        CREATE TABLE IF NOT EXISTS settings (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL
        );
        CREATE TABLE IF NOT EXISTS shifts (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL,
            abbr TEXT NOT NULL,
            color TEXT NOT NULL DEFAULT '#888888',
            start_time TEXT,
            end_time TEXT,
            sort_order INTEGER NOT NULL DEFAULT 0,
            is_off INTEGER NOT NULL DEFAULT 0,
            shift_group TEXT NOT NULL DEFAULT ''
        );
        CREATE TABLE IF NOT EXISTS people (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL,
            color TEXT NOT NULL DEFAULT '#4da3ff',
            is_primary INTEGER NOT NULL DEFAULT 0,
            emoji TEXT NOT NULL DEFAULT '',
            nick TEXT NOT NULL DEFAULT ''
        );
        CREATE TABLE IF NOT EXISTS assignments (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            person_id INTEGER NOT NULL REFERENCES people(id) ON DELETE CASCADE,
            date TEXT NOT NULL,
            shift_id INTEGER NOT NULL REFERENCES shifts(id) ON DELETE CASCADE,
            task TEXT NOT NULL DEFAULT '',
            custom_start TEXT,
            custom_end TEXT,
            is_lead INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE IF NOT EXISTS swaps (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            person_a INTEGER NOT NULL REFERENCES people(id) ON DELETE CASCADE,
            person_b INTEGER NOT NULL REFERENCES people(id) ON DELETE CASCADE,
            ids_a TEXT NOT NULL DEFAULT '[]',
            ids_b TEXT NOT NULL DEFAULT '[]',
            status TEXT NOT NULL DEFAULT 'pendiente',
            exception INTEGER NOT NULL DEFAULT 0,
            created_at TEXT NOT NULL DEFAULT (datetime('now', 'localtime'))
        );
        CREATE TABLE IF NOT EXISTS manual_changes (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            person_id INTEGER NOT NULL REFERENCES people(id) ON DELETE CASCADE,
            date TEXT NOT NULL,
            created_at TEXT NOT NULL DEFAULT (datetime('now', 'localtime')),
            UNIQUE (person_id, date)
        );
        -- Ficha de usuario: una fila por persona (1:1 con people).
        CREATE TABLE IF NOT EXISTS users (
            person_id INTEGER PRIMARY KEY REFERENCES people(id) ON DELETE CASCADE,
            phone TEXT NOT NULL DEFAULT '',
            email TEXT NOT NULL DEFAULT '',
            telegram TEXT NOT NULL DEFAULT '',
            employee_no TEXT NOT NULL DEFAULT '',
            hired_on TEXT NOT NULL DEFAULT '',
            notes TEXT NOT NULL DEFAULT '',
            created_at TEXT NOT NULL DEFAULT (datetime('now', 'localtime')),
            updated_at TEXT NOT NULL DEFAULT (datetime('now', 'localtime'))
        );
        -- Saldo de horas: + se le deben horas a la persona (trabajó de más), − la persona debe horas.
        -- Lo generan los ajustes propios que suman o quitan turnos (swap_id) o se anota a mano.
        CREATE TABLE IF NOT EXISTS balance (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            person_id INTEGER NOT NULL REFERENCES people(id) ON DELETE CASCADE,
            date TEXT NOT NULL,
            minutes INTEGER NOT NULL,
            reason TEXT NOT NULL DEFAULT '',
            swap_id INTEGER REFERENCES swaps(id) ON DELETE CASCADE,
            created_at TEXT NOT NULL DEFAULT (datetime('now', 'localtime'))
        );
        CREATE INDEX IF NOT EXISTS idx_balance_person ON balance(person_id, date);
        CREATE INDEX IF NOT EXISTS idx_assignments_date ON assignments(date);
        CREATE INDEX IF NOT EXISTS idx_assignments_person_date ON assignments(person_id, date);
        CREATE INDEX IF NOT EXISTS idx_swaps_status ON swaps(status);
        """
    )
    shift_cols = {row[1] for row in conn.execute("PRAGMA table_info(shifts)")}
    if "shift_group" not in shift_cols:
        conn.execute("ALTER TABLE shifts ADD COLUMN shift_group TEXT NOT NULL DEFAULT ''")
    people_cols = {row[1] for row in conn.execute("PRAGMA table_info(people)")}
    if "emoji" not in people_cols:
        conn.execute("ALTER TABLE people ADD COLUMN emoji TEXT NOT NULL DEFAULT ''")
    if "nick" not in people_cols:
        conn.execute("ALTER TABLE people ADD COLUMN nick TEXT NOT NULL DEFAULT ''")
    if "pinned" not in people_cols:
        conn.execute("ALTER TABLE people ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
    if "pin_order" not in people_cols:
        conn.execute("ALTER TABLE people ADD COLUMN pin_order INTEGER NOT NULL DEFAULT 0")
    try:
        swap_cols = {row[1] for row in conn.execute("PRAGMA table_info(swaps)")}
        if "exception" not in swap_cols:
            conn.execute("ALTER TABLE swaps ADD COLUMN exception INTEGER NOT NULL DEFAULT 0")
        if "note" not in swap_cols:
            conn.execute("ALTER TABLE swaps ADD COLUMN note TEXT NOT NULL DEFAULT ''")
        if "option" not in swap_cols:
            conn.execute("ALTER TABLE swaps ADD COLUMN option TEXT NOT NULL DEFAULT ''")
        if "targets" not in swap_cols:
            conn.execute("ALTER TABLE swaps ADD COLUMN targets TEXT NOT NULL DEFAULT ''")
        if "prev" not in swap_cols:
            conn.execute("ALTER TABLE swaps ADD COLUMN prev TEXT NOT NULL DEFAULT ''")
        if "reason" not in swap_cols:
            conn.execute("ALTER TABLE swaps ADD COLUMN reason TEXT NOT NULL DEFAULT ''")
        if "minutes" not in swap_cols:
            conn.execute("ALTER TABLE swaps ADD COLUMN minutes INTEGER NOT NULL DEFAULT 0")
    except sqlite3.Error:
        pass
    migrate_swaps_keep_on_delete(conn)
    a_cols = {row[1] for row in conn.execute("PRAGMA table_info(assignments)")}
    if "is_lead" not in a_cols:
        conn.execute("ALTER TABLE assignments ADD COLUMN is_lead INTEGER NOT NULL DEFAULT 0")
    for name, group in [("Mañana", "mañana"), ("Tarde", "tarde"), ("Noche", "noche"), ("Libre", "libre"), ("Descanso", "descanso")]:
        conn.execute(
            "UPDATE shifts SET shift_group = ? WHERE name = ? AND shift_group = ''", (group, name)
        )
    for key, value in DEFAULT_SETTINGS.items():
        conn.execute("INSERT OR IGNORE INTO settings (key, value) VALUES (?, ?)", (key, value))
    if conn.execute("SELECT COUNT(*) AS c FROM shifts").fetchone()["c"] == 0:
        conn.executemany(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            DEFAULT_SHIFTS,
        )
    if conn.execute("SELECT COUNT(*) AS c FROM people").fetchone()["c"] == 0:
        conn.execute("INSERT INTO people (name, color, is_primary) VALUES (?, ?, 1)", ("Yo", "#4da3ff"))
    a_shift = conn.execute("SELECT id FROM shifts WHERE abbr = 'A' LIMIT 1").fetchone()
    as_shift = conn.execute("SELECT id FROM shifts WHERE abbr = 'AS' AND shift_group = 'asueto' LIMIT 1").fetchone()
    if a_shift:
        conn.execute("UPDATE shifts SET shift_group = 'asueto' WHERE id = ? AND shift_group = ''", (a_shift["id"],))
        if as_shift:
            conn.execute("UPDATE assignments SET shift_id = ? WHERE shift_id = ?", (a_shift["id"], as_shift["id"]))
            conn.execute("DELETE FROM shifts WHERE id = ?", (as_shift["id"],))
    elif not conn.execute("SELECT 1 FROM shifts WHERE shift_group = 'asueto'").fetchone():
        order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
        conn.execute(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
            "VALUES ('Asueto', 'A', '#2dd4bf', '00:00', '23:59', ?, 0, 'asueto')",
            (order,),
        )
    if not conn.execute("SELECT 1 FROM shifts WHERE shift_group = 'incapacidad'").fetchone():
        order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
        conn.execute(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
            "VALUES ('Incapacidad', 'I', '#94a3b8', NULL, NULL, ?, 0, 'incapacidad')",
            (order,),
        )
    if not conn.execute("SELECT 1 FROM shifts WHERE shift_group = 'vacacion'").fetchone():
        order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
        conn.execute(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
            "VALUES ('Vacación', 'V', '#10b981', NULL, NULL, ?, 1, 'vacacion')",
            (order,),
        )
    if not conn.execute("SELECT 1 FROM shifts WHERE shift_group = 'notrabajado'").fetchone():
        order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
        conn.execute(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
            "VALUES ('No trabajado', 'NT', '#64748b', NULL, NULL, ?, 1, 'notrabajado')",
            (order,),
        )
    if not conn.execute("SELECT 1 FROM shifts WHERE shift_group = 'permiso'").fetchone():
        order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
        conn.execute(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
            "VALUES ('Permiso', 'P', '#f59e0b', NULL, NULL, ?, 0, 'permiso')",
            (order,),
        )
    if not conn.execute("SELECT 1 FROM shifts WHERE shift_group = 'promocion'").fetchone():
        order = conn.execute("SELECT COALESCE(MAX(sort_order), 0) + 1 AS o FROM shifts").fetchone()["o"]
        conn.execute(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off, shift_group) "
            "VALUES ('Promoción', 'PM', '#c084fc', NULL, NULL, ?, 1, 'promocion')",
            (order,),
        )
    conn.execute("UPDATE shifts SET is_off = 0 WHERE shift_group = 'permiso'")
    remove_duplicate_assignments(conn)
    move_token_out_of_db(conn)  # el token del bot pasa a data/bot_token.txt (y se limpia de las copias)
    sync_users(conn)
    conn.commit()
    conn.close()


def remove_duplicate_assignments(conn):
    """Quita turnos repetidos (misma persona, día y turno) que dejaba «Añadir» del panel del día al pulsarlo
    varias veces. Se queda el más antiguo; no se toca uno que use un cambio de turno."""
    dups = conn.execute(
        "SELECT person_id, date, shift_id FROM assignments GROUP BY person_id, date, shift_id HAVING COUNT(*) > 1"
    ).fetchall()
    if not dups:
        return 0
    used = set()
    for row in conn.execute("SELECT ids_a, ids_b FROM swaps"):
        for col in (row["ids_a"], row["ids_b"]):
            try:
                used.update(int(x) for x in json.loads(col or "[]"))
            except (ValueError, TypeError):
                pass
    removed = 0
    for d in dups:
        ids = [r["id"] for r in conn.execute(
            "SELECT id FROM assignments WHERE person_id = ? AND date = ? AND shift_id = ? ORDER BY id",
            (d["person_id"], d["date"], d["shift_id"]))]
        keep = next((i for i in ids if i in used), ids[0])
        for i in ids:
            if i != keep and i not in used:
                conn.execute("DELETE FROM assignments WHERE id = ?", (i,))
                removed += 1
    return removed


def migrate_swaps_keep_on_delete(conn):
    """Los cambios de turno ya no se borran al borrar a una persona (estropearía los de las demás):
    se quita el ON DELETE CASCADE hacia people y se guarda el nombre de cada lado (name_a, name_b)."""
    fks = [row for row in conn.execute("PRAGMA foreign_key_list(swaps)") if row["table"] == "people"]
    cols = {row[1] for row in conn.execute("PRAGMA table_info(swaps)")}
    if not fks and {"name_a", "name_b"} <= cols:
        return
    conn.commit()
    conn.execute("PRAGMA foreign_keys = OFF")  # que DROP no borre en cascada el saldo ligado a los cambios
    try:
        conn.executescript(
            """
            BEGIN;
            CREATE TABLE swaps_new (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                person_a INTEGER NOT NULL,
                person_b INTEGER NOT NULL,
                ids_a TEXT NOT NULL DEFAULT '[]',
                ids_b TEXT NOT NULL DEFAULT '[]',
                status TEXT NOT NULL DEFAULT 'pendiente',
                created_at TEXT NOT NULL DEFAULT (datetime('now', 'localtime')),
                exception INTEGER NOT NULL DEFAULT 0,
                note TEXT NOT NULL DEFAULT '',
                option TEXT NOT NULL DEFAULT '',
                targets TEXT NOT NULL DEFAULT '',
                prev TEXT NOT NULL DEFAULT '',
                reason TEXT NOT NULL DEFAULT '',
                minutes INTEGER NOT NULL DEFAULT 0,
                name_a TEXT NOT NULL DEFAULT '',
                name_b TEXT NOT NULL DEFAULT ''
            );
            INSERT INTO swaps_new (id, person_a, person_b, ids_a, ids_b, status, created_at, exception, note, option,
                                   targets, prev, reason, minutes, name_a, name_b)
            SELECT s.id, s.person_a, s.person_b, s.ids_a, s.ids_b, s.status, s.created_at, s.exception, s.note, s.option,
                   s.targets, s.prev, s.reason, s.minutes,
                   COALESCE((SELECT name FROM people WHERE id = s.person_a), ''),
                   COALESCE((SELECT name FROM people WHERE id = s.person_b), '')
            FROM swaps s;
            DROP TABLE swaps;
            ALTER TABLE swaps_new RENAME TO swaps;
            CREATE INDEX IF NOT EXISTS idx_swaps_status ON swaps(status);
            COMMIT;
            """
        )
    finally:
        conn.execute("PRAGMA foreign_keys = ON")


USER_FIELDS = ("phone", "email", "telegram", "employee_no", "hired_on", "notes")
PEOPLE_SQL = (
    "SELECT p.*, " + ", ".join(f"COALESCE(u.{f}, '') AS {f}" for f in USER_FIELDS) + " "
    "FROM people p LEFT JOIN users u ON u.person_id = p.id ORDER BY p.is_primary DESC, p.name"
)


def sync_users(conn):
    """Garantiza que cada persona tenga su ficha de usuario."""
    conn.execute("INSERT OR IGNORE INTO users (person_id) SELECT id FROM people")


def save_user(conn, person_id, data):
    """Guarda los campos de ficha presentes en data (los ausentes no se tocan)."""
    sync_users(conn)
    limits = {"notes": 1000}
    fields = {f: str(data.get(f) or "").strip()[: limits.get(f, 120)] for f in USER_FIELDS if f in data}
    if not fields:
        return
    sets = ", ".join(f"{f} = ?" for f in fields)
    conn.execute(
        f"UPDATE users SET {sets}, updated_at = datetime('now', 'localtime') WHERE person_id = ?",
        (*fields.values(), person_id),
    )
