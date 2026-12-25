"""A parent's own gesture applies at once and can be undone (SPEC-gaston-hermes §6)."""
from datetime import UTC, datetime, timedelta

import pytest
from family_app import app
from fastapi.testclient import TestClient
from gaston.api import today as today_api
from gaston.domain.principals import ParentPrincipal
from gaston.domain.recipe_book import RecipeBookEntry
from gaston.security.dependencies import require_parent
from gaston.services.gestures import gesture_store
from gaston.services.lazy import database_path
from gaston.services.proposals import SQLiteProposalStore
from gaston.services.recipe_book import SQLiteRecipeBookStore
from test_meal_regeneration import _freeze_at_week_start, _weekly_plan
from test_menu_book_swaps import _entry_payload

G = "/api/gaston"
SLOT = {"date": "2026-09-03", "meal_type": "dîner"}


def _add(client, **fields) -> dict:
    body = {"label": "lait", "location": "frigo", "status": "confirmed", "quantity_text": "2 L", **fields}
    response = client.post(f"{G}/inventory", json=body)
    assert response.status_code == 201
    return response.json()


def _stock(client) -> list[dict]:
    return client.get(f"{G}/inventory").json()["items"]


def _undo(client, change_id: str) -> int:
    return client.post(f"{G}/undo/{change_id}").status_code


def test_undoing_an_added_stock_item_removes_it_once(parent_client) -> None:
    change_id = _add(parent_client)["change_id"]

    assert _undo(parent_client, change_id) == 200
    assert _stock(parent_client) == []
    assert _undo(parent_client, change_id) == 409


def test_undoing_a_restated_item_brings_back_the_previous_row_exactly(parent_client) -> None:
    _add(parent_client)
    before = _stock(parent_client)
    change_id = _add(parent_client, status="out", quantity_text=None)["change_id"]
    assert _stock(parent_client) != before

    assert _undo(parent_client, change_id) == 200
    assert _stock(parent_client) == before


def test_undoing_an_edit_and_a_deletion(parent_client) -> None:
    item_id = _add(parent_client)["item_id"]
    before = _stock(parent_client)
    edited = parent_client.patch(f"{G}/inventory/{item_id}", json={"status": "low", "label": "lait entier"}).json()

    assert _undo(parent_client, edited["change_id"]) == 200
    assert _stock(parent_client) == before

    deleted = parent_client.delete(f"{G}/inventory/{item_id}")
    assert deleted.status_code == 200 and set(deleted.json()) == {"change_id"}
    assert _stock(parent_client) == []
    assert _undo(parent_client, deleted.json()["change_id"]) == 200
    assert _stock(parent_client) == before


def test_an_undo_never_overwrites_a_later_change(parent_client) -> None:
    first = _add(parent_client)
    parent_client.patch(f"{G}/inventory/{first['item_id']}", json={"status": "low"})
    after = _stock(parent_client)

    assert _undo(parent_client, first["change_id"]) == 409
    assert _stock(parent_client) == after


def test_a_deleted_item_stated_again_since_is_not_duplicated_by_undo(parent_client) -> None:
    item_id = _add(parent_client)["item_id"]
    deleted = parent_client.delete(f"{G}/inventory/{item_id}").json()["change_id"]
    _add(parent_client, status="low")
    after = _stock(parent_client)

    assert _undo(parent_client, deleted) == 409
    assert _stock(parent_client) == after


def test_only_the_parent_who_acted_can_undo(parent_client) -> None:
    change_id = _add(parent_client)["change_id"]
    app.dependency_overrides[require_parent] = lambda: ParentPrincipal("other-parent")

    assert _undo(TestClient(app), change_id) == 404
    assert _undo(parent_client, "unknown") == 404
    assert len(_stock(parent_client)) == 1


def test_undoing_a_shopping_add_spares_a_checked_item(parent_client) -> None:
    first = parent_client.post(f"{G}/shopping-lists/active/items", json={"label": "pain"}).json()
    second = parent_client.post(f"{G}/shopping-lists/active/items", json={"label": "beurre"}).json()
    bread = first["items"][0]["item_id"]
    parent_client.patch(f"{G}/shopping-lists/{first['list_id']}/items/{bread}", json={"checked": True})

    assert _undo(parent_client, first["change_id"]) == 409
    assert _undo(parent_client, second["change_id"]) == 200
    assert [item["label"] for item in parent_client.get(f"{G}/shopping-lists/active").json()["items"]] == ["pain"]


