from datetime import UTC, datetime
from uuid import uuid4

import pytest
from gaston.domain.intents import Proposal
from gaston.domain.inventory import StockObservation
from gaston.services.inventory import SQLiteInventoryStore
from gaston.services.proposals import proposal_store
from gaston.services.shopping_lists import SQLiteShoppingListStore


@pytest.fixture
def stores(monkeypatch, tmp_path):
    from gaston.api import proposals as proposals_api
    from gaston.api import shopping_lists as shopping_api

    shopping = SQLiteShoppingListStore(tmp_path / "state.db")
    inventory = SQLiteInventoryStore(tmp_path / "state.db")
    monkeypatch.setattr(proposals_api, "shopping_list_store", shopping)
    monkeypatch.setattr(shopping_api, "shopping_list_store", shopping)
    monkeypatch.setattr(proposals_api, "inventory_store", inventory)
    monkeypatch.setattr(proposals_api, "_apply_durable_effect", lambda *_a, **_k: True)
    return shopping, inventory


def _hold(inventory: SQLiteInventoryStore, label: str, status: str = "confirmed") -> None:
    inventory.record(
        StockObservation(canonical_name=label, location="frigo", status=status, confidence=1.0, source="parent_report"),
        owner_parent_id="test-parent",
        observed_at=datetime(2026, 10, 3, 8, 0, tzinfo=UTC),
    )


def _recipe_proposal(*ingredients: tuple[str, str, str]) -> str:
    proposal_id = f"recipe-{uuid4()}"
    proposal_store.save(
        Proposal(
            proposal_id=proposal_id,
            status="pending_confirmation",
            effect="Ajouter au menu familial",
            durable_change_applied=False,
            owner_parent_id="test-parent",
            details={
                "recipe": {
                    "name": "Poulet rôti",
                    "ingredients": [{"name": n, "quantity": q, "unit": u} for n, q, u in ingredients],
                },
                "menu_slot": {},
            },
        )
    )
    return proposal_id


def test_confirming_a_recipe_adds_only_the_missing_ingredients_to_the_list(parent_client, stores) -> None:
    shopping, inventory = stores
    _hold(inventory, "poulet")
    proposal_id = _recipe_proposal(("poulet", "800", "g"), ("carottes", "1", "kg"))

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert confirmed.status_code == 200
    items = shopping.get_active().items
    assert [(item.label, item.quantity_text, item.reason, item.checked) for item in items] == [
        ("carottes", "1 kg", "Pour : Poulet rôti", False)
    ]
    assert confirmed.json()["details"]["shopping_added"] == ["carottes"]


def test_an_ingredient_already_waiting_on_the_list_is_not_added_twice(parent_client, stores) -> None:
    shopping, _inventory = stores
    shopping.add_direct_item(actor_parent_id="test-parent", label="Carottes")
    proposal_id = _recipe_proposal(("carottes", "1", "kg"), ("oignons", "2", ""))

    parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert [item.label for item in shopping.get_active().items] == ["Carottes", "oignons"]


def test_a_checked_off_item_is_bought_again_when_a_new_recipe_needs_it(parent_client, stores) -> None:
    shopping, _inventory = stores
    done = shopping.add_direct_item(actor_parent_id="test-parent", label="carottes")
    shopping.set_item_checked(done.list_id, item_id=done.items[0].item_id, checked=True)
    proposal_id = _recipe_proposal(("carottes", "1", "kg"))

    parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert [(item.label, item.checked) for item in shopping.get_active().items] == [("carottes", True), ("carottes", False)]


def test_a_recipe_fully_covered_by_the_stock_leaves_the_list_alone(parent_client, stores) -> None:
    shopping, inventory = stores
    _hold(inventory, "poulet")
    proposal_id = _recipe_proposal(("poulet", "800", "g"))

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert confirmed.status_code == 200
    assert shopping.get_active() is None
    assert "shopping_added" not in confirmed.json()["details"]


def test_nothing_is_added_when_the_menu_write_did_not_happen(parent_client, stores, monkeypatch) -> None:
    from gaston.api import proposals as proposals_api

    shopping, _inventory = stores
    monkeypatch.setattr(proposals_api, "_apply_durable_effect", lambda *_a, **_k: False)
    proposal_id = _recipe_proposal(("carottes", "1", "kg"))

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert confirmed.json()["durable_change_applied"] is False
    assert shopping.get_active() is None


def test_a_recipe_without_ingredients_still_confirms(parent_client, stores) -> None:
    shopping, _inventory = stores
    proposal_id = f"recipe-{uuid4()}"
    proposal_store.save(
        Proposal(
            proposal_id=proposal_id, status="pending_confirmation", effect="Ajouter au menu familial",
            durable_change_applied=False, owner_parent_id="test-parent", details={"recipe": {}, "menu_slot": {}},
        )
    )

    assert parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm").status_code == 200
    assert shopping.get_active() is None



def test_a_rejection_cannot_slip_in_while_a_confirmation_applies_its_effect(parent_client, stores, monkeypatch) -> None:
    import threading

    from gaston.api import proposals as proposals_api

    entered, release = threading.Event(), threading.Event()

    def slow_effect(*_args, **_kwargs) -> bool:
        entered.set()
        release.wait(5)
        return True

    monkeypatch.setattr(proposals_api, "_apply_durable_effect", slow_effect)
    proposal_id = _recipe_proposal(("carottes", "1", "kg"))
    results: dict[str, int] = {}

    confirm = threading.Thread(target=lambda: results.__setitem__("confirm", parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm").status_code))
    confirm.start()
    assert entered.wait(5)
    reject = threading.Thread(target=lambda: results.__setitem__("reject", parent_client.post(f"/api/gaston/proposals/{proposal_id}/reject").status_code))
    reject.start()
    reject.join(0.3)
    assert "reject" not in results, "the rejection must wait for the confirmation in flight"
    release.set()
    confirm.join(5)
    reject.join(5)

    # The effect was applied, so the proposal must end up confirmed - never both applied and rejected.
    assert results == {"confirm": 200, "reject": 409}
