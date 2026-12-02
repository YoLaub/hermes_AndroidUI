import hashlib
import os
import secrets
import sqlite3
import time
from typing import Optional, Tuple

DB_PATH = os.environ.get("MOBILE_RELAY_DB_PATH", "/data/mobile_relay.db")

def get_db():
    os.makedirs(os.path.dirname(DB_PATH), exist_ok=True)
    conn = sqlite3.connect(DB_PATH)
    conn.row_factory = sqlite3.Row
    return conn

def init_db():
    conn = get_db()
    with conn:
        conn.execute("""
            CREATE TABLE IF NOT EXISTS paired_devices (
                device_id TEXT PRIMARY KEY,
                token_hash TEXT NOT NULL,
                device_name TEXT,
                created_at REAL NOT NULL,
                last_seen REAL NOT NULL
            )
        """)
        conn.execute("""
            CREATE TABLE IF NOT EXISTS pairing_codes (
                code TEXT PRIMARY KEY,
                user_id TEXT NOT NULL,
                expires_at REAL NOT NULL
            )
        """)
        conn.execute("""
            CREATE TABLE IF NOT EXISTS profile_tokens (
                profile TEXT PRIMARY KEY,
                token_hash TEXT NOT NULL,
                created_at REAL NOT NULL
            )
        """)
        conn.execute("""
            CREATE TABLE IF NOT EXISTS admin_settings (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
        """)
        conn.execute("""
            CREATE TABLE IF NOT EXISTS audit_logs (
                id TEXT PRIMARY KEY,
                timestamp REAL NOT NULL,
                device_id TEXT,
                profile TEXT,
                operation TEXT,
                status TEXT,
                message TEXT
            )
        """)
        conn.execute("""
            CREATE TABLE IF NOT EXISTS auth_failures (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                identifier TEXT NOT NULL,
                ts REAL NOT NULL
            )
        """)
        conn.execute("CREATE INDEX IF NOT EXISTS idx_auth_failures_identifier_ts ON auth_failures (identifier, ts)")
        conn.execute("""
            CREATE TABLE IF NOT EXISTS pairing_attempts (
                identifier TEXT PRIMARY KEY,
                attempts INTEGER NOT NULL,
                last_attempt REAL NOT NULL
            )
        """)
        # Additive migration: existing clients and outstanding codes remain Android.
        for table in ("paired_devices", "pairing_codes"):
            columns = {row["name"] for row in conn.execute(f"PRAGMA table_info({table})")}
            if "device_kind" not in columns:
                conn.execute(f"ALTER TABLE {table} ADD COLUMN device_kind TEXT NOT NULL DEFAULT 'android'")
        conn.execute("""
            CREATE TABLE IF NOT EXISTS aether_claims (
                code_hash TEXT PRIMARY KEY,
                poll_hash TEXT UNIQUE NOT NULL,
                device_id TEXT NOT NULL,
                device_name TEXT NOT NULL,
                profile TEXT,
                expires_at REAL NOT NULL
            )
        """)
        # Owner profile of an AETHER avatar; Android devices keep NULL.
        columns = {row["name"] for row in conn.execute("PRAGMA table_info(paired_devices)")}
        if "profile" not in columns:
            conn.execute("ALTER TABLE paired_devices ADD COLUMN profile TEXT")
    conn.close()

def _env_number(name: str, default: float) -> float:
    try:
        return float(os.environ.get(name, default))
    except ValueError:
        return float(default)

def auth_limits() -> Tuple[int, int]:
    """(max failures, window seconds) before a source is blocked. 0 failures disables blocking."""
    return (
        int(_env_number("MOBILE_RELAY_AUTH_MAX_FAILURES", 10)),
        int(_env_number("MOBILE_RELAY_AUTH_WINDOW_SECONDS", 300)),
    )

def record_auth_failure(identifier: str, now: Optional[float] = None) -> None:
    """Counts one rejected credential (a presented but invalid token) against a source."""
    conn = get_db()
    with conn:
        conn.execute("INSERT INTO auth_failures (identifier, ts) VALUES (?, ?)", (identifier, now or time.time()))
    conn.close()

