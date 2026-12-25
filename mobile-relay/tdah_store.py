"""TDAH storage for the TDAH copilot app (SPEC-tdah-hermes §4).

Its own SQLite file, separate from the relay and budget databases. Every write goes through `apply`, which records
each row's before/after in change_log under one change_group_id, so the whole group can be undone; change_log is
kept 90 days. Captures, items and projects are never deleted by a write: abandoning is a state (CDC §1.3).

The write/undo engine follows budget_store.py; it is copied rather than shared so the Budget module stays untouched
(decided 2026-12-13: no architecture change in this repo).
"""
import hashlib
import json
import os
import secrets
import sqlite3
import uuid
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta, timezone
from typing import Callable, Optional

from tdah_repeat import local_day

TDAH_DB_PATH = os.environ.get("TDAH_DB_PATH", "/data/tdah.db")

ACTORS = ("user", "agent")
CHANGE_LOG_RETENTION = timedelta(days=90)
# What the mission says once the person decided on a proposal, or once it expired (decided 2026-12-16).
CONFIRMED_REASON = "Action confirmée"
REJECTED_REASON = "Action refusée"
EXPIRED_REASON = "Proposition expirée"
# What the mission says while the phone writes a confirmed appointment (issue #73).
CALENDAR_CLAIMED_REASON = "Rendez-vous en cours de création"
# What it says once the phone reported (issue #73); a creation adds the title and the date.
CALENDAR_CREATED_REASON = "Rendez-vous créé : "
CALENDAR_FAILED_REASON = "Le rendez-vous n'a pas pu être créé"
CALENDAR_UNKNOWN_REASON = "Je ne sais pas si le rendez-vous a été créé : vérifie ton calendrier"
CALENDAR_CANCELLED_REASON = "Rendez-vous annulé : "
PENDING_TTL = timedelta(days=7)  # decided 2026-12-16: the person may answer days later (Budget keeps 30 minutes)

