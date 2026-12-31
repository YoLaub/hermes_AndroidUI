"""Storage of Atelier, the writing app (app-ecriture-hermes/SPEC-ecriture-hermes.md §4.1).

Its own SQLite file. Everything but an unfiled idea belongs to one story, by foreign key, so a notebook can be read,
sent and deleted whole. Changes made inside `change()` are logged with the rows before and after, for undo; the log is
kept 90 days. Turns are the history of the discussion, not a change: they are not logged.
"""
import hashlib
import json
import os
import secrets
import sqlite3
import threading
import uuid
from contextlib import closing, contextmanager
from datetime import datetime, timedelta, timezone
from typing import Callable, Iterator, Optional

FORMATS = ("short_story", "novel", "film", "series", "game")
STATES = ("reserve", "active", "paused", "done")
ENTRY_KINDS = ("core", "character", "place", "rule", "decision", "gap")
CHANGE_LOG_RETENTION = timedelta(days=90)
BACKUPS_KEPT = 7
MAX_SCENES = 300  # the largest size a plan can aim at


def _in(values) -> str:
    return "(" + ", ".join(f"'{value}'" for value in values) + ")"


_SCHEMA = f"""
CREATE TABLE IF NOT EXISTS story (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL CHECK (length(trim(title)) > 0),
    pitch TEXT NOT NULL DEFAULT '',
    state TEXT NOT NULL DEFAULT 'reserve' CHECK (state IN {_in(STATES)}),
    format TEXT CHECK (format IS NULL OR format IN {_in(FORMATS)}),
    core_ready INTEGER NOT NULL DEFAULT 0 CHECK (core_ready IN (0, 1)),
    target INTEGER,
    mark INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS idea_drop (
    id TEXT PRIMARY KEY,
    story_id TEXT REFERENCES story(id) ON DELETE CASCADE,
    client_id TEXT UNIQUE,
    raw_text TEXT NOT NULL CHECK (length(trim(raw_text)) > 0),
    source TEXT NOT NULL CHECK (source IN ('text', 'voice')),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS turn (
    id TEXT PRIMARY KEY,
    story_id TEXT NOT NULL REFERENCES story(id) ON DELETE CASCADE,
    client_id TEXT UNIQUE,
    author TEXT NOT NULL CHECK (author IN ('person', 'agent')),
    text TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL CHECK (status IN ('pending', 'answered', 'failed')),
    error_code TEXT,
    question TEXT NOT NULL DEFAULT '',
    leads TEXT NOT NULL DEFAULT '[]',
    warnings TEXT NOT NULL DEFAULT '[]',
    advice TEXT,
    noted_group TEXT,
    noted TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_turn_story ON turn (story_id, created_at);
CREATE UNIQUE INDEX IF NOT EXISTS idx_turn_one_pending ON turn (story_id) WHERE status = 'pending';
CREATE TABLE IF NOT EXISTS entry (
    id TEXT PRIMARY KEY,
    story_id TEXT NOT NULL REFERENCES story(id) ON DELETE CASCADE,
    kind TEXT NOT NULL CHECK (kind IN {_in(ENTRY_KINDS)}),
    title TEXT NOT NULL DEFAULT '',
    content TEXT NOT NULL CHECK (length(trim(content)) > 0),
    certainty TEXT NOT NULL DEFAULT 'sure' CHECK (certainty IN ('sure', 'maybe')),
    origin TEXT NOT NULL CHECK (origin IN ('person', 'agent_accepted')),
    quote TEXT NOT NULL DEFAULT '',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_entry_story ON entry (story_id);
CREATE TABLE IF NOT EXISTS plan_node (
    id TEXT PRIMARY KEY,
    story_id TEXT NOT NULL REFERENCES story(id) ON DELETE CASCADE,
    kind TEXT NOT NULL DEFAULT 'scene' CHECK (kind IN ('scene')),
    position REAL NOT NULL DEFAULT 0,
    title TEXT NOT NULL CHECK (length(trim(title)) > 0),
    fields TEXT NOT NULL DEFAULT '{{}}',
    origin TEXT NOT NULL DEFAULT 'person' CHECK (origin IN ('person', 'agent_accepted')),
    archived INTEGER NOT NULL DEFAULT 0 CHECK (archived IN (0, 1)),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_plan_node_story ON plan_node (story_id, position);
CREATE TABLE IF NOT EXISTS sheet (
    id TEXT PRIMARY KEY,
    story_id TEXT NOT NULL REFERENCES story(id) ON DELETE CASCADE,
    kind TEXT NOT NULL,
    title TEXT NOT NULL CHECK (length(trim(title)) > 0),
    fields TEXT NOT NULL DEFAULT '{{"names": [], "boxes": {{}}}}',
    origin TEXT NOT NULL DEFAULT 'person' CHECK (origin IN ('person', 'agent_accepted')),
    asked TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sheet_story ON sheet (story_id);
CREATE TABLE IF NOT EXISTS proposal (
    id TEXT PRIMARY KEY,
    story_id TEXT NOT NULL REFERENCES story(id) ON DELETE CASCADE,
    turn_id TEXT REFERENCES turn(id) ON DELETE CASCADE,
    kind TEXT NOT NULL CHECK (kind IN {_in((*ENTRY_KINDS, "scene"))}),
    title TEXT NOT NULL DEFAULT '',
    content TEXT NOT NULL CHECK (length(trim(content)) > 0),
    scene TEXT,
    replaces TEXT,
    after TEXT,
    position INTEGER NOT NULL DEFAULT 0,
    status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'accepted', 'rejected')),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_proposal_story ON proposal (story_id, status);
CREATE TABLE IF NOT EXISTS revision (
    id TEXT PRIMARY KEY,
    story_id TEXT NOT NULL REFERENCES story(id) ON DELETE CASCADE,
    client_id TEXT UNIQUE,
    request TEXT NOT NULL CHECK (length(trim(request)) > 0),
    status TEXT NOT NULL CHECK (status IN ('pending', 'ready', 'failed', 'applied', 'dropped')),
    error_code TEXT,
    summary TEXT NOT NULL DEFAULT '',
    changes TEXT NOT NULL DEFAULT '[]',
    seen TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_revision_one_open ON revision (story_id) WHERE status IN ('pending', 'ready', 'failed');
CREATE TABLE IF NOT EXISTS change_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    change_group TEXT NOT NULL,
    story_id TEXT REFERENCES story(id) ON DELETE CASCADE,
    entity TEXT NOT NULL,
    entity_id TEXT NOT NULL,
    before TEXT,
    after TEXT,
    created_at TEXT NOT NULL,
    undone_at TEXT
);
CREATE INDEX IF NOT EXISTS idx_change_log_group ON change_log (change_group);
CREATE INDEX IF NOT EXISTS idx_change_log_created ON change_log (created_at);
CREATE TABLE IF NOT EXISTS app_token (
    token_hash TEXT PRIMARY KEY,
    created_at TEXT NOT NULL,
    revoked_at TEXT
);
"""

