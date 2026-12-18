"""Budget storage for the Budget Hermes app (SPEC-budget-hermes §4).

Its own SQLite file, separate from the relay database: financial data never shares a file with phone pairings.
Amounts are integer cents. Every write goes through `apply`, which records each row's before/after in change_log
under one change_group_id, so the whole group can be undone. change_log is kept 90 days.
"""
import hashlib
import json
import os
import re
import secrets
import uuid
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from typing import Callable, Optional

# One driver for the budget file, encrypted or not: SQLCipher reads and writes plain SQLite files when no key is given.
import sqlcipher3 as sqlite3

BUDGET_DB_PATH = os.environ.get("BUDGET_DB_PATH", "/data/budget.db")

CATEGORY_COLORS = ("#0E6B68", "#2F5FA7", "#B8741A", "#7A5AA6", "#5F6B78", "#98A2AD")
ACTORS = ("user", "hermes")
CHANGE_LOG_RETENTION = timedelta(days=90)
CONFIRMATION_TTL = timedelta(minutes=30)

_COLORS_SQL = ", ".join(f"'{c}'" for c in CATEGORY_COLORS)


def _cents(column: str, nullable: bool = False) -> str:
    check = f"typeof({column}) = 'integer'"
    return f"CHECK ({column} IS NULL OR {check})" if nullable else f"CHECK ({check})"


_SCHEMA = f"""
CREATE TABLE IF NOT EXISTS account (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    type TEXT NOT NULL CHECK (type IN ('checking', 'savings')),
    opening_balance INTEGER NOT NULL DEFAULT 0 {_cents("opening_balance")},
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS category (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    color TEXT NOT NULL CHECK (color IN ({_COLORS_SQL})),
    description TEXT NOT NULL DEFAULT '',
    monthly_budget INTEGER {_cents("monthly_budget", nullable=True)},
    archived INTEGER NOT NULL DEFAULT 0 CHECK (archived IN (0, 1)),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    parent_id TEXT REFERENCES category(id)
);
CREATE TABLE IF NOT EXISTS transactions (
    id TEXT PRIMARY KEY,
    account_id TEXT NOT NULL REFERENCES account(id),
    date TEXT NOT NULL,
    amount INTEGER NOT NULL {_cents("amount")},
    label TEXT NOT NULL,
    category_id TEXT REFERENCES category(id),
    kind TEXT NOT NULL DEFAULT 'normal' CHECK (kind IN ('normal', 'internal_transfer')),
    source TEXT NOT NULL CHECK (source IN ('user', 'hermes', 'import')),
    source_ref TEXT,
    status TEXT NOT NULL DEFAULT 'ok' CHECK (status IN ('ok', 'to_review')),
    review_hint TEXT,
    external_id TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_transactions_account_date ON transactions (account_id, date);
CREATE INDEX IF NOT EXISTS idx_transactions_status ON transactions (status);
CREATE TABLE IF NOT EXISTS recurring (
    id TEXT PRIMARY KEY,
    label TEXT NOT NULL,
    amount INTEGER NOT NULL {_cents("amount")},
    day_of_month INTEGER NOT NULL CHECK (day_of_month BETWEEN 1 AND 31),
    category_id TEXT REFERENCES category(id),
    account_id TEXT NOT NULL REFERENCES account(id),
    active INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS goal (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    target_amount INTEGER NOT NULL {_cents("target_amount")},
    due_date TEXT,
    saved_amount INTEGER NOT NULL DEFAULT 0 {_cents("saved_amount")},
    account_id TEXT REFERENCES account(id),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS category_rule (
    id TEXT PRIMARY KEY,
    match TEXT NOT NULL,
    category_id TEXT NOT NULL REFERENCES category(id),
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS change_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    change_group_id TEXT NOT NULL,
    actor TEXT NOT NULL CHECK (actor IN ('user', 'hermes')),
    entity TEXT NOT NULL,
    entity_id TEXT NOT NULL,
    before TEXT,
    after TEXT,
    created_at TEXT NOT NULL,
    undone_at TEXT,
    undone_by TEXT CHECK (undone_by IS NULL OR undone_by IN ('user', 'hermes'))
);
CREATE INDEX IF NOT EXISTS idx_change_log_group ON change_log (change_group_id);
CREATE INDEX IF NOT EXISTS idx_change_log_row ON change_log (entity, entity_id);
CREATE INDEX IF NOT EXISTS idx_change_log_created ON change_log (created_at);
CREATE TABLE IF NOT EXISTS pending_confirmation (
    id TEXT PRIMARY KEY,
    tool TEXT NOT NULL,
    actor TEXT NOT NULL CHECK (actor IN ('user', 'hermes')),
    arguments TEXT NOT NULL,
    impact TEXT NOT NULL,
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    used_at TEXT
);
CREATE TABLE IF NOT EXISTS review (
    id TEXT PRIMARY KEY,
    period_start TEXT NOT NULL,
    period_end TEXT NOT NULL,
    status TEXT NOT NULL CHECK (status IN ('complete', 'provisional')),
    headline TEXT NOT NULL,
    figures TEXT NOT NULL,
    comments TEXT NOT NULL,
    created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_review_created ON review (created_at);
CREATE TABLE IF NOT EXISTS bank_link (
    id TEXT PRIMARY KEY,
    aspsp TEXT NOT NULL,
    country TEXT NOT NULL,
    identification_hash TEXT NOT NULL UNIQUE,
    account_uid TEXT NOT NULL,
    account_id TEXT NOT NULL REFERENCES account(id),
    session_id TEXT NOT NULL,
    valid_until TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'expired')),
    last_fetch_at TEXT,
    last_error TEXT,
    balance_gap INTEGER,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS bank_link_request (
    state TEXT PRIMARY KEY,
    aspsp TEXT NOT NULL,
    country TEXT NOT NULL,
    created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS app_token (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    token_hash TEXT NOT NULL,
    created_at TEXT NOT NULL,
    revoked_at TEXT
);
"""