_SCHEMA = """
CREATE TABLE IF NOT EXISTS capture (
    id TEXT PRIMARY KEY,
    source TEXT NOT NULL CHECK (source IN ('text', 'voice', 'photo')),
    raw_text TEXT NOT NULL DEFAULT '',
    file_ref TEXT CHECK (file_ref IS NULL OR source = 'photo'),
    received_at TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'new' CHECK (status IN ('new', 'processed', 'kept')),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS item_group (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL CHECK (length(name) > 0),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS item (
    id TEXT PRIMARY KEY,
    capture_id TEXT REFERENCES capture(id),
    kind TEXT NOT NULL CHECK (kind IN ('task', 'deadline', 'thought', 'idea')),
    title TEXT NOT NULL CHECK (length(title) > 0),
    note TEXT NOT NULL DEFAULT '',
    due_at TEXT,
    due_uncertain INTEGER NOT NULL DEFAULT 0 CHECK (due_uncertain IN (0, 1)),
    due_hint TEXT,
    group_id TEXT REFERENCES item_group(id),
    project_id TEXT REFERENCES project(id),
    state TEXT NOT NULL DEFAULT 'open'
        CHECK (state IN ('open', 'done', 'delegated', 'postponed', 'abandoned')),
    state_reason TEXT,
    postponed_until TEXT,
    delegated_to TEXT,
    source TEXT NOT NULL CHECK (source IN ('user', 'agent')),
    review_hint TEXT,
    remind_at TEXT,
    duration_min INTEGER CHECK (duration_min IS NULL OR duration_min BETWEEN 1 AND 480),
    repeat_every TEXT,
    repeat_fixed INTEGER NOT NULL DEFAULT 0 CHECK (repeat_fixed IN (0, 1)),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    CHECK (due_uncertain = 0 OR due_at IS NULL)
);
CREATE INDEX IF NOT EXISTS idx_item_state ON item (state);
CREATE TABLE IF NOT EXISTS next_action (
    id TEXT PRIMARY KEY,
    slot INTEGER NOT NULL DEFAULT 1 UNIQUE CHECK (slot = 1),
    kind TEXT NOT NULL DEFAULT 'item' CHECK (kind IN ('item', 'triage')),
    item_id TEXT REFERENCES item(id),
    reason TEXT NOT NULL CHECK (length(reason) > 0),
    chosen_by TEXT NOT NULL CHECK (chosen_by IN ('user', 'agent')),
    alternatives TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    CHECK ((kind = 'item' AND item_id IS NOT NULL) OR (kind = 'triage' AND item_id IS NULL))
);
CREATE TABLE IF NOT EXISTS project (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL CHECK (length(title) > 0),
    kind TEXT NOT NULL CHECK (kind IN ('idea', 'real_world', 'digital')),
    state TEXT NOT NULL DEFAULT 'exploring'
        CHECK (state IN ('exploring', 'planned', 'delegated', 'done', 'abandoned')),
    outcome TEXT NOT NULL DEFAULT '',
    limits TEXT NOT NULL DEFAULT '',
    interest TEXT NOT NULL DEFAULT '',
    benefits TEXT NOT NULL DEFAULT '',
    constraints TEXT NOT NULL DEFAULT '',
    unknowns TEXT NOT NULL DEFAULT '',
    first_action TEXT NOT NULL DEFAULT '',
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS project_step (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL REFERENCES project(id),
    position INTEGER NOT NULL,
    title TEXT NOT NULL CHECK (length(title) > 0),
    state TEXT NOT NULL DEFAULT 'todo' CHECK (state IN ('todo', 'done')),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_project_step_project ON project_step (project_id, position);
CREATE TABLE IF NOT EXISTS mission (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL REFERENCES project(id),
    goal TEXT NOT NULL CHECK (length(goal) > 0),
    limits TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'needs_decision'
        CHECK (status IN ('todo', 'running', 'needs_decision', 'blocked', 'done', 'failed')),
    status_reason TEXT,
    result TEXT,
    result_verified INTEGER NOT NULL DEFAULT 0 CHECK (result_verified IN (0, 1)),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS authorisation (
    id TEXT PRIMARY KEY,
    mission_id TEXT NOT NULL REFERENCES mission(id),
    capability TEXT NOT NULL
        CHECK (capability IN ('document.write', 'items.write', 'calendar.read', 'calendar.write')),
    scope TEXT NOT NULL DEFAULT '{}',
    granted_at TEXT NOT NULL,
    revoked_at TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_authorisation_mission ON authorisation (mission_id);
CREATE TABLE IF NOT EXISTS mission_document (
    id TEXT PRIMARY KEY,
    mission_id TEXT NOT NULL UNIQUE REFERENCES mission(id),
    content TEXT NOT NULL CHECK (length(trim(content)) > 0),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS change_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    change_group_id TEXT NOT NULL,
    actor TEXT NOT NULL CHECK (actor IN ('user', 'agent')),
    entity TEXT NOT NULL,
    entity_id TEXT NOT NULL,
    before TEXT,
    after TEXT,
    created_at TEXT NOT NULL,
    undone_at TEXT,
    undone_by TEXT CHECK (undone_by IS NULL OR undone_by IN ('user', 'agent'))
);
CREATE INDEX IF NOT EXISTS idx_change_log_group ON change_log (change_group_id);
CREATE INDEX IF NOT EXISTS idx_change_log_row ON change_log (entity, entity_id);
CREATE INDEX IF NOT EXISTS idx_change_log_created ON change_log (created_at);
CREATE TABLE IF NOT EXISTS pending_action (
    id TEXT PRIMARY KEY,
    mission_id TEXT NOT NULL REFERENCES mission(id),
    tool TEXT NOT NULL,
    actor TEXT NOT NULL CHECK (actor IN ('user', 'agent')),
    arguments TEXT NOT NULL,
    reason TEXT NOT NULL CHECK (length(trim(reason)) > 0),
    status TEXT NOT NULL DEFAULT 'open' CHECK (status IN ('open', 'confirmed', 'rejected')),
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    decided_at TEXT,
    change_group_id TEXT NOT NULL,
    outcome TEXT CHECK (outcome IS NULL OR outcome IN ('created', 'failed', 'unknown', 'cancelled'))
);
CREATE INDEX IF NOT EXISTS idx_pending_action_mission ON pending_action (mission_id);
CREATE TABLE IF NOT EXISTS idea_node (
    id TEXT PRIMARY KEY,
    project_id TEXT NOT NULL REFERENCES project(id),
    branch TEXT NOT NULL CHECK (branch IN ('interest', 'benefits', 'constraints', 'unknowns', 'first_action')),
    parent_id TEXT REFERENCES idea_node(id),
    label TEXT NOT NULL CHECK (length(trim(label)) > 0 AND length(label) <= 120),
    position INTEGER NOT NULL,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_idea_node_project ON idea_node (project_id, position);
CREATE TRIGGER IF NOT EXISTS idea_node_map_full BEFORE INSERT ON idea_node
WHEN (SELECT COUNT(*) FROM idea_node WHERE project_id = NEW.project_id) >= 30
BEGIN
    SELECT RAISE(ABORT, 'map_full: at most 30 nodes per idea project');
END;
CREATE TABLE IF NOT EXISTS app_token (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    token_hash TEXT NOT NULL,
    created_at TEXT NOT NULL,
    revoked_at TEXT
);
"""

