import json
import logging
import sqlite3
from datetime import UTC, datetime
from pathlib import Path

from pydantic import ValidationError

from gaston.domain.recipe_book import RecipeBookEntry
from gaston.services.gestures import ensure_schema, log_change, row_of

logger = logging.getLogger("gaston")


class RecipeBookConflict(Exception):
    """Raised by `update` when the caller's `expected_revision` no longer matches
    what is stored — someone else (the other parent) saved a change in between."""

    def __init__(self, current: RecipeBookEntry) -> None:
        super().__init__(f"recipe {current.recipe_id} is at revision {current.revision}, not the expected one")
        self.current = current


class SQLiteRecipeBookStore:
    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        self._initialize()

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self._database_path)
        connection.row_factory = sqlite3.Row
        return connection

    def _initialize(self) -> None:
        with self._connect() as connection:
            ensure_schema(connection)
            connection.executescript(
                """
                CREATE TABLE IF NOT EXISTS recipe_book (
                    recipe_id TEXT PRIMARY KEY,
                    name TEXT NOT NULL,
                    entry_json TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS recipe_book_categories (
                    recipe_id TEXT NOT NULL,
                    category TEXT NOT NULL,
                    FOREIGN KEY (recipe_id) REFERENCES recipe_book(recipe_id)
                );
                """
            )
            self._migrate_away_from_single_category_column(connection)

    @staticmethod
    def _migrate_away_from_single_category_column(connection: sqlite3.Connection) -> None:
        """`CREATE TABLE IF NOT EXISTS` above is a no-op on a `recipe_book` table that
        already existed before multi-category support (a NOT NULL `category` column
        directly on the table, no join table) — nothing ever dropped that column, so
        every `save()` since then omitted it and raised `sqlite3.IntegrityError:
        NOT NULL constraint failed: recipe_book.category` on every *new* recipe.
        Reads/updates of already-existing rows were unaffected, which is why this
        went unnoticed until a parent tried to add a brand new one.

        Idempotent: a database already migrated (or created fresh) has no `category`
        column, so this is a no-op on every subsequent restart.
        """
        columns = {row[1] for row in connection.execute("PRAGMA table_info(recipe_book)").fetchall()}
        if "category" not in columns:
            return

        legacy_rows = connection.execute("SELECT recipe_id, name, category, entry_json FROM recipe_book").fetchall()
        connection.execute("ALTER TABLE recipe_book RENAME TO recipe_book_pre_multi_category")
        connection.execute(
            "CREATE TABLE recipe_book (recipe_id TEXT PRIMARY KEY, name TEXT NOT NULL, entry_json TEXT NOT NULL)"
        )
        for recipe_id, name, category, entry_json in legacy_rows:
            healed_json = json.loads(entry_json)
            healed_json.setdefault("categories", [category])
            connection.execute(
                "INSERT INTO recipe_book (recipe_id, name, entry_json) VALUES (?, ?, ?)",
                (recipe_id, name, json.dumps(healed_json)),
            )
            connection.execute(
                "INSERT INTO recipe_book_categories (recipe_id, category) VALUES (?, ?)",
                (recipe_id, category),
            )
        connection.execute("DROP TABLE recipe_book_pre_multi_category")
        logger.warning(
            "event=recipe_book_migrated_legacy_category_column healed_recipe_count=%d",
            len(legacy_rows),
        )

    def save(self, entry: RecipeBookEntry) -> RecipeBookEntry:
        stamped = entry.model_copy(update={"revision": 1, "updated_at": datetime.now(UTC).isoformat()})
        with self._connect() as connection:
            connection.execute(
                "INSERT INTO recipe_book (recipe_id, name, entry_json) VALUES (?, ?, ?)",
                (stamped.recipe_id, stamped.name, stamped.model_dump_json()),
            )
            self._replace_categories(connection, stamped)
        return stamped

    def get(self, recipe_id: str) -> RecipeBookEntry | None:
        with self._connect() as connection:
            row = connection.execute(
                "SELECT recipe_id, entry_json FROM recipe_book WHERE recipe_id = ?", (recipe_id,)
            ).fetchone()
        return self._entry_from_row(row)

    def list(self, *, category: str | None = None) -> list[RecipeBookEntry]:
        with self._connect() as connection:
            if category is None:
                rows = connection.execute(
                    "SELECT recipe_id, entry_json FROM recipe_book ORDER BY name ASC"
                ).fetchall()
            else:
                rows = connection.execute(
                    """
                    SELECT DISTINCT rb.recipe_id, rb.entry_json
                    FROM recipe_book AS rb
                    JOIN recipe_book_categories AS c ON c.recipe_id = rb.recipe_id
                    WHERE c.category = ?
                    ORDER BY rb.name ASC
                    """,
                    (category,),
                ).fetchall()
        return [entry for row in rows if (entry := self._entry_from_row(row)) is not None]

    def update(
        self, recipe_id: str, entry: RecipeBookEntry, *, expected_revision: int | None = None
    ) -> RecipeBookEntry | None:
        """Full replacement, keyed by the URL's recipe_id — the body's own id is
        ignored. `BEGIN IMMEDIATE` takes the write lock before the read, so the
        read-check-write around `expected_revision` cannot race a concurrent
        writer: a second connection blocks (then retries or fails on SQLite's own
        busy timeout) rather than silently interleaving with this transaction.

        Raises `RecipeBookConflict` if `expected_revision` is given and no longer
        matches what is stored. Returns `None` if the recipe does not exist.
        """
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            row = connection.execute(
                "SELECT entry_json FROM recipe_book WHERE recipe_id = ?", (recipe_id,)
            ).fetchone()
            current = self._entry_from_row(row)
            if current is None:
                return None
            if expected_revision is not None and current.revision != expected_revision:
                raise RecipeBookConflict(current)
            replaced = entry.model_copy(
                update={
                    "recipe_id": recipe_id,
                    "revision": current.revision + 1,
                    "updated_at": datetime.now(UTC).isoformat(),
                }
            )
            connection.execute(
                "UPDATE recipe_book SET name = ?, entry_json = ? WHERE recipe_id = ?",
                (replaced.name, replaced.model_dump_json(), recipe_id),
            )
            self._replace_categories(connection, replaced)
        return replaced

    def delete(self, recipe_id: str, *, parent_id: str = "", change_id: str | None = None) -> bool:
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            before = row_of(connection, "recipe_book", recipe_id)
            if before is not None and change_id is not None:
                log_change(connection, change_id=change_id, parent_id=parent_id, table="recipe_book", before=before, after=None)
            connection.execute("DELETE FROM recipe_book_categories WHERE recipe_id = ?", (recipe_id,))
            cursor = connection.execute("DELETE FROM recipe_book WHERE recipe_id = ?", (recipe_id,))
        return cursor.rowcount > 0

    @staticmethod
    def _replace_categories(connection: sqlite3.Connection, entry: RecipeBookEntry) -> None:
        connection.execute("DELETE FROM recipe_book_categories WHERE recipe_id = ?", (entry.recipe_id,))
        connection.executemany(
            "INSERT INTO recipe_book_categories (recipe_id, category) VALUES (?, ?)",
            [(entry.recipe_id, category) for category in entry.categories],
        )

    @staticmethod
    def _entry_from_row(row: sqlite3.Row | None) -> RecipeBookEntry | None:
        """`None` both when there is no row and when a stored row can no longer be
        read against the current schema — e.g. a recipe saved before `categories`
        existed on `RecipeBookEntry`. Skipping it here is what keeps one such
        legacy row from taking down every other recipe in `list()`; the failure is
        logged with the recipe id only, never its content."""
        if row is None:
            return None
        try:
            return RecipeBookEntry.model_validate_json(row["entry_json"])
        except ValidationError:
            logger.warning("event=recipe_book_unreadable_entry recipe_id=%s", row["recipe_id"])
            return None
