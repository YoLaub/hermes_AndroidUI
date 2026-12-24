import sqlite3
from pathlib import Path

from gaston.services.lazy import LazyStore

SlotKey = tuple[str, str]


class SQLiteMenuSlotStore:
    """Where each menu slot takes its meal from, once a parent has rearranged the week.

    The confirmed weekly plan stays untouched: this only records a permutation over it.
    The arrangement is shared by the two parents (one family menu), keyed by the plan it
    was made against so a new plan starts from its own order. `owner_parent_id` is kept
    only as "last rearranged by".
    """

    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        self._initialize()

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self._database_path, timeout=30)
        connection.row_factory = sqlite3.Row
        return connection

    def _initialize(self) -> None:
        with self._connect() as connection:
            connection.execute(
                """
                CREATE TABLE IF NOT EXISTS menu_slot_assignments (
                    owner_parent_id TEXT NOT NULL,
                    plan_signature TEXT NOT NULL,
                    slot_date TEXT NOT NULL,
                    slot_meal_type TEXT NOT NULL,
                    source_date TEXT NOT NULL,
                    source_meal_type TEXT NOT NULL,
                    PRIMARY KEY (plan_signature, slot_date, slot_meal_type)
                )
                """
            )
            schema = connection.execute(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'menu_slot_assignments'"
            ).fetchone()[0]
            if "owner_parent_id, plan_signature, slot_date, slot_meal_type" in schema.replace("\n", " ").replace("  ", " "):
                connection.executescript(
                    """
                    ALTER TABLE menu_slot_assignments RENAME TO menu_slot_assignments_owned;
                    CREATE TABLE menu_slot_assignments (
                        owner_parent_id TEXT NOT NULL, plan_signature TEXT NOT NULL,
                        slot_date TEXT NOT NULL, slot_meal_type TEXT NOT NULL,
                        source_date TEXT NOT NULL, source_meal_type TEXT NOT NULL,
                        PRIMARY KEY (plan_signature, slot_date, slot_meal_type)
                    );
                    INSERT OR IGNORE INTO menu_slot_assignments
                        SELECT owner_parent_id, plan_signature, slot_date, slot_meal_type, source_date, source_meal_type
                        FROM menu_slot_assignments_owned;
                    DROP TABLE menu_slot_assignments_owned;
                    """
                )

    def assignments(self, *, plan_signature: str) -> dict[SlotKey, SlotKey]:
        """Return only the slots that no longer hold their own meal."""
        with self._connect() as connection:
            rows = connection.execute(
                """
                SELECT slot_date, slot_meal_type, source_date, source_meal_type
                FROM menu_slot_assignments
                WHERE plan_signature = ?
                """,
                (plan_signature,),
            ).fetchall()
        return {
            (row["slot_date"], row["slot_meal_type"]): (row["source_date"], row["source_meal_type"])
            for row in rows
        }

    def swap(
        self, *, actor_parent_id: str, plan_signature: str, first: SlotKey, second: SlotKey
    ) -> dict[SlotKey, SlotKey]:
        """Exchange what the two slots currently hold and return the new permutation."""
        assignments = self.assignments(plan_signature=plan_signature)
        updated = {first: assignments.get(second, second), second: assignments.get(first, first)}
        with self._connect() as connection:
            for slot, source in updated.items():
                if slot == source:
                    connection.execute(
                        "DELETE FROM menu_slot_assignments WHERE plan_signature = ? AND slot_date = ? AND slot_meal_type = ?",
                        (plan_signature, *slot),
                    )
                    continue
                connection.execute(
                    """
                    INSERT INTO menu_slot_assignments (
                        owner_parent_id, plan_signature, slot_date, slot_meal_type, source_date, source_meal_type
                    ) VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(plan_signature, slot_date, slot_meal_type) DO UPDATE SET
                        owner_parent_id = excluded.owner_parent_id,
                        source_date = excluded.source_date,
                        source_meal_type = excluded.source_meal_type
                    """,
                    (actor_parent_id, plan_signature, *slot, *source),
                )
        return self.assignments(plan_signature=plan_signature)


menu_slot_store = LazyStore(SQLiteMenuSlotStore)
