"""
تخزين بسيط وواضح على SQLite. كل دالة مفهومة ومكشوفة — ماكو شي مخفي.
"""
import json
import sqlite3
import threading
import time

DB_NAME = "userbot.db"
_lock = threading.Lock()
_conn = None


def conn() -> sqlite3.Connection:
    global _conn
    if _conn is None:
        _conn = sqlite3.connect(DB_NAME, check_same_thread=False)
        _conn.execute("PRAGMA journal_mode=WAL;")
        _conn.row_factory = sqlite3.Row
        _init(_conn)
    return _conn


def _init(c: sqlite3.Connection):
    c.executescript(
        """
        CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT);
        CREATE TABLE IF NOT EXISTS filters (
            trigger TEXT PRIMARY KEY, reply TEXT, mode TEXT DEFAULT 'exact'
        );
        CREATE TABLE IF NOT EXISTS shortcuts (name TEXT PRIMARY KEY, expansion TEXT);
        CREATE TABLE IF NOT EXISTS routes (
            src INTEGER, dst INTEGER, PRIMARY KEY (src, dst)
        );
        CREATE TABLE IF NOT EXISTS welcomes (chat_id INTEGER PRIMARY KEY, text TEXT);
        """
    )
    c.commit()


# ----------------------------- إعدادات عامة (مفتاح/قيمة) -----------------------------

def set_setting(key: str, value):
    with _lock:
        conn().execute(
            "INSERT INTO settings(key, value) VALUES(?,?) "
            "ON CONFLICT(key) DO UPDATE SET value=excluded.value",
            (key, json.dumps(value)),
        )
        conn().commit()


def get_setting(key: str, default=None):
    row = conn().execute("SELECT value FROM settings WHERE key=?", (key,)).fetchone()
    if row is None:
        return default
    try:
        return json.loads(row["value"])
    except Exception:
        return default


def toggle(key: str, default=False) -> bool:
    new = not get_setting(key, default)
    set_setting(key, new)
    return new


# ----------------------------- الردود التلقائية (الفلاتر) -----------------------------

def add_filter(trigger: str, reply: str, mode: str = "exact"):
    with _lock:
        conn().execute(
            "INSERT INTO filters(trigger, reply, mode) VALUES(?,?,?) "
            "ON CONFLICT(trigger) DO UPDATE SET reply=excluded.reply, mode=excluded.mode",
            (trigger.strip().lower(), reply, mode),
        )
        conn().commit()


def del_filter(trigger: str) -> bool:
    with _lock:
        cur = conn().execute("DELETE FROM filters WHERE trigger=?", (trigger.strip().lower(),))
        conn().commit()
        return cur.rowcount > 0


def list_filters():
    return [dict(r) for r in conn().execute("SELECT * FROM filters").fetchall()]


# ----------------------------- الاختصارات -----------------------------

def add_shortcut(name: str, expansion: str):
    with _lock:
        conn().execute(
            "INSERT INTO shortcuts(name, expansion) VALUES(?,?) "
            "ON CONFLICT(name) DO UPDATE SET expansion=excluded.expansion",
            (name, expansion),
        )
        conn().commit()


def del_shortcut(name: str) -> bool:
    with _lock:
        cur = conn().execute("DELETE FROM shortcuts WHERE name=?", (name,))
        conn().commit()
        return cur.rowcount > 0


def shortcuts() -> dict:
    return {r["name"]: r["expansion"] for r in conn().execute("SELECT * FROM shortcuts").fetchall()}


# ----------------------------- مسارات النسخ بين القنوات -----------------------------

def add_route(src: int, dst: int):
    with _lock:
        conn().execute("INSERT OR IGNORE INTO routes(src, dst) VALUES(?,?)", (src, dst))
        conn().commit()


def del_route(src: int, dst: int) -> bool:
    with _lock:
        cur = conn().execute("DELETE FROM routes WHERE src=? AND dst=?", (src, dst))
        conn().commit()
        return cur.rowcount > 0


def routes_for(src: int):
    return [r["dst"] for r in conn().execute("SELECT dst FROM routes WHERE src=?", (src,)).fetchall()]


def all_routes():
    return [dict(r) for r in conn().execute("SELECT * FROM routes").fetchall()]


# ----------------------------- رسائل الترحيب -----------------------------

def set_welcome(chat_id: int, text: str):
    with _lock:
        conn().execute(
            "INSERT INTO welcomes(chat_id, text) VALUES(?,?) "
            "ON CONFLICT(chat_id) DO UPDATE SET text=excluded.text",
            (chat_id, text),
        )
        conn().commit()


def get_welcome(chat_id: int):
    row = conn().execute("SELECT text FROM welcomes WHERE chat_id=?", (chat_id,)).fetchone()
    return row["text"] if row else None


def del_welcome(chat_id: int) -> bool:
    with _lock:
        cur = conn().execute("DELETE FROM welcomes WHERE chat_id=?", (chat_id,))
        conn().commit()
        return cur.rowcount > 0