def is_auth_blocked(identifier: str, max_failures: Optional[int] = None,
                    window_seconds: Optional[int] = None, now: Optional[float] = None) -> bool:
    default_max, default_window = auth_limits()
    max_failures = default_max if max_failures is None else max_failures
    window_seconds = default_window if window_seconds is None else window_seconds
    if max_failures <= 0:
        return False
    now = now or time.time()
    conn = get_db()
    count = conn.execute(
        "SELECT COUNT(*) FROM auth_failures WHERE identifier = ? AND ts > ?",
        (identifier, now - window_seconds),
    ).fetchone()[0]
    conn.close()
    return count >= max_failures

def retry_after_seconds(identifier: str, window_seconds: Optional[int] = None, now: Optional[float] = None) -> int:
    """Seconds until the oldest counted failure leaves the window (at least 1)."""
    window_seconds = auth_limits()[1] if window_seconds is None else window_seconds
    now = now or time.time()
    conn = get_db()
    row = conn.execute(
        "SELECT MIN(ts) FROM auth_failures WHERE identifier = ? AND ts > ?", (identifier, now - window_seconds)
    ).fetchone()
    conn.close()
    oldest = row[0] if row and row[0] is not None else now
    return max(1, int(oldest + window_seconds - now) + 1)

def purge_old_records(now: Optional[float] = None, audit_retention_days: Optional[float] = None) -> dict:
    """Bounds the tables that only grow. Retention 0 keeps the audit log forever."""
    now = now or time.time()
    days = _env_number("MOBILE_RELAY_AUDIT_RETENTION_DAYS", 90) if audit_retention_days is None else audit_retention_days
    window = auth_limits()[1]
    conn = get_db()
    deleted = {"audit_logs": 0, "auth_failures": 0}
    try:
        with conn:
            if days > 0:
                deleted["audit_logs"] = conn.execute(
                    "DELETE FROM audit_logs WHERE timestamp < ?", (now - days * 86400,)).rowcount
            deleted["auth_failures"] = conn.execute(
                "DELETE FROM auth_failures WHERE ts < ?", (now - window,)).rowcount
    finally:
        conn.close()
    return deleted

def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode('utf-8')).hexdigest()

def verify_device_token(device_id: str, token: str, device_kind: str = "android") -> bool:
    conn = get_db()
    h = hash_token(token)
    row = conn.execute("SELECT token_hash FROM paired_devices WHERE device_id = ? AND device_kind = ?", (device_id, device_kind)).fetchone()
    if not row:
        conn.close()
        return False
    is_valid = secrets.compare_digest(row["token_hash"], h)
    if is_valid:
        conn.execute("UPDATE paired_devices SET last_seen = ? WHERE device_id = ?", (time.time(), device_id))
        conn.commit()
    conn.close()
    return is_valid

def is_device_registered(device_id: str) -> bool:
    conn = get_db()
    row = conn.execute("SELECT 1 FROM paired_devices WHERE device_id = ?", (device_id,)).fetchone()
    conn.close()
    return row is not None

def unpair_device(device_id: str) -> bool:
    """Deletes a device's registration so it can pair again. False if the device was not registered."""
    conn = get_db()
    try:
        with conn:
            return conn.execute("DELETE FROM paired_devices WHERE device_id = ?", (device_id,)).rowcount > 0
    finally:
        conn.close()

