"""Gaston's one unasked proposal: put on the shopping list what runs low (SPEC-gaston-hermes §7).

Computed from the stock, no model call. It is a pending proposal like any other, without a push: nothing is urgent.
"""
import sqlite3
from datetime import UTC, datetime, timedelta
from pathlib import Path
from uuid import uuid4

from gaston.api.proposals import inventory_store, shopping_list_store
from gaston.domain.intents import GASTON_HIMSELF, Proposal
from gaston.domain.shopping import SHOPPING_PROPOSAL_CONTRACT_V1, ShoppingListItemDraft, ShoppingListProposal
from gaston.domain.shopping_gap import MAX_ITEMS, without_already_listed
from gaston.services.family_state import family_state_store
from gaston.services.lazy import LazyStore
from gaston.services.proposals import proposal_store

SETTLE = timedelta(minutes=10)


class SQLiteStockSuggestionStore:
    """What was already suggested. A stock item stated again later is a new fact, so it may be suggested again."""

    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        with self._connect() as connection:
            connection.execute("CREATE TABLE IF NOT EXISTS stock_suggestions "
                               "(item_id TEXT NOT NULL, observed_at TEXT NOT NULL, PRIMARY KEY (item_id, observed_at))")

    def _connect(self) -> sqlite3.Connection:
        return sqlite3.connect(self._database_path)

    def seen(self) -> set[tuple[str, str]]:
        with self._connect() as connection:
            return set(connection.execute("SELECT item_id, observed_at FROM stock_suggestions").fetchall())

    def remember(self, facts: list[tuple[str, str]]) -> None:
        with self._connect() as connection:
            connection.executemany("INSERT OR IGNORE INTO stock_suggestions VALUES (?, ?)", facts)


stock_suggestion_store = LazyStore(SQLiteStockSuggestionStore)


def suggest_low_stock(*, now: datetime | None = None) -> bool:
    """Propose what is out or running low and not listed yet; one such proposal waits at a time."""
    now = now or datetime.now(UTC)
    if any(proposal.owner_parent_id == GASTON_HIMSELF for proposal in proposal_store.list_pending()):
        return False
    seen = stock_suggestion_store.seen()
    rows = [row for row in inventory_store.list_active()
            if row.availability in {"out", "low"} and (row.item_id, row.observed_at.isoformat()) not in seen]
    if not rows or max(row.observed_at for row in rows) > now - SETTLE:
        return False
    active = shopping_list_store.get_active()
    waiting = [item.label for item in active.items if not item.checked] if active else []
    chosen = []
    for row in rows[:MAX_ITEMS]:
        why = "Manque au stock" if row.availability == "out" else "Stock faible"
        draft = ShoppingListItemDraft(label=row.canonical_name[:160], reason=f"{why} ({row.location})")
        if without_already_listed([draft], waiting):
            waiting.append(draft.label)
            chosen.append((row, draft))
    if not chosen:
        return False
    count = f"{len(chosen)} article{'s' if len(chosen) > 1 else ''}"
    proposal_store.save(Proposal(
        proposal_id=str(uuid4()), status="pending_confirmation", effect=f"Ajouter {count} aux courses",
        durable_change_applied=False, owner_parent_id=GASTON_HIMSELF,
        details=ShoppingListProposal(type="shopping_list", contract=SHOPPING_PROPOSAL_CONTRACT_V1, title="Liste de courses",
                                     items=[draft for _row, draft in chosen]).model_dump(exclude_none=True)))
    stock_suggestion_store.remember([(row.item_id, row.observed_at.isoformat()) for row, _draft in chosen])
    family_state_store.bump("proposals")
    return True
