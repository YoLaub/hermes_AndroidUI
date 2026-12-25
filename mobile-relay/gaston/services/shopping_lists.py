import sqlite3
from pathlib import Path
from uuid import uuid4

from gaston.domain.shopping import ShoppingList, ShoppingListItem, ShoppingListProposal
from gaston.domain.shopping_aisles import aisle_of, home_location
from gaston.domain.shopping_gap import label_words
from gaston.services.gestures import ensure_schema, log_change, row_of
from gaston.services.inventory import SQLiteInventoryStore, put_at_home


class NothingChecked(ValueError):
    """Closing would move nothing."""


class SQLiteShoppingListStore:
    """The family's dynamic shopping list. There is one active list at a time, shared by
    the two parents; `owner_parent_id` is kept only as "list created by"."""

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
                CREATE TABLE IF NOT EXISTS shopping_lists (
                    list_id TEXT PRIMARY KEY,
                    owner_parent_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    status TEXT NOT NULL CHECK(status IN ('active', 'completed')),
                    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    completed_at TEXT
                );
                DROP INDEX IF EXISTS one_active_shopping_list_per_parent;
                CREATE UNIQUE INDEX IF NOT EXISTS one_active_shopping_list_per_family
                    ON shopping_lists(status) WHERE status = 'active';
                CREATE TABLE IF NOT EXISTS shopping_list_items (
                    item_id TEXT PRIMARY KEY,
                    list_id TEXT NOT NULL,
                    label TEXT NOT NULL,
                    quantity_text TEXT,
                    category TEXT,
                    reason TEXT,
                    checked INTEGER NOT NULL DEFAULT 0 CHECK(checked IN (0, 1)),
                    position INTEGER NOT NULL,
                    FOREIGN KEY (list_id) REFERENCES shopping_lists(list_id)
                );
                CREATE TABLE IF NOT EXISTS shopping_list_applied_proposals (
                    proposal_id TEXT PRIMARY KEY,
                    list_id TEXT NOT NULL,
                    FOREIGN KEY (list_id) REFERENCES shopping_lists(list_id)
                );
                """
            )

    def create_from_proposal(
        self,
        *,
        actor_parent_id: str,
        proposal: ShoppingListProposal,
        proposal_id: str | None = None,
        change_id: str | None = None,
    ) -> ShoppingList:
        """[change_id]: the parent's own gesture these items came with (a book recipe put on the menu)."""
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            if proposal_id is not None:
                applied = connection.execute(
                    "SELECT list_id FROM shopping_list_applied_proposals WHERE proposal_id = ?",
                    (proposal_id,),
                ).fetchone()
                if applied is not None:
                    list_id = applied["list_id"]
                else:
                    list_id = self._active_list_id_or_create(connection, actor_parent_id=actor_parent_id, title=proposal.title)
                    item_ids = self._append_items(
                        connection,
                        list_id=list_id,
                        items=[(item.label, item.quantity_text, item.category, item.reason) for item in proposal.items],
                    )
                    if change_id is not None:
                        self._log_added(connection, item_ids, change_id=change_id, parent_id=actor_parent_id, optional=True)
                    connection.execute(
                        "INSERT INTO shopping_list_applied_proposals (proposal_id, list_id) VALUES (?, ?)",
                        (proposal_id, list_id),
                    )
            else:
                list_id = self._active_list_id_or_create(connection, actor_parent_id=actor_parent_id, title=proposal.title)
                self._append_items(
                    connection,
                    list_id=list_id,
                    items=[(item.label, item.quantity_text, item.category, item.reason) for item in proposal.items],
                )
        result = self.get(list_id)
        if result is None:
            raise RuntimeError("created shopping list cannot be read")
        return result

    def add_direct_item(
        self, *, actor_parent_id: str, label: str, quantity_text: str | None = None, change_id: str | None = None,
        optional: bool = False,
    ) -> ShoppingList:
        """[optional]: the add only came along with the gesture, whose undo leaves the item if it was checked since."""
        canonical_label = label.strip()
        if not canonical_label:
            raise ValueError("shopping list item label must not be blank")
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            list_id = self._active_list_id_or_create(connection, actor_parent_id=actor_parent_id, title="Liste de courses")
            item_ids = self._append_items(connection, list_id=list_id, items=[(canonical_label, quantity_text, None, None)])
            if change_id is not None:
                self._log_added(connection, item_ids, change_id=change_id, parent_id=actor_parent_id, optional=optional)
        result = self.get(list_id)
        if result is None:
            raise RuntimeError("created shopping list cannot be read")
        return result

    @staticmethod
    def _active_list_id_or_create(connection: sqlite3.Connection, *, actor_parent_id: str, title: str) -> str:
        row = connection.execute(
            "SELECT list_id FROM shopping_lists WHERE status = 'active'"
        ).fetchone()
        if row is not None:
            return row["list_id"]
        list_id = str(uuid4())
        connection.execute(
            "INSERT INTO shopping_lists (list_id, owner_parent_id, title, status) VALUES (?, ?, ?, 'active')",
            (list_id, actor_parent_id, title),
        )
        return list_id

    @staticmethod
    def _append_items(
        connection: sqlite3.Connection,
        *,
        list_id: str,
        items: list[tuple[str, str | None, str | None, str | None]],
    ) -> list[str]:
        item_ids = [str(uuid4()) for _ in items]
        position = connection.execute(
            "SELECT COALESCE(MAX(position), -1) + 1 FROM shopping_list_items WHERE list_id = ?",
            (list_id,),
        ).fetchone()[0]
        for item_id, (label, quantity_text, category, reason) in zip(item_ids, items, strict=True):
            connection.execute(
                """INSERT INTO shopping_list_items
                (item_id, list_id, label, quantity_text, category, reason, checked, position)
                VALUES (?, ?, ?, ?, ?, ?, 0, ?)""",
                (item_id, list_id, label, quantity_text, category, reason, position),
            )
            position += 1
        return item_ids

    @staticmethod
    def _log_added(
        connection: sqlite3.Connection, item_ids: list[str], *, change_id: str, parent_id: str, optional: bool = False
    ) -> None:
        for item_id in item_ids:
            log_change(connection, change_id=change_id, parent_id=parent_id, table="shopping_list_items",
                       before=None, after=row_of(connection, "shopping_list_items", item_id), optional=optional)

    def get_active(self) -> ShoppingList | None:
        with self._connect() as connection:
            row = connection.execute(
                "SELECT list_id FROM shopping_lists WHERE status = 'active'"
            ).fetchone()
        return self.get(row["list_id"]) if row else None

    def get(self, list_id: str) -> ShoppingList | None:
        with self._connect() as connection:
            row = connection.execute(
                "SELECT list_id, title, status FROM shopping_lists WHERE list_id = ?",
                (list_id,),
            ).fetchone()
            if row is None:
                return None
            item_rows = connection.execute(
                """SELECT item_id, label, quantity_text, category, reason, checked
                FROM shopping_list_items WHERE list_id = ? ORDER BY position ASC""",
                (list_id,),
            ).fetchall()
        return ShoppingList(
            list_id=row["list_id"], title=row["title"], status=row["status"],
            items=[ShoppingListItem(
                item_id=item["item_id"], label=item["label"], quantity_text=item["quantity_text"],
                category=item["category"], reason=item["reason"],
                aisle=aisle_of(item["label"], item["category"]), checked=bool(item["checked"]),
            ) for item in item_rows],
        )

    def set_item_checked(self, list_id: str, *, item_id: str, checked: bool) -> ShoppingList | None:
        with self._connect() as connection:
            updated = connection.execute(
                """UPDATE shopping_list_items SET checked = ? WHERE item_id = ? AND list_id = ?
                AND EXISTS (SELECT 1 FROM shopping_lists WHERE list_id = ? AND status = 'active')""",
                (int(checked), item_id, list_id, list_id),
            ).rowcount
        return self.get(list_id) if updated else None

    def close(self, list_id: str, *, parent_id: str, change_id: str) -> tuple[ShoppingList, list[str]] | None:
        """Put the checked items at home and take them off the list, which stays active with the others.

        The checked ones move to a finished list of their own: the active list keeps its id, so what the other parent
        adds or checks meanwhile still lands on it. Raises [NothingChecked] when there is nothing to put away.
        """
        SQLiteInventoryStore(self._database_path)  # same file: its table must exist before the transaction
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            current = connection.execute(
                "SELECT * FROM shopping_lists WHERE list_id = ? AND status = 'active'", (list_id,)
            ).fetchone()
            if current is None:
                return None
            bought = [dict(row) for row in connection.execute(
                "SELECT * FROM shopping_list_items WHERE list_id = ? AND checked = 1 ORDER BY position", (list_id,))]
            if not bought:
                raise NothingChecked(list_id)
            finished_id = str(uuid4())
            connection.execute(
                """INSERT INTO shopping_lists (list_id, owner_parent_id, title, status, completed_at)
                VALUES (?, ?, ?, 'completed', CURRENT_TIMESTAMP)""", (finished_id, parent_id, current["title"]))
            log_change(connection, change_id=change_id, parent_id=parent_id, table="shopping_lists",
                       before=None, after=row_of(connection, "shopping_lists", finished_id))
            restocked = []
            for item in bought:
                connection.execute("UPDATE shopping_list_items SET list_id = ? WHERE item_id = ?", (finished_id, item["item_id"]))
                log_change(connection, change_id=change_id, parent_id=parent_id, table="shopping_list_items",
                           before=item, after=row_of(connection, "shopping_list_items", item["item_id"]))
                if put_at_home(connection, label=item["label"], quantity_text=item["quantity_text"],
                               location=home_location(item["label"], item["category"]), parent_id=parent_id, change_id=change_id):
                    restocked.append(item["label"])
        return self.get(list_id), restocked

    def known_items(self, *, limit: int = 200) -> list[tuple[str, str | None, str | None]]:
        """Every item ever listed, the most often listed first, with its latest wording, quantity and category."""
        with self._connect() as connection:
            rows = connection.execute(
                "SELECT label, quantity_text, category FROM shopping_list_items ORDER BY rowid DESC").fetchall()
        latest: dict[frozenset[str], tuple[str, str | None, str | None]] = {}
        times: dict[frozenset[str], int] = {}
        for row in rows:
            words = label_words(row["label"])
            latest.setdefault(words, tuple(row))
            times[words] = times.get(words, 0) + 1
        return [latest[words] for words in sorted(latest, key=lambda words: -times[words])[:limit]]