def atomic_register_or_update_device(
    device_id: str,
    new_token: str,
    device_name: str,
    current_token: Optional[str] = None,
    is_admin_authorized: bool = False,
    device_kind: str = "android",
    profile: Optional[str] = None
) -> Tuple[bool, str]:
    """
    Rend atomiques la vérification d'existence, l'autorisation de remplacement et l'enregistrement:
    - Pour un nouvel appareil: INSERT strict qui refuse les doublons (sans ON CONFLICT DO UPDATE).
    - Pour un remplacement: vérifie le token actuel (ou autorisation admin) dans la même transaction avant le UPDATE.

    Retourne (True, "created" | "updated") en cas de succès,
    ou (False, "UNAUTHORIZED_OVERWRITE" | "INTEGRITY_ERROR") en cas de refus.
    """
    if device_kind not in ("android", "aether", "agent_phone"):
        raise ValueError("Unknown device kind")
    conn = get_db()
    conn.isolation_level = None # Allows explicit BEGIN IMMEDIATE transaction
    new_hash = hash_token(new_token)
    now = time.time()
    result = (False, "ERROR")
    try:
        conn.execute("BEGIN IMMEDIATE")
        # 1. Vérification d'existence sous verrou transactionnel immédiat SQLite
        row = conn.execute(
            "SELECT token_hash, device_kind FROM paired_devices WHERE device_id = ?",
            (device_id,)
        ).fetchone()

        if row:
            if row["device_kind"] != device_kind:
                conn.execute("ROLLBACK")
                return (False, "UNAUTHORIZED_OVERWRITE")
            # Appareil existant: remplacement
            existing_hash = row["token_hash"]
            token_matches = False
            if current_token:
                candidate_hash = hash_token(current_token)
                token_matches = secrets.compare_digest(existing_hash, candidate_hash)

            if not (is_admin_authorized or token_matches):
                conn.execute("ROLLBACK")
                return (False, "UNAUTHORIZED_OVERWRITE")

            # Remplacement autorisé: UPDATE atomique dans la même transaction
            conn.execute("""
                UPDATE paired_devices
                SET token_hash = ?, device_name = ?, last_seen = ?, profile = ?
                WHERE device_id = ?
            """, (new_hash, device_name, now, profile, device_id))
            conn.execute("COMMIT")
            result = (True, "updated")
        else:
            # Nouvel appareil: INSERT strict (échoue atomiquement si doublon inséré en concurrence)
            try:
                conn.execute("""
                    INSERT INTO paired_devices (device_id, token_hash, device_name, created_at, last_seen, device_kind, profile)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                """, (device_id, new_hash, device_name, now, now, device_kind, profile))
                conn.execute("COMMIT")
                result = (True, "created")
            except sqlite3.IntegrityError:
                conn.execute("ROLLBACK")
                result = (False, "UNAUTHORIZED_OVERWRITE")
    except Exception:
        try:
            conn.execute("ROLLBACK")
        except Exception:
            pass
        raise
    finally:
        conn.close()
    return result

def device_profile(device_id: str) -> Optional[str]:
    """The profile an agent phone was paired for (None for any other kind of device)."""
    conn = get_db()
    row = conn.execute("SELECT profile FROM paired_devices WHERE device_id = ? AND device_kind = 'agent_phone'", (device_id,)).fetchone()
    conn.close()
    return row["profile"] if row else None


def authenticate_phone(device_id: str, token: str) -> Optional[str]:
    """The kind of phone these credentials belong to ("android" or "agent_phone"), or None."""
    for kind in ("android", "agent_phone"):
        if verify_device_token(device_id, token, device_kind=kind):
            return kind
    return None


def aether_device_profile(device_id: str) -> Optional[str]:
    conn = get_db()
    row = conn.execute("SELECT profile FROM paired_devices WHERE device_id = ? AND device_kind = 'aether'", (device_id,)).fetchone()
    conn.close()
    return row["profile"] if row else None

def normalize_claim_code(code: str) -> str:
    return "".join(ch for ch in code.upper() if ch.isalnum())

def start_aether_claim(device_id: str, device_name: str, code: str, poll_token: str,
                       expires_in_seconds: int = 300) -> bool:
    """Opens a pairing request for a new avatar. False if the avatar id is already paired."""
    conn = get_db()
    now = time.time()
    try:
        with conn:
            conn.execute("DELETE FROM aether_claims WHERE expires_at < ? OR device_id = ?", (now, device_id))
            if conn.execute("SELECT 1 FROM paired_devices WHERE device_id = ?", (device_id,)).fetchone():
                return False
            conn.execute(
                "INSERT INTO aether_claims (code_hash, poll_hash, device_id, device_name, expires_at) VALUES (?, ?, ?, ?, ?)",
                (hash_token(normalize_claim_code(code)), hash_token(poll_token), device_id, device_name,
                 now + expires_in_seconds))
        return True
    finally:
        conn.close()

