"""Copy the old service's database into the relay's: `python -m gaston.migrate /path/to/gaston-family.db`.

Run it in the relay container once the old service is stopped. The target must hold no family data yet; the source is
opened read-only. It prints row counts and the parent ids to issue tokens for, nothing else.
"""
import sqlite3
import sys
from dataclasses import dataclass
from pathlib import Path

from gaston.services.devices import SQLiteDeviceStore
from gaston.services.dish_drawings import SQLiteDishDrawingStore
from gaston.services.family_state import SQLiteFamilyStateStore
from gaston.services.gestures import SQLiteGestureStore
from gaston.services.idempotency import SQLiteIdempotencyStore
from gaston.services.inventory import SQLiteInventoryStore
from gaston.services.lazy import database_path
from gaston.services.menu_slots import SQLiteMenuSlotStore
from gaston.services.parent_tokens import SQLiteParentTokenStore
from gaston.services.proposals import SQLiteProposalStore
from gaston.services.recipe_book import SQLiteRecipeBookStore
from gaston.services.shopping_lists import SQLiteShoppingListStore
from gaston.services.stock_suggestions import SQLiteStockSuggestionStore
from gaston.services.weekly_planning_jobs import SQLiteWeeklyPlanningJobStore

STORES = (SQLiteProposalStore, SQLiteInventoryStore, SQLiteShoppingListStore, SQLiteRecipeBookStore,
          SQLiteMenuSlotStore, SQLiteFamilyStateStore, SQLiteIdempotencyStore, SQLiteDeviceStore,
          SQLiteWeeklyPlanningJobStore, SQLiteGestureStore, SQLiteParentTokenStore,
          SQLiteDishDrawingStore, SQLiteStockSuggestionStore)


class MigrationRefused(RuntimeError):
    """Nothing was written."""


@dataclass(frozen=True)
class MigrationReport:
    rows: dict[str, int]
    parent_ids: list[str]


def migrate(source: Path, target: Path) -> MigrationReport:
    if not source.is_file():
        raise MigrationRefused(f"no such file: {source}")
    origin = sqlite3.connect(f"{source.resolve().as_uri()}?mode=ro", uri=True)
    try:
        if origin.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            raise MigrationRefused("the source file is damaged")
        expected = _row_counts(origin)
        if "proposals" not in expected:
            raise MigrationRefused("the source is not a Gaston family database")
        target.parent.mkdir(parents=True, exist_ok=True)
        copy = sqlite3.connect(target)
        try:
            if any(_row_counts(copy).values()):
                raise MigrationRefused("the target already holds data")
            origin.backup(copy)
            copied = _row_counts(copy)
            if copied != expected:
                raise RuntimeError("the copy differs from the source: do not use it")
            parent_ids = _parent_ids(copy)
        finally:
            copy.close()
    finally:
        origin.close()
    # A relay already running opened its stores on the empty file: give the copy the tables this version adds.
    for store in STORES:
        store(target)
    return MigrationReport(rows=expected, parent_ids=parent_ids)


def _row_counts(connection: sqlite3.Connection) -> dict[str, int]:
    names = [row[0] for row in connection.execute(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name")]
    return {name: connection.execute(f'SELECT COUNT(*) FROM "{name}"').fetchone()[0] for name in names}


def _parent_ids(connection: sqlite3.Connection) -> list[str]:
    rows = connection.execute("SELECT owner_parent_id FROM proposals UNION SELECT confirmed_by FROM confirmations")
    return sorted(row[0] for row in rows)


def main(arguments: list[str]) -> int:
    if len(arguments) != 1:
        print(__doc__)
        return 2
    try:
        report = migrate(Path(arguments[0]), Path(database_path()))
    except MigrationRefused as error:
        print(f"Refused, nothing was written: {error}")
        return 1
    for table, count in report.rows.items():
        print(f"{table}: {count}")
    print("Parent ids:", ", ".join(report.parent_ids) or "none")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