def test_a_finished_list_is_not_rewritten_by_an_undo(parent_client) -> None:
    added = parent_client.post(f"{G}/shopping-lists/active/items", json={"label": "pain"}).json()
    item_id = added["items"][0]["item_id"]
    parent_client.patch(f"{G}/shopping-lists/{added['list_id']}/items/{item_id}", json={"checked": True})
    assert parent_client.post(f"{G}/shopping-lists/{added['list_id']}/complete").status_code == 200

    assert _undo(parent_client, added["change_id"]) == 409


def test_a_replayed_offline_add_names_the_same_change(parent_client) -> None:
    def add() -> dict:
        return parent_client.post(f"{G}/shopping-lists/active/items", json={"label": "pain"},
                                  headers={"Idempotency-Key": "k-1"}).json()

    first, replay = add(), add()

    assert replay["change_id"] == first["change_id"] and len(replay["items"]) == 1
    assert _undo(parent_client, first["change_id"]) == 200


@pytest.fixture
def week(monkeypatch) -> None:
    """A confirmed week and one book recipe, in the family file every store shares."""
    _freeze_at_week_start(monkeypatch)
    proposals = SQLiteProposalStore(database_path())
    proposals.save(_weekly_plan())
    proposals.confirm_by("week-plan", confirmed_by="test-parent")
    SQLiteRecipeBookStore(database_path()).save(RecipeBookEntry.model_validate(_entry_payload()))


def _meal(client) -> str:
    meals = client.get(f"{G}/today").json()["week_meals"]
    return next(m["recipe_name"] for m in meals if (m["date"], m["meal_type"]) == (SLOT["date"], SLOT["meal_type"]))


def test_a_book_recipe_is_on_the_menu_at_once_and_undo_restores_the_meal(parent_client, week) -> None:
    planned = _meal(parent_client)

    swapped = parent_client.post(f"{G}/menu/book-swaps", json={**SLOT, "recipe_id": "book-1"})

    assert swapped.status_code == 201
    assert swapped.json()["status"] == "confirmed" and swapped.json()["durable_change_applied"] is True
    assert swapped.json()["details"]["shopping_added"] == ["poulet"]
    assert _meal(parent_client) == "Poulet rôti aux légumes"
    assert parent_client.get(f"{G}/proposals").json() == []

    assert _undo(parent_client, swapped.json()["change_id"]) == 200
    assert _meal(parent_client) == planned
    assert parent_client.get(f"{G}/proposals").json() == [], "an undone gesture must not come back as a proposal"
    assert parent_client.get(f"{G}/shopping-lists/active").json()["items"] == []


def test_undoing_a_book_swap_keeps_what_was_already_bought(parent_client, week) -> None:
    change_id = parent_client.post(f"{G}/menu/book-swaps", json={**SLOT, "recipe_id": "book-1"}).json()["change_id"]
    active = parent_client.get(f"{G}/shopping-lists/active").json()
    item_id = active["items"][0]["item_id"]
    parent_client.patch(f"{G}/shopping-lists/{active['list_id']}/items/{item_id}", json={"checked": True})

    assert _undo(parent_client, change_id) == 200
    assert _meal(parent_client) != "Poulet rôti aux légumes"
    assert [i["checked"] for i in parent_client.get(f"{G}/shopping-lists/active").json()["items"]] == [True]


def test_an_undo_moves_the_revision_the_other_phone_watches(parent_client) -> None:
    change_id = _add(parent_client)["change_id"]
    before = parent_client.get(f"{G}/family-state").json()["domains"]["inventory"]["revision"]

    _undo(parent_client, change_id)

    assert parent_client.get(f"{G}/family-state").json()["domains"]["inventory"]["revision"] == before + 1


def test_the_log_is_purged_after_ninety_days(parent_client) -> None:
    change_id = _add(parent_client)["change_id"]

    assert gesture_store.purge(now=datetime.now(UTC) + timedelta(days=89)) == 0
    assert gesture_store.purge(now=datetime.now(UTC) + timedelta(days=91)) == 1
    assert _undo(parent_client, change_id) == 404
    assert today_api.menu_for_family()  # the family's data itself is untouched
    assert len(_stock(parent_client)) == 1
