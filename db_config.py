import ctypes
import json
import os
import socket
import sqlite3
import sys
import time
from dotenv import load_dotenv

if getattr(sys, "frozen", False):
    BASE_DIR = sys._MEIPASS
else:
    BASE_DIR = os.path.dirname(os.path.abspath(__file__))

ENV_PATH = os.path.join(BASE_DIR, ".env")
load_dotenv(ENV_PATH)

LOCAL_QUEUE_DB = os.path.join(BASE_DIR, "local_queue.db")
SCAN_LOCK_MAX_AGE_SECONDS = 6 * 3600  # 6 hours stale-lock safeguard


def is_network_path(path: str) -> bool:
    """Return True if path is a UNC share or on a Windows mapped network drive (DRIVE_REMOTE)."""
    if not path:
        return False
    p = path.strip()
    if p.startswith("\\\\") or p.startswith("//"):
        return True
    if os.name == "nt" and len(p) >= 2 and p[1] == ":" and p[0].isalpha():
        try:
            drive_root = f"{p[0].upper()}:\\"
            return ctypes.windll.kernel32.GetDriveTypeW(drive_root) == 4  # DRIVE_REMOTE
        except Exception:
            return False
    return False


def resolve_db_path(raw_path: str = None) -> str:
    """Resolve DB_PATH from argument or environment; defaults to local jukebox.db."""
    if raw_path is None:
        load_dotenv(ENV_PATH, override=True)
        raw_path = os.getenv("DB_PATH", "")

    raw_path = (raw_path or "").strip()
    if not raw_path:
        return os.path.join(BASE_DIR, "jukebox.db")

    if len(raw_path) == 2 and raw_path[1] == ":" and raw_path[0].isalpha():
        raw_path = raw_path + "\\"

    norm = os.path.normpath(raw_path)
    lower = norm.lower()
    if not (lower.endswith(".db") or lower.endswith(".sqlite") or lower.endswith(".sqlite3")):
        norm = os.path.join(norm, "jukebox.db")
    return norm


def connect_shared_db(db_path: str = None, attach_local_queue: bool = False, timeout: int = 30) -> sqlite3.Connection:
    """Open SQLite connection with SMB-safe journal mode and optional local_q attachment."""
    target = resolve_db_path(db_path)
    conn = sqlite3.connect(target, timeout=timeout)
    conn.execute(f"PRAGMA busy_timeout = {int(timeout * 1000)}")
    if is_network_path(target):
        conn.execute("PRAGMA journal_mode = DELETE")
    else:
        conn.execute("PRAGMA journal_mode = WAL")
    conn.execute("PRAGMA foreign_keys = ON")

    if attach_local_queue:
        conn.execute("ATTACH DATABASE ? AS local_q", (LOCAL_QUEUE_DB,))
        conn.execute("PRAGMA local_q.journal_mode = WAL")
    return conn


def get_scan_lock_path(db_path: str = None) -> str:
    """Return path to the shared scan lock file located next to the database."""
    target = resolve_db_path(db_path)
    return os.path.join(os.path.dirname(target), "jukebox_scan.lock")


def read_scan_lock(db_path: str = None):
    """Return active lock info dict if another scan is running, else None."""
    lock_path = get_scan_lock_path(db_path)
    if not os.path.exists(lock_path):
        return None
    try:
        with open(lock_path, "r", encoding="utf-8") as f:
            info = json.load(f)
        started_at = float(info.get("started_at", 0))
        if time.time() - started_at > SCAN_LOCK_MAX_AGE_SECONDS:
            try:
                os.remove(lock_path)
            except OSError:
                pass
            return None
        return info
    except Exception:
        return None


def acquire_scan_lock(scan_type: str = "scan", db_path: str = None):
    """Acquire shared scan lock next to the DB. Returns (True, None) or (False, existing_info)."""
    existing = read_scan_lock(db_path)
    current_host = socket.gethostname()
    current_pid = os.getpid()
    if existing:
        if not (existing.get("host") == current_host and existing.get("pid") == current_pid):
            return False, existing

    lock_path = get_scan_lock_path(db_path)
    payload = {
        "host": current_host,
        "pid": current_pid,
        "type": scan_type,
        "started_at": time.time(),
    }
    try:
        with open(lock_path, "w", encoding="utf-8") as f:
            json.dump(payload, f)
    except Exception as e:
        print(f"⚠️ Impossible d'écrire le verrou de scan ({lock_path}): {e}")
    return True, None


def release_scan_lock(db_path: str = None):
    """Release shared scan lock if owned by this host/pid."""
    lock_path = get_scan_lock_path(db_path)
    if not os.path.exists(lock_path):
        return
    try:
        with open(lock_path, "r", encoding="utf-8") as f:
            info = json.load(f)
        if info.get("host") == socket.gethostname() and info.get("pid") == os.getpid():
            os.remove(lock_path)
    except Exception:
        try:
            os.remove(lock_path)
        except OSError:
            pass