def count_active_aether_claims() -> int:
    conn = get_db()
    row = conn.execute("SELECT COUNT(*) AS cnt FROM aether_claims WHERE expires_at >= ?", (time.time(),)).fetchone()
    conn.close()
    return row["cnt"]

def claim_aether_avatar(code: str, profile: str) -> Optional[dict]:
    """Binds a pending avatar to the claiming profile, once. None if unknown, expired or already claimed."""
    conn = get_db()
    try:
        with conn:
            row = conn.execute(
                "UPDATE aether_claims SET profile = ? WHERE code_hash = ? AND profile IS NULL AND expires_at >= ? "
                "RETURNING device_id, device_name",
                (profile, hash_token(normalize_claim_code(code)), time.time())).fetchone()
        return {"device_id": row["device_id"], "device_name": row["device_name"]} if row else None
    finally:
        conn.close()

def finish_aether_claim(poll_token: str, new_token: str) -> Tuple[str, Optional[dict]]:
    """Returns ("pending"|"paired"|"unknown"|"conflict", details). A claimed request is consumed by its
    first successful poll, which registers the avatar under the claiming profile."""
    conn = get_db()
    conn.isolation_level = None
    try:
        conn.execute("BEGIN IMMEDIATE")
        row = conn.execute("SELECT * FROM aether_claims WHERE poll_hash = ? AND expires_at >= ?",
                           (hash_token(poll_token), time.time())).fetchone()
        if row is None or row["profile"] is None:
            conn.execute("ROLLBACK")
            return ("unknown", None) if row is None else ("pending", None)
        conn.execute("DELETE FROM aether_claims WHERE code_hash = ?", (row["code_hash"],))
        conn.execute("COMMIT")
    finally:
        conn.close()
    ok, _ = atomic_register_or_update_device(row["device_id"], new_token, row["device_name"],
                                             device_kind="aether", profile=row["profile"])
    if not ok:
        return ("conflict", None)
    return ("paired", {"device_id": row["device_id"], "profile": row["profile"]})

def register_device(device_id: str, token: str, name: str, allow_overwrite: bool = True) -> bool:
    success, _ = atomic_register_or_update_device(
        device_id=device_id,
        new_token=token,
        device_name=name,
        is_admin_authorized=allow_overwrite
    )
    return success

def check_and_record_pairing_attempt(identifier: str, max_attempts: int = 5, window_seconds: int = 300) -> bool:
    """
    Returns True if attempt is permitted, False if rate limit exceeded.
    """
    conn = get_db()
    now = time.time()
    allowed = False
    try:
        with conn:
            conn.execute("DELETE FROM pairing_attempts WHERE last_attempt < ?", (now - window_seconds,))
            row = conn.execute("SELECT attempts, last_attempt FROM pairing_attempts WHERE identifier = ?", (identifier,)).fetchone()
            if row:
                if row["attempts"] >= max_attempts:
                    allowed = False
                else:
                    conn.execute("UPDATE pairing_attempts SET attempts = attempts + 1, last_attempt = ? WHERE identifier = ?", (now, identifier))
                    allowed = True
            else:
                conn.execute("INSERT INTO pairing_attempts (identifier, attempts, last_attempt) VALUES (?, 1, ?)", (identifier, now))
                allowed = True
    finally:
        conn.close()
    return allowed

def reset_pairing_attempts(identifier: str):
    conn = get_db()
    with conn:
        conn.execute("DELETE FROM pairing_attempts WHERE identifier = ?", (identifier,))
    conn.close()

def count_active_pairing_codes() -> int:
    conn = get_db()
    now = time.time()
    row = conn.execute("SELECT COUNT(*) as cnt FROM pairing_codes WHERE expires_at >= ?", (now,)).fetchone()
    count = row["cnt"] if row else 0
    conn.close()
    return count

