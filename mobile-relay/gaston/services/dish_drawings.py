"""One drawing per dish of a confirmed menu or of the family's book, made in the background (SPEC-gaston-hermes §7).

There is no queue: what lacks a drawing is read from the menu and the book, so nothing can be forgotten or left behind.
"""
import logging
import sqlite3
from collections.abc import Iterator
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Protocol

from gaston.domain.dish_drawing import DrawingRejected, clean_drawing, drawing_id
from gaston.services.family_state import family_state_store
from gaston.services.lazy import LazyStore

MAX_TRIES = 3
RETRY_AFTER = timedelta(hours=1)
logger = logging.getLogger("gaston.drawings")


class DishArtist(Protocol):
    def draw_dish(self, name: str, ingredients: list[str]) -> str: ...


class SQLiteDishDrawingStore:
    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        with self._connect() as connection:
            connection.execute(
                """CREATE TABLE IF NOT EXISTS dish_drawings (
                    drawing_id TEXT PRIMARY KEY, svg TEXT, refused INTEGER NOT NULL DEFAULT 0, tried_at TEXT NOT NULL)"""
            )

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self._database_path)
        connection.row_factory = sqlite3.Row
        return connection

    def get(self, wanted: str) -> str | None:
        with self._connect() as connection:
            row = connection.execute("SELECT svg FROM dish_drawings WHERE drawing_id = ?", (wanted,)).fetchone()
        return row["svg"] if row else None

    def ready(self) -> set[str]:
        with self._connect() as connection:
            return {row[0] for row in connection.execute("SELECT drawing_id FROM dish_drawings WHERE svg IS NOT NULL")}

    def not_now(self, now: datetime) -> set[str]:
        """Drawn, given up, or tried too recently."""
        with self._connect() as connection:
            return {row[0] for row in connection.execute(
                "SELECT drawing_id FROM dish_drawings WHERE svg IS NOT NULL OR refused >= ? OR tried_at > ?",
                (MAX_TRIES, (now - RETRY_AFTER).isoformat()))}

    def tried(self, wanted: str, *, now: datetime, svg: str | None = None, refused: bool = False) -> None:
        with self._connect() as connection:
            connection.execute(
                """INSERT INTO dish_drawings (drawing_id, svg, refused, tried_at) VALUES (?, ?, ?, ?)
                ON CONFLICT (drawing_id) DO UPDATE SET svg = excluded.svg, refused = refused + excluded.refused,
                    tried_at = excluded.tried_at""",
                (wanted, svg, int(refused), now.astimezone(UTC).isoformat()),
            )


dish_drawing_store = LazyStore(SQLiteDishDrawingStore)


def _dishes() -> Iterator[tuple[str, list[str]]]:
    """The menu first, in the order it will be eaten, then the book."""
    from gaston.api.recipe_book import recipe_book_store
    from gaston.api.today import menu_for_family

    for meal in menu_for_family()[0].week_meals:
        yield meal.recipe_name, [i.name for i in meal.technical_sheet.ingredients] if meal.technical_sheet else []
    for entry in recipe_book_store.list():
        yield entry.name, [i.name for i in entry.ingredients]


def draw_next_dish(artist: DishArtist, *, now: datetime | None = None) -> bool:
    """Ask for one missing drawing; False when none is due."""
    now = now or datetime.now(UTC)
    skipped = dish_drawing_store.not_now(now)
    dish = next(((name, ingredients) for name, ingredients in _dishes() if drawing_id(name) not in skipped), None)
    if dish is None:
        return False
    wanted = drawing_id(dish[0])
    try:
        svg = clean_drawing(artist.draw_dish(*dish))
    except DrawingRejected as error:
        logger.warning("event=dish_drawing_refused drawing_id=%s reason=%s", wanted, error)
        dish_drawing_store.tried(wanted, now=now, refused=True)
        return True
    except (RuntimeError, OSError) as error:  # Gaston is unreachable: not this dish's fault
        logger.warning("event=dish_drawing_failed drawing_id=%s cause=%s", wanted, type(error).__name__)
        dish_drawing_store.tried(wanted, now=now)
        return True
    dish_drawing_store.tried(wanted, now=now, svg=svg)
    for domain in ("menu", "recipe_book"):
        family_state_store.bump(domain)
    return True