ENTITIES = ("account", "category", "transactions", "recurring", "goal", "category_rule")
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
    def update(entity: str, entity_id: str, values: dict) -> "Op":
        return Op("update", entity, entity_id, dict(values))

    @staticmethod
    def delete(entity: str, entity_id: str) -> "Op":
        return Op("delete", entity, entity_id)

    @staticmethod
    def ref(name: str) -> Ref:
        return Ref(name)


def _iso(moment: datetime) -> str:
    return moment.astimezone(timezone.utc).isoformat(timespec="microseconds")


IntegrityError = sqlite3.IntegrityError
DatabaseError = sqlite3.DatabaseError
_HEX_KEY = re.compile(r"[0-9a-f]{64}")


class BudgetStore:
    def __init__(self, path: str = BUDGET_DB_PATH, clock: Callable[[], datetime] = lambda: datetime.now(timezone.utc),
                 *, key: Optional[str] = None):
        """[key]: 64 hex characters (a raw 256-bit SQLCipher key); None keeps the file plain."""
        if key is not None and not _HEX_KEY.fullmatch(key):
            raise ValueError("the budget key must be 64 lowercase hex characters")
        self._key = key
        self.path = path
        self._clock = clock
        directory = os.path.dirname(path)
        if directory:
            os.makedirs(directory, exist_ok=True)
        with self._connect() as conn:
            conn.executescript(_SCHEMA)
            # Additive migrations for files created by an earlier version.
            pending_columns = {row["name"] for row in conn.execute("PRAGMA table_info(pending_confirmation)")}
            for column in ("question", "rejected_at"):
                if column not in pending_columns:
                    conn.execute(f"ALTER TABLE pending_confirmation ADD COLUMN {column} TEXT")
            transaction_columns = {row["name"] for row in conn.execute("PRAGMA table_info(transactions)")}
            if "external_id" not in transaction_columns:  # the bank's reference of a fetched line
                conn.execute("ALTER TABLE transactions ADD COLUMN external_id TEXT")
            conn.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_transactions_external "
                         "ON transactions (account_id, external_id) WHERE external_id IS NOT NULL")
            category_columns = {row["name"] for row in conn.execute("PRAGMA table_info(category)")}
            if "parent_id" not in category_columns:
                conn.execute("ALTER TABLE category ADD COLUMN parent_id TEXT REFERENCES category(id)")
            self._columns = {
                entity: {row["name"] for row in conn.execute(f"PRAGMA table_info({entity})")} for entity in ENTITIES
            }

    def _connect(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.path)
        if self._key is not None:
            conn.execute(f"PRAGMA key = \"x'{self._key}'\"")  # validated hex only, never user input
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys = ON")
        return conn

    def _now(self) -> str:
        return _iso(self._clock())

    def today(self) -> str:
        """Today's date (UTC) as YYYY-MM-DD, from the store's clock."""
        return self._clock().astimezone(timezone.utc).date().isoformat()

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

    def find_transactions(self, *, month: Optional[str] = None, account_id: Optional[str] = None,
                          account_ids: Optional[list] = None,
                          category_id: Optional[str] = None, uncategorized: bool = False,
                          status: Optional[str] = None, kind: Optional[str] = None,
                          label_contains: Optional[str] = None,
                          date_from: Optional[str] = None, date_to: Optional[str] = None,
                          limit: Optional[int] = None) -> list:
        """Transactions matching every given filter, most recent date first."""
        clauses, params = [], []
        if month:
            clauses.append("substr(date, 1, 7) = ?")
            params.append(month)
        for column, value in (("account_id", account_id), ("category_id", category_id), ("status", status),
                              ("kind", kind)):
            if value is not None:
                clauses.append(f"{column} = ?")
                params.append(value)
        if account_ids is not None:
            clauses.append(f"account_id IN ({', '.join('?' for _ in account_ids)})" if account_ids else "0")
            params.extend(account_ids)
        if uncategorized:
            clauses.append("category_id IS NULL")
        if label_contains:
            escaped = label_contains.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            clauses.append("label LIKE ? ESCAPE '\\'")
            params.append(f"%{escaped}%")
        if date_from:
            clauses.append("date >= ?")
            params.append(date_from)
        if date_to:
            clauses.append("date <= ?")
            params.append(date_to)
        where = f" WHERE {' AND '.join(clauses)}" if clauses else ""
        tail = " LIMIT ?" if limit is not None else ""
        if limit is not None:
            params.append(limit)
        with self._connect() as conn:
            found = conn.execute(f"SELECT * FROM transactions{where} ORDER BY date DESC, created_at DESC{tail}", params)
            return [dict(row) for row in found]

    # ── Pending confirmations ────────────────────────────────────────────────

    def create_pending(self, tool: str, arguments: dict, impact: dict, actor: str = "hermes",
                       question: str = "") -> str:
        """Freezes a write that needs the user's validation; it can be executed once within 30 minutes."""
        pending_id = uuid.uuid4().hex
        now = self._clock()
        with self._connect() as conn:
            conn.execute(
                "INSERT INTO pending_confirmation (id, tool, actor, arguments, impact, question, created_at, expires_at)"
                " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                (pending_id, tool, actor, _dump(arguments), _dump(impact), question, _iso(now),
                 _iso(now + CONFIRMATION_TTL)),
            )
        return pending_id

    def open_pending(self, pending_id: str) -> Optional[dict]:
        """The frozen write if it is unused and not expired, else None."""
        with self._connect() as conn:
            row = conn.execute(
                "SELECT * FROM pending_confirmation WHERE id = ? AND used_at IS NULL AND expires_at > ?",
                (pending_id, self._now()),
            ).fetchone()
        if row is None:
            return None
        return {"tool": row["tool"], "actor": row["actor"], "arguments": _load(row["arguments"]),
                "impact": _load(row["impact"])}

    def list_pending(self) -> list:
        """Writes waiting for the user's validation (unused, unexpired), oldest first, with their frozen impact."""
        with self._connect() as conn:
            rows = conn.execute(
                "SELECT id, tool, actor, impact, question, created_at, expires_at FROM pending_confirmation"
                " WHERE used_at IS NULL AND expires_at > ? ORDER BY created_at, id", (self._now(),)
            ).fetchall()
        return [{**dict(row), "impact": _load(row["impact"]), "question": row["question"] or ""} for row in rows]

    def reject_pending(self, pending_id: str) -> bool:
        """Closes a pending write without running it. False if it is unknown, used or expired."""
        now = self._now()
        with self._connect() as conn:
            return conn.execute(
                "UPDATE pending_confirmation SET used_at = ?, rejected_at = ? WHERE id = ? AND used_at IS NULL"
                " AND expires_at > ?", (now, now, pending_id, now)
            ).rowcount == 1

    def change_groups(self, since: Optional[str] = None, limit: int = 50) -> list:
        """Recent change groups, newest first: who, when, undone or not, row counts per entity and operation, and
        the net effect on transaction amounts (for receipts)."""
        clauses, params = [], []
        if since:
            clauses.append("created_at >= ?")
            params.append(since)
        where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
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
                amount = 0
                for entry in entries:
                    before, after = _load(entry["before"]), _load(entry["after"])
                    op = "insert" if before is None else "delete" if after is None else "update"
                    per_entity = counts.setdefault(entry["entity"], {})
                    per_entity[op] = per_entity.get(op, 0) + 1
                    if entry["entity"] == "transactions":
                        amount += (after or {}).get("amount", 0) - (before or {}).get("amount", 0)
                first = entries[0]
                result.append({"change_group_id": group["change_group_id"], "actor": first["actor"],
                               "created_at": first["created_at"], "undone": first["undone_at"] is not None,
                               "counts": counts, "amount": amount})
        return result

    # ── Reviews (Mario's fortnightly report: kept as published, outside change_log) ──

    def add_review(self, period_start: str, period_end: str, status: str, headline: str, figures: dict,
                   comments: dict) -> str:
        review_id = str(uuid.uuid4())
        with self._connect() as conn:
            conn.execute("INSERT INTO review (id, period_start, period_end, status, headline, figures, comments, "
                         "created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                         (review_id, period_start, period_end, status, headline, json.dumps(figures),
                          json.dumps(comments), self._now()))
        return review_id

    def reviews(self, limit: int = 12) -> list:
        """The latest reviews, newest first."""
        with self._connect() as conn:
            found = conn.execute("SELECT * FROM review ORDER BY created_at DESC, rowid DESC LIMIT ?", (limit,))
            return [self._decode_review(row) for row in found]

    def review(self, review_id: str) -> Optional[dict]:
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM review WHERE id = ?", (review_id,)).fetchone()
        return self._decode_review(row) if row else None

    # ── Bank links (SPEC-bank-sync): outside change_log, like reviews; session ids never leave the relay ─────

    def add_bank_request(self, state: str, aspsp: str, country: str) -> None:
        with self._connect() as conn:
            conn.execute("INSERT INTO bank_link_request (state, aspsp, country, created_at) VALUES (?, ?, ?, ?)",
                         (state, aspsp, country, self._now()))

    def take_bank_request(self, state: str) -> Optional[dict]:
        """The pending link request for [state], removed so it works once."""
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM bank_link_request WHERE state = ?", (state,)).fetchone()
            conn.execute("DELETE FROM bank_link_request WHERE state = ?", (state,))
        return dict(row) if row else None

    def bank_links(self) -> list:
        with self._connect() as conn:
            return [dict(r) for r in conn.execute("SELECT * FROM bank_link ORDER BY created_at, rowid")]

    def bank_link_by_hash(self, identification_hash: str) -> Optional[dict]:
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM bank_link WHERE identification_hash = ?",
                               (identification_hash,)).fetchone()
        return dict(row) if row else None

    def save_bank_link(self, **fields) -> str:
        """Inserts a link, or refreshes the one with the same identification_hash (a relink); returns its id."""
        now = self._now()
        existing = self.bank_link_by_hash(fields["identification_hash"])
        if existing:
            self.update_bank_link(existing["id"], **fields, status="active", last_error=None)
            return existing["id"]
        link_id = uuid.uuid4().hex
        row = {**fields, "id": link_id, "created_at": now, "updated_at": now}
        with self._connect() as conn:
            self._insert_row(conn, "bank_link", row)
        return link_id

    def update_bank_link(self, link_id: str, **fields) -> None:
        assignments = {**fields, "updated_at": self._now()}
        with self._connect() as conn:
            conn.execute(f"UPDATE bank_link SET {', '.join(f'{c} = ?' for c in assignments)} WHERE id = ?",
                         (*assignments.values(), link_id))

    def delete_bank_link(self, link_id: str) -> Optional[dict]:
        with self._connect() as conn:
            row = conn.execute("SELECT * FROM bank_link WHERE id = ?", (link_id,)).fetchone()
            conn.execute("DELETE FROM bank_link WHERE id = ?", (link_id,))
        return dict(row) if row else None

    @staticmethod
    def _decode_review(row: sqlite3.Row) -> dict:
        review = dict(row)
        review["figures"] = json.loads(review["figures"])
        return {**review, **json.loads(review.pop("comments"))}

    def mark_pending_used(self, pending_id: str) -> None:
        with self._connect() as conn:
            conn.execute("UPDATE pending_confirmation SET used_at = ? WHERE id = ?", (self._now(), pending_id))

    # ── Budget app token ─────────────────────────────────────────────────────

    def issue_app_token(self) -> str:
        """A new token for the Budget app; every previous one is revoked. Only its SHA-256 is stored."""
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

    def changes(self, change_group_id: str) -> list:
        with self._connect() as conn:
            rows = conn.execute(
                "SELECT * FROM change_log WHERE change_group_id = ? ORDER BY id", (change_group_id,)
            ).fetchall()
        return [self._decode_change(row) for row in rows]

    # ── Writes ───────────────────────────────────────────────────────────────

    def apply(self, actor: str, ops: list) -> str:
        """Runs every op in one SQLite transaction (all or nothing) and returns the change_group_id."""
        self._check_actor(actor)
        for op in ops:
            self._check_op(op)
        group = uuid.uuid4().hex
        refs: dict = {}
        now = self._now()  # one timestamp per group, so retention never splits a group
        with self._connect() as conn:
            for op in ops:
                values = {k: (refs[v.name] if isinstance(v, Ref) else v) for k, v in op.values.items()}
                if op.kind == "insert":
                    entity_id = uuid.uuid4().hex
                    row = {**values, "id": entity_id, "created_at": now, "updated_at": now}
                    self._insert_row(conn, op.entity, row)
                    if op.ref_name:
                        refs[op.ref_name] = entity_id
                    before = None
                elif op.kind == "update":
                    entity_id = op.entity_id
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
            for entry in entries:
                later = conn.execute(
                    "SELECT 1 FROM change_log WHERE entity = ? AND entity_id = ? AND id > ?"
                    " AND change_group_id != ? AND undone_at IS NULL LIMIT 1",
                    (entry["entity"], entry["entity_id"], entry["id"], change_group_id),
                ).fetchone()
                if later:
                    raise UndoRefused(f"a later change modified {entry['entity']} {entry['entity_id']}")
            try:
                for entry in reversed(entries):
                    self._restore(conn, entry["entity"], entry["entity_id"], _load(entry["before"]))
            except sqlite3.IntegrityError as error:
                raise UndoRefused(f"other rows depend on this change: {error}") from None
            conn.execute(
                "UPDATE change_log SET undone_at = ?, undone_by = ? WHERE change_group_id = ?",
                (self._now(), actor, change_group_id),
            )

    def purge_change_log(self) -> int:
        """Deletes change_log entries older than 90 days; their groups can no longer be undone."""
        cutoff = _iso(self._clock() - CHANGE_LOG_RETENTION)
        with self._connect() as conn:
            return conn.execute("DELETE FROM change_log WHERE created_at < ?", (cutoff,)).rowcount

    # ── Internals ────────────────────────────────────────────────────────────

    def _restore(self, conn, entity: str, entity_id: str, before: Optional[dict]) -> None:
        conn.execute(f"DELETE FROM {entity} WHERE id = ?", (entity_id,))
        if before is not None:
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
        unknown = set(op.values) - (self._columns[op.entity] - _MANAGED_COLUMNS)
        if unknown:
            raise ValueError(f"unknown or managed columns for {op.entity}: {sorted(unknown)}")
        if op.kind != "insert" and not op.entity_id:
            raise ValueError(f"{op.kind} needs an entity_id")

    @staticmethod
    def _decode_change(row: sqlite3.Row) -> dict:
        entry = dict(row)
        entry["before"] = _load(entry["before"])
        entry["after"] = _load(entry["after"])
        return entry


def _dump(row: Optional[dict]) -> Optional[str]:
    return None if row is None else json.dumps(row, ensure_ascii=False, sort_keys=True)


def _load(text: Optional[str]) -> Optional[dict]:
    return None if text is None else json.loads(text)


def _sha256(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()