ENTITIES = ("capture", "item_group", "item", "next_action", "project", "project_step", "mission", "authorisation",
            "mission_document", "idea_node")
IDEA_MAP_MAX = 30  # free nodes per idea project (spec §12.5); the schema's idea_node_map_full trigger holds it, even on undo
_NEVER_DELETED = ("capture", "item", "project", "mission", "authorisation", "mission_document")
PERSON = "user"
_MANAGED_COLUMNS = {"id", "created_at", "updated_at"}


class UndoRefused(Exception):
    """The group is unknown, already undone, purged, or a later change depends on it."""


@dataclass(frozen=True)
class Ref:
    """Stands for the id of a row inserted earlier in the same `apply` call."""
    name: str


@dataclass(frozen=True)
class Op:
    kind: str
    entity: str
    entity_id: Optional[str] = None
    values: dict = field(default_factory=dict)
    ref_name: Optional[str] = None

    @staticmethod
    def insert(entity: str, values: dict, ref: Optional[str] = None) -> "Op":
        return Op("insert", entity, None, dict(values), ref)

    @staticmethod
    def update(entity: str, entity_id: "str | Ref", values: dict) -> "Op":
        """`entity_id` may be an `Op.ref` to a row inserted earlier in the same group."""
        return Op("update", entity, entity_id, dict(values))

    @staticmethod
    def delete(entity: str, entity_id: str) -> "Op":
        return Op("delete", entity, entity_id)

    @staticmethod
    def ref(name: str) -> Ref:
        return Ref(name)


def _sha256(value: str) -> str:
    return hashlib.sha256(value.encode()).hexdigest()


def _iso(moment: datetime) -> str:
    return moment.astimezone(timezone.utc).isoformat(timespec="microseconds")


