import os
import sqlite3

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.environ.get("SHIFTER_DB_PATH") or os.path.join(BASE_DIR, "data", "shifter.db")

DEFAULT_SETTINGS = {
    "theme": "dark",
    "first_day": "monday",
    "show_week_of_month": "1",
    "show_week_hours": "1",
    "highlight_weekends": "1",
    "weekly_hours_target": "40",
    "weekend_border_color": "#f1c40f",
    "weekend_letter_color": "#e74c3c",
    "pay_day": "0",
    "meeting_day": "0",
    "export_tasks": "0",
}

DEFAULT_SHIFTS = [
    ("Mañana", "M", "#f6a92b", "07:00", "15:00", 1, 0, "mañana"),
    ("Tarde", "T", "#e8753a", "15:00", "23:00", 2, 0, "tarde"),
    ("Noche", "N", "#7b6cf0", "15:00", "07:00", 3, 0, "noche"),
    ("Libre", "L", "#9aa0a6", None, None, 4, 1, "libre"),
    ("Descanso", "D", "#7b8794", None, None, 5, 1, "descanso"),
    ("Asueto", "A", "#2dd4bf", "00:00", "23:59", 6, 0, "asueto"),
]


def get_db():
    conn = sqlite3.connect(DB_PATH)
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
    try:
        swap_cols = {row[1] for row in conn.execute("PRAGMA table_info(swaps)")}
        if "exception" not in swap_cols:
            conn.execute("ALTER TABLE swaps ADD COLUMN exception INTEGER NOT NULL DEFAULT 0")
    except sqlite3.Error:
        pass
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
    conn.commit()
    conn.close()
