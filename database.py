import os
import sqlite3

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DB_PATH = os.environ.get("SHIFTER_DB_PATH") or os.path.join(BASE_DIR, "data", "shifter.db")

DEFAULT_SETTINGS = {
    "theme": "dark",
    "first_day": "monday",
    "show_week_of_month": "1",
    "highlight_weekends": "1",
    "weekly_hours_target": "40",
}

DEFAULT_SHIFTS = [
    ("Mañana", "M", "#f6a92b", "07:00", "15:00", 1, 0),
    ("Tarde", "T", "#e8753a", "15:00", "23:00", 2, 0),
    ("Noche", "N", "#7b6cf0", "15:00", "07:00", 3, 0),
    ("Libre", "L", "#9aa0a6", None, None, 4, 1),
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
            is_off INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE IF NOT EXISTS people (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            name TEXT NOT NULL,
            color TEXT NOT NULL DEFAULT '#4da3ff',
            is_primary INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE IF NOT EXISTS assignments (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            person_id INTEGER NOT NULL REFERENCES people(id) ON DELETE CASCADE,
            date TEXT NOT NULL,
            shift_id INTEGER NOT NULL REFERENCES shifts(id) ON DELETE CASCADE,
            task TEXT NOT NULL DEFAULT '',
            custom_start TEXT,
            custom_end TEXT
        );
        """
    )
    for key, value in DEFAULT_SETTINGS.items():
        conn.execute("INSERT OR IGNORE INTO settings (key, value) VALUES (?, ?)", (key, value))
    if conn.execute("SELECT COUNT(*) AS c FROM shifts").fetchone()["c"] == 0:
        conn.executemany(
            "INSERT INTO shifts (name, abbr, color, start_time, end_time, sort_order, is_off) "
            "VALUES (?, ?, ?, ?, ?, ?, ?)",
            DEFAULT_SHIFTS,
        )
    if conn.execute("SELECT COUNT(*) AS c FROM people").fetchone()["c"] == 0:
        conn.execute("INSERT INTO people (name, color, is_primary) VALUES (?, ?, 1)", ("Yo", "#4da3ff"))
    conn.commit()
    conn.close()