class TdahStore:
    def __init__(self, path: str = TDAH_DB_PATH, clock: Callable[[], datetime] = lambda: datetime.now(timezone.utc)):
        self.path = path
        self._clock = clock
        directory = os.path.dirname(path)
        if directory:
            os.makedirs(directory, exist_ok=True)
        with self._connect() as conn:
            conn.executescript(_SCHEMA)
            # Additive migration for files created by an earlier version (issue #73).
            if "outcome" not in {row["name"] for row in conn.execute("PRAGMA table_info(pending_action)")}:
                conn.execute("ALTER TABLE pending_action ADD COLUMN outcome TEXT CHECK (outcome IS NULL OR outcome IN"
                             " ('created', 'failed', 'unknown', 'cancelled'))")
            # Same for the person's chosen reminder time (issue #97).
            if "remind_at" not in {row["name"] for row in conn.execute("PRAGMA table_info(item)")}:
                conn.execute("ALTER TABLE item ADD COLUMN remind_at TEXT")
            # Same for how long an item takes, when plain or said (issue #93).
            if "duration_min" not in {row["name"] for row in conn.execute("PRAGMA table_info(item)")}:
                conn.execute("ALTER TABLE item ADD COLUMN duration_min INTEGER"
                             " CHECK (duration_min IS NULL OR duration_min BETWEEN 1 AND 480)")
            # And the next action's stored alternatives, as JSON (issue #93).
            if "alternatives" not in {row["name"] for row in conn.execute("PRAGMA table_info(next_action)")}:
                conn.execute("ALTER TABLE next_action ADD COLUMN alternatives TEXT NOT NULL DEFAULT '[]'")
            # And the project an item belongs to (spec §12.7).
            if "project_id" not in {row["name"] for row in conn.execute("PRAGMA table_info(item)")}:
                conn.execute("ALTER TABLE item ADD COLUMN project_id TEXT REFERENCES project(id)")
            # And how a task comes back once done (spec §12.8).
            if "repeat_every" not in {row["name"] for row in conn.execute("PRAGMA table_info(item)")}:
                conn.execute("ALTER TABLE item ADD COLUMN repeat_every TEXT")
            if "repeat_fixed" not in {row["name"] for row in conn.execute("PRAGMA table_info(item)")}:
                conn.execute("ALTER TABLE item ADD COLUMN repeat_fixed INTEGER NOT NULL DEFAULT 0"
                             " CHECK (repeat_fixed IN (0, 1))")
            self._columns = {
                entity: {row["name"] for row in conn.execute(f"PRAGMA table_info({entity})")} for entity in ENTITIES
            }

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.path)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys = ON")
        return conn

    def _now(self) -> str:
        return _iso(self._clock())

    def today(self) -> date:
        """The person's current day."""
        return local_day(self._clock())

    # ── Reads ────────────────────────────────────────────────────────────────

    def tables(self) -> set:
        with self._connect() as conn:
            return {row["name"] for row in conn.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}

    def count(self, table: str) -> int:
        if table not in self.tables():
            raise ValueError(f"unknown table: {table}")
        with self._connect() as conn:
            return conn.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0]

    def get(self, entity: str, entity_id: str) -> Optional[dict]:
        self._check_entity(entity)
        with self._connect() as conn:
            return self._row(conn, entity, entity_id)

    def rows(self, entity: str, **equals) -> list:
        """Every row of `entity` whose columns equal the given values (None matches NULL), oldest first."""
        self._check_entity(entity)
        unknown = set(equals) - self._columns[entity]
        if unknown:
            raise ValueError(f"unknown columns for {entity}: {sorted(unknown)}")
        clauses = [f"{col} IS ?" for col in equals]
        where = f" WHERE {' AND '.join(clauses)}" if clauses else ""
        with self._connect() as conn:
            found = conn.execute(f"SELECT * FROM {entity}{where} ORDER BY created_at, id", tuple(equals.values()))
            return [dict(row) for row in found]

    def next_action(self) -> Optional[dict]:
        """The one current next action, or None; its alternatives as a list of {"item_id", "reason"}, in order."""
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM next_action WHERE slot = 1").fetchone()
        return {**dict(row), "alternatives": json.loads(row["alternatives"])} if row else None

    def steps(self, project_id: str) -> list:
        """A project's steps in their order."""
        with self._connect() as conn:
            found = conn.execute("SELECT * FROM project_step WHERE project_id = ? ORDER BY position, id", (project_id,))
            return [dict(row) for row in found]

    def issue_app_token(self) -> str:
        """A new token for the TDAH app; every previous one is revoked. Only its SHA-256 is stored."""
        token = secrets.token_urlsafe(32)
        now = self._now()
        with self._connect() as conn:
            conn.execute("UPDATE app_token SET revoked_at = ? WHERE revoked_at IS NULL", (now,))
            conn.execute("INSERT INTO app_token (token_hash, created_at) VALUES (?, ?)", (_sha256(token), now))
        return token

    def verify_app_token(self, token: str) -> bool:
        if not token:
            return False
        candidate = _sha256(token)
        with self._connect() as conn:
            active = [row["token_hash"] for row in conn.execute("SELECT token_hash FROM app_token WHERE revoked_at IS NULL")]
        return any(secrets.compare_digest(candidate, stored) for stored in active)

    def change_groups(self, since: Optional[str] = None, limit: int = 50) -> list:
        """Recent change groups, newest first, for receipts: who, when, undone or not, row counts per entity and
        operation, the titles of the items touched, and the groups and projects items were put into."""
        where, params = ("WHERE created_at >= ?", (since,)) if since else ("", ())
        with self._connect() as conn:
            groups = conn.execute(
                f"SELECT change_group_id, MIN(id) AS first FROM change_log {where} GROUP BY change_group_id"
                " ORDER BY first DESC LIMIT ?", (*params, limit)
            ).fetchall()
            result = []
            for group in groups:
                entries = conn.execute(
                    "SELECT * FROM change_log WHERE change_group_id = ? ORDER BY id", (group["change_group_id"],)
                ).fetchall()
                counts: dict = {}
                titles = []
                group_names: dict = {}
                grouped_into = []
                project_names: dict = {}
                put_into = []
                for entry in entries:
                    before = json.loads(entry["before"]) if entry["before"] else None
                    after = json.loads(entry["after"]) if entry["after"] else None
                    op = "insert" if before is None else "delete" if after is None else "update"
                    per_entity = counts.setdefault(entry["entity"], {})
                    per_entity[op] = per_entity.get(op, 0) + 1
                    if entry["entity"] == "item":
                        titles.append((after or before)["title"])
                        if before and after and after.get("group_id") and after["group_id"] != before.get("group_id"):
                            grouped_into.append(after["group_id"])
                        project_id = (after or {}).get("project_id")
                        if project_id and project_id != (before or {}).get("project_id"):
                            put_into.append(project_id)
                    elif entry["entity"] == "project":
                        project_names[entry["entity_id"]] = (after or before)["title"]
                    elif entry["entity"] == "item_group":
                        group_names[entry["entity_id"]] = (after or before)["name"]
                first = entries[0]
                result.append({"change_group_id": group["change_group_id"], "actor": first["actor"],
                               "created_at": first["created_at"], "undone": first["undone_at"] is not None,
                               "counts": counts, "titles": titles,
                               "groups": self._names(conn, "item_group", "name", grouped_into, group_names),
                               "projects": self._names(conn, "project", "title", put_into, project_names)})
        return result

    @staticmethod
    def _names(conn, entity: str, column: str, ids: list, known: dict) -> list:
        """Names of the groups or projects items were moved into, in order, once each; one created in the same change
        (and maybe undone since) is named from the log, an existing one from its row."""
        names = []
        for entity_id in dict.fromkeys(ids):
            name = known.get(entity_id)
            if name is None:
                row = conn.execute(f"SELECT {column} FROM {entity} WHERE id = ?", (entity_id,)).fetchone()
                name = row[column] if row else None
            if name is not None:
                names.append(name)
        return names

    def changes(self, change_group_id: str) -> list:
        with self._connect() as conn:
            rows = conn.execute(
                "SELECT * FROM change_log WHERE change_group_id = ? ORDER BY id", (change_group_id,)
            ).fetchall()
        return [self._decode_change(row) for row in rows]

    # ── Writes ───────────────────────────────────────────────────────────────

    def set_next_action(self, actor: str, *, reason: str, item_id: Optional[str] = None, kind: str = "item",
                        alternatives: tuple = ()) -> str:
        """Replaces the current next action and its alternatives ({"item_id", "reason"} each, none if not given), in
        one logged and undoable change; returns the change_group_id."""
        values = {"kind": kind, "item_id": item_id, "reason": reason, "chosen_by": actor,
                  "alternatives": json.dumps(list(alternatives), ensure_ascii=False)}
        current = self.next_action()
        op = Op.update("next_action", current["id"], values) if current else Op.insert("next_action", values)
        return self.apply(actor, [op])

    def apply(self, actor: str, ops: list, guard: Optional[Callable] = None, group: Optional[str] = None) -> str:
        """Runs every op in one SQLite transaction (all or nothing) and returns the change_group_id. `guard(conn)`, if
        given, runs first inside the same locked transaction: what it checks cannot change before the writes. `group`, if
        given, is the change_group_id to use (so the guard can record it)."""
        self._check_actor(actor)
        for op in ops:
            self._check_op(op)
            self._check_person_only(actor, op)
        group = group or uuid.uuid4().hex
        refs: dict = {}
        now = self._now()  # one timestamp per group, so retention never splits a group
        with self._connect() as conn:
            if guard is not None:
                conn.execute("BEGIN IMMEDIATE")
                guard(conn)
            for op in ops:
                values = {k: (refs[v.name] if isinstance(v, Ref) else v) for k, v in op.values.items()}
                if op.kind == "insert":
                    entity_id = uuid.uuid4().hex
                    self._insert_row(conn, op.entity, {**values, "id": entity_id, "created_at": now, "updated_at": now})
                    if op.ref_name:
                        refs[op.ref_name] = entity_id
                    before = None
                elif op.kind == "update":
                    entity_id = refs[op.entity_id.name] if isinstance(op.entity_id, Ref) else op.entity_id
                    before = self._require_row(conn, op.entity, entity_id)
                    assignments = {**values, "updated_at": now}
                    sets = ", ".join(f"{col} = ?" for col in assignments)
                    conn.execute(f"UPDATE {op.entity} SET {sets} WHERE id = ?", (*assignments.values(), entity_id))
                else:
                    entity_id = op.entity_id
                    before = self._require_row(conn, op.entity, entity_id)
                    conn.execute(f"DELETE FROM {op.entity} WHERE id = ?", (entity_id,))
                after = self._row(conn, op.entity, entity_id)
                conn.execute(
                    "INSERT INTO change_log (change_group_id, actor, entity, entity_id, before, after, created_at)"
                    " VALUES (?, ?, ?, ?, ?, ?, ?)",
                    (group, actor, op.entity, entity_id, _dump(before), _dump(after), now),
                )
        return group

    def undo(self, change_group_id: str, actor: str) -> None:
        """Restores every row of the group to its state before the group, in reverse order, all or nothing."""
        self._check_actor(actor)
        with self._connect() as conn:
            entries = conn.execute(
                "SELECT * FROM change_log WHERE change_group_id = ? ORDER BY id", (change_group_id,)
            ).fetchall()
            if not entries:
                raise UndoRefused("unknown or expired change group")
            if any(entry["undone_at"] for entry in entries):
                raise UndoRefused("change group already undone")
            if conn.execute("SELECT 1 FROM pending_action WHERE change_group_id = ? AND status = 'open'"
                            " AND expires_at > ?", (change_group_id, self._now())).fetchone():
                raise UndoRefused("this proposal waits for the person's decision: confirm or reject it first")
            if actor != PERSON and any(_person_only(entry) for entry in entries):
                raise UndoRefused("only the person can undo a change to an authorisation, a verified result or"
                                  " another of their decisions on a mission")
            created_missions = [entry["entity_id"] for entry in entries
                                if entry["entity"] == "mission" and entry["before"] is None]
            for mission_id in created_missions:
                if conn.execute("SELECT 1 FROM pending_action WHERE mission_id = ? AND status = 'open'"
                                " AND expires_at > ?", (mission_id, self._now())).fetchone():
                    raise UndoRefused("this mission has a proposal waiting for the person's decision:"
                                      " confirm or reject it first")
            for entry in entries:
                later = conn.execute(
                    "SELECT 1 FROM change_log WHERE entity = ? AND entity_id = ? AND id > ?"
                    " AND change_group_id != ? AND undone_at IS NULL LIMIT 1",
                    (entry["entity"], entry["entity_id"], entry["id"], change_group_id),
                ).fetchone()
                if later:
                    raise UndoRefused(f"a later change modified {entry['entity']} {entry['entity_id']}")
            for mission_id in created_missions:  # decided or expired: they only make sense with their mission
                conn.execute("DELETE FROM pending_action WHERE mission_id = ?", (mission_id,))
            try:
                for entry in reversed(entries):
                    self._restore(conn, entry["entity"], entry["entity_id"], _load(entry["before"]))
            except sqlite3.IntegrityError as error:
                raise UndoRefused(f"other rows depend on this change: {error}") from None
            conn.execute(
                "UPDATE change_log SET undone_at = ?, undone_by = ? WHERE change_group_id = ?",
                (self._now(), actor, change_group_id),
            )

    # ── Pending actions (spec §5.2): outside change_log, like Budget's confirmations ──

    def propose_action(self, actor: str, mission_id: str, tool: str, arguments: dict, reason: str,
                       guard: Optional[Callable] = None) -> str:
        """Freezes a mission write the agent says is beyond the limits and sets the mission needs_decision with the
        reason, in one transaction; returns the pending action's id. It can be confirmed once within 7 days. `guard`,
        if given, runs first inside that transaction (a capability check repeated, so a revocation made meanwhile
        wins)."""
        pending_id, group = uuid.uuid4().hex, uuid.uuid4().hex
        now = self._clock()

        def freeze(conn) -> None:
            if guard is not None:
                guard(conn)
            conn.execute("INSERT INTO pending_action (id, mission_id, tool, actor, arguments, reason, created_at,"
                         " expires_at, change_group_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                         (pending_id, mission_id, tool, actor, _dump(arguments), reason, _iso(now),
                          _iso(now + PENDING_TTL), group))
        self.apply(actor, [Op.update("mission", mission_id, {"status": "needs_decision", "status_reason": reason})],
                   freeze, group)
        return pending_id

    def open_pending_action(self, pending_id: str) -> Optional[dict]:
        """The frozen action if it is still open and not expired, else None."""
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM pending_action WHERE id = ? AND status = 'open' AND expires_at > ?",
                               (pending_id, self._now())).fetchone()
        return self._decode_pending(row) if row else None

    def pending_actions(self, mission_id: Optional[str] = None, open_only: bool = True) -> list:
        """Pending actions oldest first, open (unexpired) ones only by default; status is open, confirmed, rejected
        or expired."""
        clauses, params = [], []
        if mission_id is not None:
            clauses.append("mission_id = ?")
            params.append(mission_id)
        if open_only:
            clauses.append("status = 'open' AND expires_at > ?")
            params.append(self._now())
        where = f" WHERE {' AND '.join(clauses)}" if clauses else ""
        with self._connect() as conn:
            rows = conn.execute(f"SELECT * FROM pending_action{where} ORDER BY created_at, id", params).fetchall()
        return [self._decode_pending(row) for row in rows]

    def reject_pending_action(self, pending_id: str) -> bool:
        """Closes a pending action without running it, the person's change; the mission says so in the same change
        group (see `after_decision`). False if it is unknown, already decided or expired."""
        pending = self.open_pending_action(pending_id)
        if pending is None:
            return False

        def reject(conn) -> None:
            now = self._now()
            if conn.execute("UPDATE pending_action SET status = 'rejected', decided_at = ? WHERE id = ?"
                            " AND status = 'open' AND expires_at > ?", (now, pending_id, now)).rowcount != 1:
                raise LookupError("confirmation unknown, already used, rejected or expired")
        try:
            self.apply(PERSON, self.after_decision(pending, "needs_decision", REJECTED_REASON), reject)
        except LookupError:
            return False
        return True

    def after_decision(self, pending: dict, status: str, reason: str) -> list:
        """The mission update that tells the person's decision, only if the mission still shows that proposal's
        question: a newer report by the agent is never overwritten."""
        mission = self.get("mission", pending["mission_id"])
        if mission is None or (mission["status"], mission["status_reason"]) != ("needs_decision", pending["reason"]):
            return []
        return [Op.update("mission", mission["id"], {"status": status, "status_reason": reason})]

    def question_expired(self, mission: dict) -> bool:
        """Whether the mission still shows the question of a proposal that expired without a decision (derived on
        read: nothing is written when it expires)."""
        if mission["status"] != "needs_decision" or not mission["status_reason"]:
            return False
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM pending_action WHERE mission_id = ? AND reason = ?"
                               " ORDER BY created_at DESC, id DESC LIMIT 1",
                               (mission["id"], mission["status_reason"])).fetchone()
        return row is not None and self._decode_pending(row)["status"] == "expired"

    def claim_pending_action(self, pending_id: str) -> Callable:
        """A guard for `apply`: marks the pending action confirmed inside the write's transaction, so it runs once;
        raises LookupError (nothing written) if it is unknown, already decided or expired."""
        def claim(conn) -> None:
            now = self._now()
            if conn.execute("UPDATE pending_action SET status = 'confirmed', decided_at = ? WHERE id = ?"
                            " AND status = 'open' AND expires_at > ?", (now, pending_id, now)).rowcount != 1:
                raise LookupError("confirmation unknown, already used, rejected or expired")
        return claim

    def get_pending_action(self, pending_id: str) -> Optional[dict]:
        """One pending action whatever its status, or None."""
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM pending_action WHERE id = ?", (pending_id,)).fetchone()
        return self._decode_pending(row) if row else None

    def record_calendar_outcome(self, pending_id: str, outcome: str, after: Optional[str]) -> Callable:
        """A guard for `apply`: records what the phone reports for a confirmed appointment, once, and only right after
        `after` (None: nothing reported yet); raises LookupError (nothing written) otherwise. The phone's own event id
        is never stored."""
        def record(conn) -> None:
            if conn.execute("UPDATE pending_action SET outcome = ? WHERE id = ? AND tool = 'calendar_create'"
                            " AND status = 'confirmed' AND outcome IS ?", (outcome, pending_id, after)).rowcount != 1:
                raise LookupError("no confirmed appointment waiting for this report")
        return record

    def _decode_pending(self, row: sqlite3.Row) -> dict:
        pending = dict(row)
        pending["arguments"] = _load(pending["arguments"])
        if pending["status"] == "open" and pending["expires_at"] <= self._now():
            pending["status"] = "expired"
        return pending

    def purge_change_log(self) -> int:
        """Deletes change_log entries older than 90 days; their groups can no longer be undone. Pending actions decided
        that long ago go too; an expired, undecided one stays, as the mission's "Proposition expirée" is read from it."""
        cutoff = _iso(self._clock() - CHANGE_LOG_RETENTION)
        with self._connect() as conn:
            conn.execute("DELETE FROM pending_action WHERE status != 'open' AND decided_at < ?", (cutoff,))
            return conn.execute("DELETE FROM change_log WHERE created_at < ?", (cutoff,)).rowcount

    # ── Internals ────────────────────────────────────────────────────────────

    def _restore(self, conn, entity: str, entity_id: str, before: Optional[dict]) -> None:
        """Puts the row back as it was. An updated row is rewritten in place, so rows that point to it (a next action
        to its item) keep pointing to it; a row the group inserted is deleted, refused if others now point to it."""
        exists = conn.execute(f"SELECT 1 FROM {entity} WHERE id = ?", (entity_id,)).fetchone()
        if before is None:
            conn.execute(f"DELETE FROM {entity} WHERE id = ?", (entity_id,))
        elif exists:
            columns = ", ".join(f"{column} = ?" for column in before)
            conn.execute(f"UPDATE {entity} SET {columns} WHERE id = ?", (*before.values(), entity_id))
        else:
            self._insert_row(conn, entity, before)

    @staticmethod
    def _insert_row(conn, entity: str, row: dict) -> None:
        columns = ", ".join(row)
        marks = ", ".join("?" for _ in row)
        conn.execute(f"INSERT INTO {entity} ({columns}) VALUES ({marks})", tuple(row.values()))

    @staticmethod
    def _row(conn, entity: str, entity_id: str) -> Optional[dict]:
        row = conn.execute(f"SELECT * FROM {entity} WHERE id = ?", (entity_id,)).fetchone()
        return dict(row) if row else None

    def _require_row(self, conn, entity: str, entity_id: str) -> dict:
        row = self._row(conn, entity, entity_id)
        if row is None:
            raise LookupError(f"{entity} {entity_id} not found")
        return row

    def _check_entity(self, entity: str) -> None:
        if entity not in ENTITIES:
            raise ValueError(f"unknown entity: {entity}")

    @staticmethod
    def _check_actor(actor: str) -> None:
        if actor not in ACTORS:
            raise ValueError(f"unknown actor: {actor}")

    def _check_op(self, op: Op) -> None:
        if op.kind not in ("insert", "update", "delete"):
            raise ValueError(f"unknown op: {op.kind}")
        self._check_entity(op.entity)
        if op.kind == "delete" and op.entity in _NEVER_DELETED:
            raise ValueError(f"{op.entity} is never deleted by a write: change its state instead")
        unknown = set(op.values) - (self._columns[op.entity] - _MANAGED_COLUMNS)
        if unknown:
            raise ValueError(f"unknown or managed columns for {op.entity}: {sorted(unknown)}")
        if op.kind != "insert" and not op.entity_id:
            raise ValueError(f"{op.kind} needs an entity_id")

    @staticmethod
    def _check_person_only(actor: str, op: Op) -> None:
        """Granting or revoking an authorisation and marking a result verified are the person's alone (spec §5.1): the
        agent can never widen its own rights nor declare its work checked."""
        if actor == PERSON:
            return
        if op.entity == "authorisation":
            raise PermissionError("only the person grants or revokes an authorisation")
        if op.entity == "mission" and "result_verified" in op.values:
            raise PermissionError("only the person marks a mission's result verified")

    @staticmethod
    def _decode_change(row: sqlite3.Row) -> dict:
        entry = dict(row)
        entry["before"] = _load(entry["before"])
        entry["after"] = _load(entry["after"])
        return entry


def _person_only(entry) -> bool:
    """Changes the agent may never undo: an authorisation, a verified result, and any change the person made to a
    mission (a rejection, an appointment confirmed, created, failed or cancelled on the phone): their decisions."""
    if entry["entity"] == "authorisation":
        return True
    if entry["entity"] == "mission" and entry["actor"] == PERSON:
        return True
    if entry["entity"] != "mission":
        return False
    before, after = _load(entry["before"]) or {}, _load(entry["after"]) or {}
    return before.get("result_verified", 0) != after.get("result_verified", 0)


def _dump(row: Optional[dict]) -> Optional[str]:
    return None if row is None else json.dumps(row, ensure_ascii=False, sort_keys=True)


def _load(text: Optional[str]) -> Optional[dict]:
    return None if text is None else json.loads(text)