ENTITIES = ("story", "idea_drop", "turn", "entry", "plan_node", "sheet", "proposal", "revision")
_ORDER = {"plan_node": "position, created_at, rowid", "proposal": "created_at, position, rowid"}


class NotFound(LookupError):
    """The row does not exist, or not in this story."""


class UndoRefused(Exception):
    """The change is unknown, already undone, expired, or its content changed since."""


def _sha256(value: str) -> str:
    return hashlib.sha256(value.encode()).hexdigest()


def _row(conn: sqlite3.Connection, entity: str, entity_id: str) -> Optional[dict]:
    found = conn.execute(f"SELECT * FROM {entity} WHERE id = ?", (entity_id,)).fetchone()
    return dict(found) if found else None


def _write(conn: sqlite3.Connection, entity: str, row: dict) -> None:
    conn.execute(f"INSERT INTO {entity} ({', '.join(row)}) VALUES ({', '.join('?' * len(row))})", tuple(row.values()))


class Change:
    """The writes of one gesture, in one transaction, logged under one group when `logged`."""

    def __init__(self, conn: sqlite3.Connection, story_id: Optional[str], now: str, logged: bool = True):
        self.group = uuid.uuid4().hex
        self.conn = conn
        self._story_id, self._now, self._logged = story_id, now, logged

    def get(self, entity: str, entity_id: str) -> dict:
        row = _row(self.conn, _known(entity), entity_id)
        if row is None or (self._story_id and row.get("story_id", row["id"]) not in (self._story_id, None)):
            raise NotFound(entity)
        return row

    def insert(self, entity: str, values: dict, logged: bool = True) -> dict:
        """`logged=False` keeps a row out of the undo: what the agent adds beside the notes it took."""
        row = {"id": uuid.uuid4().hex, **values, "created_at": self._now, "updated_at": self._now}
        _write(self.conn, _known(entity), row)
        after = _row(self.conn, entity, row["id"])
        if logged:
            self._log(entity, row["id"], None, after)
        return after

    def update(self, entity: str, entity_id: str, values: dict, logged: bool = True) -> dict:
        before = self.get(entity, entity_id)
        values = {**values, "updated_at": self._now}
        self.conn.execute(f"UPDATE {entity} SET {', '.join(f'{name} = ?' for name in values)} WHERE id = ?",
                          (*values.values(), entity_id))
        after = _row(self.conn, entity, entity_id)
        if logged:
            self._log(entity, entity_id, before, after)
        return after

    def delete(self, entity: str, entity_id: str) -> None:
        before = self.get(entity, entity_id)
        self.conn.execute(f"DELETE FROM {entity} WHERE id = ?", (entity_id,))
        self._log(entity, entity_id, before, None)

    def _log(self, entity: str, entity_id: str, before: Optional[dict], after: Optional[dict]) -> None:
        if self._logged:
            self.conn.execute(
                "INSERT INTO change_log (change_group, story_id, entity, entity_id, before, after, created_at)"
                " VALUES (?, ?, ?, ?, ?, ?, ?)",
                (self.group, self._story_id, entity, entity_id, _dump(before), _dump(after), self._now))


