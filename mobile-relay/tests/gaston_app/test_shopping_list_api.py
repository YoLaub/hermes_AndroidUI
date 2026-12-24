from uuid import uuid4

from gaston.domain.intents import Proposal
from gaston.services.proposals import proposal_store
from gaston.services.shopping_lists import SQLiteShoppingListStore


def shopping_details() -> dict[str, object]:
    return {
        "type": "shopping_list",
        "contract": "family.shopping-proposal/v1",
        "title": "Courses de la semaine",
        "items": [{"label": "tomates", "quantity_text": "6", "category": "Légumes", "reason": "repas prévus"}],
    }


def test_confirmed_shopping_proposal_creates_active_list_without_inventory(parent_client, monkeypatch, tmp_path) -> None:
    from gaston.api import proposals as proposals_api
    from gaston.api import shopping_lists as shopping_api

    store = SQLiteShoppingListStore(tmp_path / "state.db")
    applied_proposal_ids: list[str | None] = []
    original_create_from_proposal = store.create_from_proposal

    def create_from_proposal(*args, **kwargs):
        applied_proposal_ids.append(kwargs.get("proposal_id"))
        return original_create_from_proposal(*args, **kwargs)

    monkeypatch.setattr(store, "create_from_proposal", create_from_proposal)
    monkeypatch.setattr(proposals_api, "shopping_list_store", store)
    monkeypatch.setattr(shopping_api, "shopping_list_store", store)
    proposal_id = str(uuid4())
    proposal_store.save(Proposal(proposal_id=proposal_id, status="pending_confirmation", effect="Créer les courses", durable_change_applied=False, details=shopping_details(), owner_parent_id="test-parent"))

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")
    active = parent_client.get("/api/gaston/shopping-lists/active")

    assert confirmed.status_code == 200
    assert confirmed.json()["durable_change_applied"] is True
    assert active.status_code == 200
    assert active.json()["title"] == "Courses de la semaine"
    assert active.json()["items"][0]["checked"] is False
    assert applied_proposal_ids == [proposal_id]


def test_parent_can_add_a_direct_item_to_the_dynamic_active_shopping_list(parent_client, monkeypatch, tmp_path) -> None:
    from gaston.api import shopping_lists as shopping_api

    store = SQLiteShoppingListStore(tmp_path / "state.db")
    monkeypatch.setattr(shopping_api, "shopping_list_store", store)

    added = parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "  lait  "})
    invalid = parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "   "})

    assert added.status_code == 200
    assert added.json()["title"] == "Liste de courses"
    assert [(item["label"], item["checked"]) for item in added.json()["items"]] == [("lait", False)]
    assert invalid.status_code == 422


def test_parent_can_check_and_complete_active_shopping_list(parent_client, monkeypatch, tmp_path) -> None:
    from gaston.api import shopping_lists as shopping_api

    store = SQLiteShoppingListStore(tmp_path / "state.db")
    monkeypatch.setattr(shopping_api, "shopping_list_store", store)
    active = store.create_from_proposal(actor_parent_id="test-parent", proposal=__import__("gaston.domain.shopping", fromlist=["ShoppingListProposal"]).ShoppingListProposal.model_validate(shopping_details()))

    checked = parent_client.patch(f"/api/gaston/shopping-lists/{active.list_id}/items/{active.items[0].item_id}", json={"checked": True})
    completed = parent_client.post(f"/api/gaston/shopping-lists/{active.list_id}/complete")

    assert checked.status_code == 200
    assert checked.json()["items"][0]["checked"] is True
    assert completed.status_code == 200
    assert active.items[0].item_id not in [item["item_id"] for item in completed.json()["items"]]
    assert completed.json()["list_id"] == active.list_id
