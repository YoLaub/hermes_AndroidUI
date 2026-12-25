import sqlite3
import uuid
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path

from gaston.domain.inventory import (
    InventoryLocation,
    InventorySource,
    InventoryStatus,
    StockObservation,
    canonicalize_item_name,
)
from gaston.domain.shopping_gap import label_words
from gaston.services.gestures import ensure_schema, log_change, row_of


@dataclass(frozen=True)
class StoredInventoryObservation:
    """A confirmed inventory observation persisted with a UTC-aware timestamp."""

    item_id: str
    owner_parent_id: str
    canonical_name: str
    location: InventoryLocation
    # Confidence is retained in status; availability describes whether it can be used.
    status: InventoryStatus
    availability: InventoryStatus
    quantity_text: str | None
    confidence: float
    observed_at: datetime
    source: InventorySource
    note: str | None


class InventoryItemConflict(Exception):
    """Raised when an edit would collide with the caller's existing item at that location."""


@dataclass(frozen=True)
class StoredReceiptPurchase:
    owner_parent_id: str
    proposal_id: str
    label: str
    quantity_text: str | None


def find_stock_row(connection: sqlite3.Connection, label: str) -> dict[str, object] | None:
    words = label_words(label)
    rows = [dict(row) for row in connection.execute("SELECT * FROM inventory_observations ORDER BY observed_at DESC")]
    named = [row for row in rows if words and label_words(str(row["canonical_name"])) == words]
    return next((row for row in named if row["availability"] in {"out", "low"}), named[0] if named else None)


def put_at_home(
    connection: sqlite3.Connection, *, label: str, quantity_text: str | None, location: InventoryLocation,
    parent_id: str, change_id: str,
) -> bool:
    """In the caller's transaction, record a bought item where the family keeps it, else in [location].

    Free-text quantities cannot be added up: a quantity still in stock is kept, a finished one is replaced.
    """
    if not label_words(label):
        return False
    before = find_stock_row(connection, label)
    now = datetime.now(UTC).isoformat()
    if before is None:
        item_id = str(uuid.uuid4())
        connection.execute(
            """INSERT INTO inventory_observations (item_id, owner_parent_id, canonical_name, location, status, availability,
                quantity_text, confidence, observed_at, source, note)
            VALUES (?, ?, ?, ?, 'confirmed', 'confirmed', ?, 1.0, ?, 'parent_report', NULL)""",
            (item_id, parent_id, canonicalize_item_name(label), location, quantity_text, now),
        )
    else:
        item_id = str(before["item_id"])
        finished = before["availability"] in {"out", "low"} or before["quantity_text"] is None
        connection.execute(
            """UPDATE inventory_observations SET owner_parent_id = ?, status = 'confirmed', availability = 'confirmed',
                quantity_text = ?, confidence = 1.0, observed_at = ?, source = 'parent_report' WHERE item_id = ?""",
            (parent_id, quantity_text if finished else before["quantity_text"], now, item_id),
        )
    log_change(connection, change_id=change_id, parent_id=parent_id, table="inventory_observations", before=before,
               after=row_of(connection, "inventory_observations", item_id), optional=True)
    return True