def _dump(row: Optional[dict]) -> Optional[str]:
    return None if row is None else json.dumps(row, ensure_ascii=False)


def _load(value: Optional[str]) -> Optional[dict]:
    return None if value is None else json.loads(value)


def _known(entity: str) -> str:
    if entity not in ENTITIES:
        raise ValueError(f"unknown entity: {entity}")
    return entity


class StoryStore:
    def __init__(self, path: str, clock: Callable[[], datetime] = lambda: datetime.now(timezone.utc)):
        self.path = path
        self._clock = clock
        self._shared = threading.local()
        if os.path.dirname(path):
            os.makedirs(os.path.dirname(path), exist_ok=True)
        with self._transaction() as conn:
            conn.executescript(_SCHEMA)
            for table, column, kind in (("story", "target", "INTEGER"), ("sheet", "asked", "TEXT NOT NULL DEFAULT '[]'")):
                if column not in {found["name"] for found in conn.execute(f"PRAGMA table_info({table})")}:
                    conn.execute(f"ALTER TABLE {table} ADD COLUMN {column} {kind}")

    @contextmanager
    def _transaction(self) -> Iterator[sqlite3.Connection]:
        conn = sqlite3.connect(self.path, timeout=10, isolation_level=None)
        try:
            conn.row_factory = sqlite3.Row
            conn.execute("PRAGMA foreign_keys = ON")
            conn.execute("PRAGMA secure_delete = ON")  # a deleted story must not stay readable in the file
            conn.execute("BEGIN IMMEDIATE")
            try:
                yield conn
            except BaseException:
                if conn.in_transaction:
                    conn.execute("ROLLBACK")
                raise
            if conn.in_transaction:  # executescript has already committed
                conn.execute("COMMIT")
        finally:
            conn.close()

    @contextmanager
    def _reading(self) -> Iterator[sqlite3.Connection]:
        shared = getattr(self._shared, "conn", None)
        if shared is not None:
            yield shared
            return
        conn = sqlite3.connect(self.path, timeout=10)
        try:
            conn.row_factory = sqlite3.Row
            yield conn
        finally:
            conn.close()

    @contextmanager
    def snapshot(self) -> Iterator[None]:
        """Every read of this thread inside it sees the same moment. Read only: a write in it would wait for itself."""
        if getattr(self._shared, "conn", None) is not None:
            yield
            return
        with self._reading() as conn:
            conn.execute("BEGIN")
            self._shared.conn = conn
            try:
                yield
            finally:
                self._shared.conn = None

    def _now(self) -> str:
        return self._clock().astimezone(timezone.utc).isoformat(timespec="microseconds")

    def get(self, entity: str, entity_id: str) -> Optional[dict]:
        with self._reading() as conn:
            return _row(conn, _known(entity), entity_id)

    def rows(self, entity: str, **equals) -> list[dict]:
        """The rows whose columns equal the given values (None matches NULL), in the order they are read in."""
        where = " AND ".join(f"{name} IS ?" for name in equals) or "1"
        order = _ORDER.get(_known(entity), "created_at, rowid")
        with self._reading() as conn:
            found = conn.execute(f"SELECT * FROM {entity} WHERE {where} ORDER BY {order}", tuple(equals.values()))
            return [dict(row) for row in found]

    @contextmanager
    def change(self, story_id: Optional[str], logged: bool = True) -> Iterator[Change]:
        with self._transaction() as conn:
            yield Change(conn, story_id, self._now(), logged)

    def insert(self, entity: str, values: dict) -> dict:
        """One row outside the undo log: a story, an idea, a turn."""
        with self.change(values.get("story_id"), logged=False) as change:
            return change.insert(entity, values)

    def undo(self, group: str, story_id: Optional[str] = None) -> None:
        with self._transaction() as conn:
            entries = conn.execute("SELECT * FROM change_log WHERE change_group = ? ORDER BY id", (group,)).fetchall()
            if not entries or (story_id is not None and entries[0]["story_id"] != story_id):
                raise UndoRefused("unknown or expired change")
            if entries[0]["undone_at"]:
                raise UndoRefused("already undone")
            try:
                for entry in reversed(entries):
                    self._restore(conn, entry["entity"], entry["entity_id"], _load(entry["before"]), _load(entry["after"]))
            except sqlite3.IntegrityError as error:
                raise UndoRefused("other content depends on this change") from error
            conn.execute("UPDATE change_log SET undone_at = ? WHERE change_group = ?", (self._now(), group))

    def _restore(self, conn, entity: str, entity_id: str, before: Optional[dict], after: Optional[dict]) -> None:
        """Puts back the columns this change wrote, and only if they still hold what it wrote."""
        current = _row(conn, entity, entity_id)
        if after is None:
            if current is not None:
                raise UndoRefused("the content changed since")
            _write(conn, entity, before)
            return
        written = [name for name in after if name != "updated_at" and (before is None or before[name] != after[name])]
        if current is None or any(current[name] != after[name] for name in written):
            raise UndoRefused("the content changed since")
        if before is None:
            conn.execute(f"DELETE FROM {entity} WHERE id = ?", (entity_id,))
        else:
            values = {name: before[name] for name in written} | {"updated_at": self._now()}
            conn.execute(f"UPDATE {entity} SET {', '.join(f'{name} = ?' for name in values)} WHERE id = ?",
                         (*values.values(), entity_id))

    def delete_story(self, story_id: str) -> None:
        """For good: the discussion, the notebook, the plan, the ideas filed there and their log."""
        with self._transaction() as conn:
            if conn.execute("DELETE FROM story WHERE id = ?", (story_id,)).rowcount != 1:
                raise NotFound("story")

    def backup(self, folder: str) -> bool:
        """One copy a day, the last seven kept: a deleted story is therefore gone from the copies after a week."""
        os.makedirs(folder, mode=0o700, exist_ok=True)
        target = os.path.join(folder, f"stories-{self._clock().astimezone(timezone.utc):%Y-%m-%d}.db")
        if os.path.exists(target):
            return False
        partial = target + ".part"
        os.close(os.open(partial, os.O_CREAT | os.O_WRONLY | os.O_TRUNC, 0o600))
        with self._reading() as source, closing(sqlite3.connect(partial)) as copy:
            source.backup(copy)
        os.replace(partial, target)
        copies = sorted(n for n in os.listdir(folder) if n.startswith("stories-") and n.endswith(".db"))
        for name in copies[:-BACKUPS_KEPT]:
            os.remove(os.path.join(folder, name))
        return True

    def purge_change_log(self) -> int:
        limit = (self._clock() - CHANGE_LOG_RETENTION).astimezone(timezone.utc).isoformat(timespec="microseconds")
        with self._transaction() as conn:
            return conn.execute("DELETE FROM change_log WHERE created_at < ?", (limit,)).rowcount

    def issue_app_token(self) -> str:
        """A new token for the app; the previous one is revoked. Only its SHA-256 is stored."""
        token, now = secrets.token_urlsafe(32), self._now()
        with self._transaction() as conn:
            conn.execute("UPDATE app_token SET revoked_at = ? WHERE revoked_at IS NULL", (now,))
            conn.execute("INSERT INTO app_token (token_hash, created_at) VALUES (?, ?)", (_sha256(token), now))
        return token

    def verify_app_token(self, token: str) -> bool:
        with self._reading() as conn:
            return bool(token) and conn.execute(
                "SELECT 1 FROM app_token WHERE token_hash = ? AND revoked_at IS NULL", (_sha256(token),)
            ).fetchone() is not None