def save_pairing_code(code: str, user_id: str, expires_in_seconds: int = 300, device_kind: str = "android"):
    conn = get_db()
    expires_at = time.time() + expires_in_seconds
    with conn:
        conn.execute("DELETE FROM pairing_codes WHERE expires_at < ?", (time.time(),))
        conn.execute("INSERT OR REPLACE INTO pairing_codes (code, user_id, expires_at, device_kind) VALUES (?, ?, ?, ?)",
                     (code, user_id, expires_at, device_kind))
    conn.close()

def consume_pairing_code(code: str, device_kind: str = "android") -> Optional[str]:
    conn = get_db()
    now = time.time()
    clean_code = code.strip().upper()
    user_id = None
    try:
        # SQLite 3.35+ supports DELETE ... RETURNING user_id, expires_at as a single atomic execution
        cursor = conn.execute(
            "DELETE FROM pairing_codes WHERE code = ? AND device_kind = ? RETURNING user_id, expires_at",
            (clean_code, device_kind)
        )
        row = cursor.fetchone()
        conn.commit()
        if row and row["expires_at"] >= now:
            user_id = row["user_id"]
    except sqlite3.OperationalError:
        # Fallback with BEGIN IMMEDIATE for atomic select+delete if RETURNING is not supported
        try:
            conn.isolation_level = None
            conn.execute("BEGIN IMMEDIATE")
            row = conn.execute("SELECT user_id, expires_at FROM pairing_codes WHERE code = ? AND device_kind = ?", (clean_code, device_kind)).fetchone()
            if row:
                conn.execute("DELETE FROM pairing_codes WHERE code = ?", (clean_code,))
                if row["expires_at"] >= now:
                    user_id = row["user_id"]
            conn.execute("COMMIT")
        except Exception:
            try:
                conn.execute("ROLLBACK")
            except Exception:
                pass
    finally:
        conn.close()
    return user_id

def register_profile_token(profile: str, token: str):
    conn = get_db()
    h = hash_token(token)
    with conn:
        conn.execute("""
            INSERT INTO profile_tokens (profile, token_hash, created_at)
            VALUES (?, ?, ?)
            ON CONFLICT(profile) DO UPDATE SET
                token_hash = excluded.token_hash,
                created_at = excluded.created_at
        """, (profile.lower(), h, time.time()))
    conn.close()

def verify_profile_token_in_db(token: str) -> Optional[str]:
    conn = get_db()
    h = hash_token(token)
    rows = conn.execute("SELECT profile, token_hash FROM profile_tokens").fetchall()
    conn.close()
    for row in rows:
        if secrets.compare_digest(row["token_hash"], h):
            return row["profile"].lower()
    return None

def get_or_create_admin_token() -> str:
    env_token = os.environ.get("MOBILE_RELAY_ADMIN_TOKEN") or os.environ.get("HERMES_ADMIN_TOKEN")
    if env_token:
        return env_token.strip()

    conn = get_db()
    row = conn.execute("SELECT value FROM admin_settings WHERE key = 'admin_token'").fetchone()
    if row:
        token = row["value"]
    else:
        token = "adm_" + secrets.token_urlsafe(32)
        with conn:
            conn.execute("INSERT INTO admin_settings (key, value) VALUES ('admin_token', ?)", (token,))
    conn.close()
    return token

def verify_admin_token(token: str) -> bool:
    if not token:
        return False
    clean_token = token.strip()
    expected = get_or_create_admin_token()
    return secrets.compare_digest(clean_token, expected)

def log_audit(entry_id: str, device_id: str, profile: str, operation: str, status: str, message: str):
    conn = get_db()
    with conn:
        conn.execute("""
            INSERT INTO audit_logs (id, timestamp, device_id, profile, operation, status, message)
            VALUES (?, ?, ?, ?, ?, ?, ?)
        """, (entry_id, time.time(), device_id, profile, operation, status, message))
    conn.close()