class SQLiteInventoryStore:
    """SQLite registry of active, parent-scoped confirmed inventory observations.

    ``observed_at`` must be timezone-aware; it is persisted and returned in UTC.
    """

    def __init__(self, database_path: str | Path) -> None:
        if str(database_path) == ":memory:":
            self._database_path = f"file:inventory-{uuid.uuid4().hex}?mode=memory&cache=shared"
            self._use_uri = True
            # Keep one connection open: a shared in-memory database lives only while
            # at least one connection to its URI exists.
            self._anchor_connection = self._connect()
        else:
            self._database_path = Path(database_path)
            self._database_path.parent.mkdir(parents=True, exist_ok=True)
            self._use_uri = False
            self._anchor_connection = None
        self._initialize()

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self._database_path, uri=self._use_uri)
        connection.row_factory = sqlite3.Row
        return connection

    def _initialize(self) -> None:
        with self._connect() as connection:
            ensure_schema(connection)
            connection.execute(
                """
                CREATE TABLE IF NOT EXISTS inventory_observations (
                    item_id TEXT PRIMARY KEY,
                    owner_parent_id TEXT NOT NULL,
                    canonical_name TEXT NOT NULL,
                    location TEXT NOT NULL,
                    status TEXT NOT NULL CHECK (status IN ('confirmed', 'estimated')),
                    availability TEXT NOT NULL DEFAULT 'confirmed' CHECK (availability IN ('confirmed', 'estimated', 'low', 'out', 'use_soon')),
                    quantity_text TEXT,
                    confidence REAL NOT NULL,
                    observed_at TEXT NOT NULL,
                    source TEXT NOT NULL CHECK (source IN ('parent_report', 'receipt_import')),
                    note TEXT,
                    UNIQUE (canonical_name, location)
                )
                """
            )
            connection.execute(
                """
                CREATE TABLE IF NOT EXISTS receipt_purchase_history (
                    owner_parent_id TEXT NOT NULL,
                    proposal_id TEXT NOT NULL,
                    label TEXT NOT NULL,
                    quantity_text TEXT,
                    PRIMARY KEY (proposal_id, label)
                )
                """
            )
            schema = connection.execute("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'inventory_observations'").fetchone()[0]
            if "receipt_import" not in schema or "estimated" not in schema:
                connection.executescript(
                    """
                    ALTER TABLE inventory_observations RENAME TO inventory_observations_legacy;
                    CREATE TABLE inventory_observations (
                        item_id TEXT PRIMARY KEY, owner_parent_id TEXT NOT NULL, canonical_name TEXT NOT NULL,
                        location TEXT NOT NULL, status TEXT NOT NULL CHECK (status IN ('confirmed', 'estimated')),
                        quantity_text TEXT, confidence REAL NOT NULL, observed_at TEXT NOT NULL,
                        source TEXT NOT NULL CHECK (source IN ('parent_report', 'receipt_import')), note TEXT,
                        UNIQUE (canonical_name, location)
                    );
                    INSERT INTO inventory_observations SELECT * FROM inventory_observations_legacy;
                    DROP TABLE inventory_observations_legacy;
                    """
                )
            columns = {row["name"] for row in connection.execute("PRAGMA table_info(inventory_observations)")}
            if "availability" not in columns:
                connection.execute(
                    "ALTER TABLE inventory_observations ADD COLUMN availability TEXT NOT NULL DEFAULT 'confirmed' "
                    "CHECK (availability IN ('confirmed', 'estimated', 'low', 'out', 'use_soon'))"
                )
            # Inventory is now shared between the two parents: uniqueness is (name, location),
            # not (parent, name, location). Rebuild a table still carrying the old constraint.
            current_schema = connection.execute(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'inventory_observations'"
            ).fetchone()[0]
            if "owner_parent_id, canonical_name, location" in current_schema.replace("\n", " ").replace("  ", " "):
                connection.executescript(
                    """
                    ALTER TABLE inventory_observations RENAME TO inventory_observations_owned;
                    CREATE TABLE inventory_observations (
                        item_id TEXT PRIMARY KEY, owner_parent_id TEXT NOT NULL, canonical_name TEXT NOT NULL,
                        location TEXT NOT NULL, status TEXT NOT NULL CHECK (status IN ('confirmed', 'estimated')),
                        availability TEXT NOT NULL DEFAULT 'confirmed' CHECK (availability IN ('confirmed', 'estimated', 'low', 'out', 'use_soon')),
                        quantity_text TEXT, confidence REAL NOT NULL, observed_at TEXT NOT NULL,
                        source TEXT NOT NULL CHECK (source IN ('parent_report', 'receipt_import')), note TEXT,
                        UNIQUE (canonical_name, location)
                    );
                    INSERT OR IGNORE INTO inventory_observations
                        SELECT item_id, owner_parent_id, canonical_name, location, status, availability,
                               quantity_text, confidence, observed_at, source, note
                        FROM inventory_observations_owned;
                    DROP TABLE inventory_observations_owned;
                    """
                )

    def record(
        self,
        observation: StockObservation,
        *,
        owner_parent_id: str,
        observed_at: datetime,
        change_id: str | None = None,
    ) -> StoredInventoryObservation:
        """Create or replace the parent's observation for its item and location."""
        return self.record_batch(
            [observation], owner_parent_id=owner_parent_id, observed_at=observed_at, change_id=change_id
        )[0]

    def record_batch(
        self,
        observations: list[StockObservation],
        *,
        owner_parent_id: str,
        observed_at: datetime,
        change_id: str | None = None,
    ) -> list[StoredInventoryObservation]:
        """Atomically create or replace all observations in a confirmed batch.

        With a [change_id], the write is the parent's own gesture and is logged for undo.
        """
        if not observations:
            raise ValueError("at least one inventory observation is required")
        if observed_at.tzinfo is None or observed_at.utcoffset() is None:
            raise ValueError("observed_at must be timezone-aware")
        for observation in observations:
            if observation.source == "parent_report" and observation.status == "estimated":
                raise ValueError("parent reports cannot create estimated inventory observations")
            if observation.source == "receipt_import" and observation.status != "estimated":
                raise ValueError("only receipt_import may create estimated inventory observations")

        observed_at_utc = observed_at.astimezone(UTC)
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            for observation in observations:
                before = self._row_named(connection, observation)
                connection.execute(
                    """
                    INSERT INTO inventory_observations (
                        item_id, owner_parent_id, canonical_name, location, status, availability,
                        quantity_text, confidence, observed_at, source, note
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(canonical_name, location) DO UPDATE SET
                        owner_parent_id = excluded.owner_parent_id,
                        status = excluded.status,
                        availability = excluded.availability,
                        quantity_text = excluded.quantity_text,
                        confidence = excluded.confidence,
                        observed_at = excluded.observed_at,
                        source = excluded.source,
                        note = excluded.note
                    """,
                    (
                        str(uuid.uuid4()), owner_parent_id, observation.canonical_name,
                        observation.location,
                        "estimated" if observation.status == "estimated" else "confirmed",
                        observation.status,
                        observation.quantity_text,
                        observation.confidence, observed_at_utc.isoformat(), observation.source,
                        observation.note,
                    ),
                )
                if change_id is not None:
                    log_change(connection, change_id=change_id, parent_id=owner_parent_id,
                               table="inventory_observations", before=before,
                               after=self._row_named(connection, observation))
            rows = [
                connection.execute(
                    """
                    SELECT item_id, owner_parent_id, canonical_name, location, status, availability,
                           quantity_text, confidence, observed_at, source, note
                    FROM inventory_observations
                    WHERE canonical_name = ? AND location = ?
                    """,
                    (observation.canonical_name, observation.location),
                ).fetchone()
                for observation in observations
            ]
        return [self._observation_from_row(row) for row in rows]

    @staticmethod
    def _row_named(connection: sqlite3.Connection, observation: StockObservation) -> dict[str, object] | None:
        row = connection.execute(
            "SELECT * FROM inventory_observations WHERE canonical_name = ? AND location = ?",
            (observation.canonical_name, observation.location),
        ).fetchone()
        return None if row is None else dict(row)

    def record_receipt_purchases(self, *, owner_parent_id: str, proposal_id: str, items: list[tuple[str, str | None]]) -> None:
        with self._connect() as connection:
            connection.executemany(
                "INSERT OR IGNORE INTO receipt_purchase_history (owner_parent_id, proposal_id, label, quantity_text) VALUES (?, ?, ?, ?)",
                [(owner_parent_id, proposal_id, label, quantity_text) for label, quantity_text in items],
            )

    def list_receipt_purchases(self) -> list[StoredReceiptPurchase]:
        with self._connect() as connection:
            rows = connection.execute(
                "SELECT owner_parent_id, proposal_id, label, quantity_text FROM receipt_purchase_history ORDER BY rowid"
            ).fetchall()
        return [StoredReceiptPurchase(**dict(row)) for row in rows]

    def find(self, label: str) -> StoredInventoryObservation | None:
        """The stock item a label names, whatever the wording; the one to buy first when several places hold it."""
        with self._connect() as connection:
            row = find_stock_row(connection, label)
        return None if row is None else self._observation_from_row(row)

    def list_active(self) -> list[StoredInventoryObservation]:
        """Every active confirmed observation — inventory is shared by the two parents."""
        with self._connect() as connection:
            rows = connection.execute(
                """
                SELECT item_id, owner_parent_id, canonical_name, location, status, availability,
                       quantity_text, confidence, observed_at, source, note
                FROM inventory_observations
                ORDER BY observed_at ASC, item_id ASC
                """
            ).fetchall()
        return [self._observation_from_row(row) for row in rows]

    def update_item(
        self,
        *,
        item_id: str,
        actor_parent_id: str,
        label: str | None = None,
        location: InventoryLocation | None = None,
        status: InventoryStatus | None = None,
        quantity_text: str | None = None,
        clear_quantity_text: bool = False,
        observed_at: datetime | None = None,
        change_id: str | None = None,
    ) -> StoredInventoryObservation | None:
        """Apply a parent's partial edit in place, keeping ``item_id`` stable.

        Editing makes the observation a first-hand parent report: it is no longer
        an estimate derived from a receipt, whatever it was before.
        """
        if status == "estimated":
            raise ValueError("parent edits cannot make an inventory observation estimated")
        observed_at = observed_at or datetime.now(UTC)
        if observed_at.tzinfo is None or observed_at.utcoffset() is None:
            raise ValueError("observed_at must be timezone-aware")

        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            before = row_of(connection, "inventory_observations", item_id)
            row = connection.execute(
                """
                SELECT item_id, owner_parent_id, canonical_name, location, status, availability,
                       quantity_text, confidence, observed_at, source, note
                FROM inventory_observations
                WHERE item_id = ?
                """,
                (item_id,),
            ).fetchone()
            if row is None:
                return None
            new_name = " ".join(label.split()).casefold() if label is not None else row["canonical_name"]
            new_quantity = None if clear_quantity_text else (quantity_text if quantity_text is not None else row["quantity_text"])
            try:
                connection.execute(
                    """
                    UPDATE inventory_observations
                    SET owner_parent_id = ?, canonical_name = ?, location = ?, status = 'confirmed', availability = ?,
                        quantity_text = ?, confidence = 1.0, observed_at = ?, source = 'parent_report'
                    WHERE item_id = ?
                    """,
                    (
                        actor_parent_id,
                        new_name,
                        location or row["location"],
                        status or row["availability"],
                        new_quantity,
                        observed_at.astimezone(UTC).isoformat(),
                        item_id,
                    ),
                )
            except sqlite3.IntegrityError as error:
                raise InventoryItemConflict(item_id) from error
            if change_id is not None:
                log_change(connection, change_id=change_id, parent_id=actor_parent_id, table="inventory_observations",
                           before=before, after=row_of(connection, "inventory_observations", item_id))
            updated = connection.execute(
                """
                SELECT item_id, owner_parent_id, canonical_name, location, status, availability,
                       quantity_text, confidence, observed_at, source, note
                FROM inventory_observations WHERE item_id = ?
                """,
                (item_id,),
            ).fetchone()
        return self._observation_from_row(updated)

    def delete_item(self, *, item_id: str, actor_parent_id: str | None = None, change_id: str | None = None) -> bool:
        """Delete exactly one inventory observation from the shared family stock."""
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            before = row_of(connection, "inventory_observations", item_id)
            cursor = connection.execute(
                "DELETE FROM inventory_observations WHERE item_id = ?",
                (item_id,),
            )
            if change_id is not None and before is not None:
                log_change(connection, change_id=change_id, parent_id=actor_parent_id or before["owner_parent_id"],
                           table="inventory_observations", before=before, after=None)
        return cursor.rowcount == 1

    def list_recipe_stock(self) -> list[dict[str, str | None]]:
        """The deliberately minimal family stock projection for recipe reasoning."""
        return [
            {
                "label": observation.canonical_name,
                "location": observation.location,
                "availability": observation.availability,
                "confidence": observation.status,
                "quantity_text": observation.quantity_text,
            }
            for observation in self.list_active()
        ]

    @staticmethod
    def _observation_from_row(row: sqlite3.Row | None) -> StoredInventoryObservation:
        if row is None:
            raise RuntimeError("recorded inventory observation could not be retrieved")
        return StoredInventoryObservation(
            item_id=row["item_id"],
            owner_parent_id=row["owner_parent_id"],
            canonical_name=row["canonical_name"],
            location=row["location"],
            status=row["status"],
            availability=row["availability"],
            quantity_text=row["quantity_text"],
            confidence=row["confidence"],
            observed_at=datetime.fromisoformat(row["observed_at"]),
            source=row["source"],
            note=row["note"],
        )
