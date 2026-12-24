"""Undo for what a parent does themselves (SPEC-gaston-hermes §6).

A gesture is logged in the very transaction that applies it, as the rows it touched before and after. Undoing puts the
"before" rows back, only while the "after" rows are still exactly as the gesture left them.
"""
import json
import sqlite3
from datetime import UTC, datetime, timedelta
from pathlib import Path
from uuid import NAMESPACE_URL, uuid4, uuid5

from gaston.services.lazy import LazyStore

RETENTION_DAYS = 90
# The only tables a gesture writes, with their key and the family-state domain the other phone watches.
_TABLES = {
    "inventory_observations": ("item_id", "inventory"),
    "shopping_list_items": ("item_id", "shopping_list"),
    "shopping_lists": ("list_id", "shopping_list"),
    "recipe_book": ("recipe_id", "recipe_book"),
    "proposals": ("proposal_id", "proposals"),
    "confirmations": ("proposal_id", "menu"),
}
_SCHEMA = """
CREATE TABLE IF NOT EXISTS gestures (
    change_id TEXT PRIMARY KEY,
    parent_id TEXT NOT NULL,
    changes_json TEXT NOT NULL,
    created_at TEXT NOT NULL,
    undone_at TEXT
)
"""


class GestureNotFound(LookupError):
    """No such gesture for this parent."""


class GestureUndoRefused(ValueError):
    """Already undone, or what it wrote has changed since."""


def new_change_id(parent_id: str, idempotency_key: str | None = None) -> str:
    """A replayed offline request must name the change its first run made: the id then derives from its key."""
    return str(uuid5(NAMESPACE_URL, f"gaston:{parent_id}:{idempotency_key}")) if idempotency_key else str(uuid4())


def ensure_schema(connection: sqlite3.Connection) -> None:
    connection.execute(_SCHEMA)


def row_of(connection: sqlite3.Connection, table: str, key: str) -> dict[str, object] | None:
    row = connection.execute(f"SELECT * FROM {table} WHERE {_TABLES[table][0]} = ?", (key,)).fetchone()
    return None if row is None else dict(row)


def log_change(
    connection: sqlite3.Connection,
    *,
    change_id: str,
    parent_id: str,
    table: str,
    before: dict[str, object] | None,
    after: dict[str, object] | None,
    optional: bool = False,
) -> None:
    """Add one touched row to the gesture, in the caller's transaction.

    An [optional] row that has changed since is left alone by the undo instead of refusing it.
    """
    known = connection.execute("SELECT changes_json FROM gestures WHERE change_id = ?", (change_id,)).fetchone()
    changes = json.loads(known[0]) if known else []
    changes.append({"table": table, "before": before, "after": after, "optional": optional})
    connection.execute(
        "INSERT INTO gestures (change_id, parent_id, changes_json, created_at) VALUES (?, ?, ?, ?) "
        "ON CONFLICT (change_id) DO UPDATE SET changes_json = excluded.changes_json",
        (change_id, parent_id, json.dumps(changes, ensure_ascii=False), datetime.now(UTC).isoformat()),
    )


class SQLiteGestureStore:
    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        with self._connect() as connection:
            ensure_schema(connection)

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self._database_path)
        connection.row_factory = sqlite3.Row
        return connection

    def undo(self, change_id: str, *, parent_id: str) -> set[str]:
        """Put everything back, or nothing; returns the family-state domains that moved."""
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            gesture = connection.execute(
                "SELECT changes_json, undone_at FROM gestures WHERE change_id = ? AND parent_id = ?",
                (change_id, parent_id),
            ).fetchone()
            if gesture is None:
                raise GestureNotFound(change_id)
            if gesture["undone_at"] is not None:
                raise GestureUndoRefused("this change has already been undone")
            applicable = []
            for change in json.loads(gesture["changes_json"]):
                if self._still_as_left(connection, change):
                    applicable.append(change)
                elif not change["optional"]:
                    raise GestureUndoRefused("this has changed since")
            try:
                for change in reversed(applicable):
                    self._restore(connection, change)
            except sqlite3.IntegrityError as error:  # the same item was stated again in the meantime
                raise GestureUndoRefused("this has changed since") from error
            connection.execute(
                "UPDATE gestures SET undone_at = ? WHERE change_id = ?", (datetime.now(UTC).isoformat(), change_id)
            )
        return {_TABLES[change["table"]][1] for change in applicable}

    @staticmethod
    def _still_as_left(connection: sqlite3.Connection, change: dict) -> bool:
        table, after = change["table"], change["after"]
        key = _TABLES[table][0]
        if row_of(connection, table, (after or change["before"])[key]) != after:
            return False
        if table != "shopping_list_items":
            return True
        # A finished list is a record of what was bought: only undoing the closing itself takes an item out of it.
        if change["before"] is not None and change["before"]["list_id"] != after["list_id"]:
            return True
        return connection.execute(
            "SELECT 1 FROM shopping_lists WHERE list_id = ? AND status = 'active'", (after["list_id"],)
        ).fetchone() is not None

    @staticmethod
    def _restore(connection: sqlite3.Connection, change: dict) -> None:
        table, before, after = change["table"], change["before"], change["after"]
        key = _TABLES[table][0]
        if after is not None:
            connection.execute(f"DELETE FROM {table} WHERE {key} = ?", (after[key],))
        if before is not None:
            columns = ", ".join(before)
            marks = ", ".join("?" for _ in before)
            connection.execute(f"INSERT INTO {table} ({columns}) VALUES ({marks})", tuple(before.values()))
        if table == "recipe_book" and before is not None:  # its categories live in a table without a key of its own
            connection.executemany("INSERT INTO recipe_book_categories (recipe_id, category) VALUES (?, ?)",
                                   [(before[key], category) for category in json.loads(before["entry_json"])["categories"]])

    def purge(self, *, now: datetime | None = None) -> int:
        limit = (now or datetime.now(UTC)) - timedelta(days=RETENTION_DAYS)
        with self._connect() as connection:
            return connection.execute("DELETE FROM gestures WHERE created_at < ?", (limit.isoformat(),)).rowcount


gesture_store = LazyStore(SQLiteGestureStore)
