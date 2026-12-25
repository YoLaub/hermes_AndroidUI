from pathlib import Path

import pytest
from gaston.api import stock_reports
from gaston.domain.intents import ParentIntent, create_proposal
from gaston.services import notifications as notifications_service
from gaston.services.devices import SQLiteDeviceStore
from gaston.services.idempotency import SQLiteIdempotencyStore
from gaston.services.inventory import SQLiteInventoryStore
from gaston.services.proposals import SQLiteProposalStore, proposal_store
from gaston.services.shopping_lists import SQLiteShoppingListStore


class SingleItemGaston:
    """Gaston answers a one-item phrase with the single-item proposal shape."""

    def __init__(self, **_kwargs) -> None:
        pass

    def respond_to_conversation(self, **_kwargs):
        return {"kind": "proposal", "proposal": {"type": "report_stock", "label": "brioche", "status": "confirmed", "location": "frigo"}}


def test_the_batch_endpoint_wraps_a_single_item_answer_into_a_one_item_batch(parent_client, monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setattr(stock_reports, "proposal_store", SQLiteProposalStore(tmp_path / "state.db"))
    monkeypatch.setattr(stock_reports, "idempotency_store", SQLiteIdempotencyStore(tmp_path / "state.db"))
    monkeypatch.setattr(stock_reports, "GastonReasoningClient", SingleItemGaston, raising=False)
    monkeypatch.setattr(notifications_service, "device_store", SQLiteDeviceStore(tmp_path / "state.db"))

    response = parent_client.post("/api/gaston/stock-reports/batch", json={"items_text": "Achat brioche", "location": "frigo"})

    assert response.status_code == 201
    assert response.json()["details"] == {
        "type": "report_stock_batch",
        "items": [{"label": "brioche", "status": "confirmed", "location": "frigo"}],
    }


def test_a_single_item_answer_in_the_wrong_location_is_still_refused(parent_client, monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setattr(stock_reports, "proposal_store", SQLiteProposalStore(tmp_path / "state.db"))
    monkeypatch.setattr(stock_reports, "idempotency_store", SQLiteIdempotencyStore(tmp_path / "state.db"))
    monkeypatch.setattr(stock_reports, "GastonReasoningClient", SingleItemGaston, raising=False)
    monkeypatch.setattr(notifications_service, "device_store", SQLiteDeviceStore(tmp_path / "state.db"))

    response = parent_client.post("/api/gaston/stock-reports/batch", json={"items_text": "Achat brioche", "location": "cellier"})

    assert response.status_code == 422


@pytest.fixture
def stores(monkeypatch, tmp_path):
    from gaston.api import proposals as proposals_api
    from gaston.api import shopping_lists as shopping_api

    shopping = SQLiteShoppingListStore(tmp_path / "state.db")
    inventory = SQLiteInventoryStore(tmp_path / "state.db")
    monkeypatch.setattr(proposals_api, "shopping_list_store", shopping)
    monkeypatch.setattr(shopping_api, "shopping_list_store", shopping)
    monkeypatch.setattr(proposals_api, "inventory_store", inventory)
    return shopping, inventory


def _batch(*items: tuple[str, str, str]) -> str:
    proposal = create_proposal(
        ParentIntent(
            type="report_stock_batch",
            payload={"items": [{"label": label, "status": status, "location": location} for label, status, location in items]},
        ),
        owner_parent_id="test-parent",
    )
    proposal_store.save(proposal)
    return proposal.proposal_id


def test_confirming_a_stock_report_puts_what_is_missing_on_the_shopping_list(parent_client, stores) -> None:
    shopping, inventory = stores
    proposal_id = _batch(("lait", "out", "frigo"), ("beurre", "low", "frigo"), ("brioche", "confirmed", "frigo"), ("pommes", "use_soon", "cellier"))

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert confirmed.status_code == 200
    assert [(i.label, i.reason) for i in shopping.get_active().items] == [
        ("lait", "Manque au stock (frigo)"),
        ("beurre", "Stock faible (frigo)"),
    ]
    assert confirmed.json()["details"]["shopping_added"] == ["lait", "beurre"]
    assert {item.canonical_name for item in inventory.list_active()} == {"lait", "beurre", "brioche", "pommes"}


def test_a_single_out_report_also_goes_on_the_list_and_a_purchase_does_not(parent_client, stores) -> None:
    shopping, _inventory = stores
    out = create_proposal(ParentIntent(type="report_stock", payload={"label": "sel", "status": "out", "location": "cellier"}), owner_parent_id="test-parent")
    bought = create_proposal(ParentIntent(type="report_stock", payload={"label": "riz", "status": "confirmed", "location": "cellier"}), owner_parent_id="test-parent")
    proposal_store.save(out)
    proposal_store.save(bought)

    parent_client.post(f"/api/gaston/proposals/{out.proposal_id}/confirm")
    parent_client.post(f"/api/gaston/proposals/{bought.proposal_id}/confirm")

    assert [i.label for i in shopping.get_active().items] == ["sel"]


def test_a_shortage_already_waiting_on_the_list_is_not_added_twice(parent_client, stores) -> None:
    shopping, _inventory = stores
    shopping.add_direct_item(actor_parent_id="test-parent", label="Lait")
    proposal_id = _batch(("lait", "out", "frigo"))

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert [i.label for i in shopping.get_active().items] == ["Lait"]
    assert "shopping_added" not in confirmed.json()["details"]


def test_a_stock_report_with_nothing_missing_leaves_the_list_alone(parent_client, stores) -> None:
    shopping, _inventory = stores
    proposal_id = _batch(("brioche", "confirmed", "frigo"))

    parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert shopping.get_active() is None

