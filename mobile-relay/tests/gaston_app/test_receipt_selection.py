"""A parent keeps only the receipt lines they ticked (SPEC-gaston-hermes §5)."""
import json

import pytest
from gaston.domain.intents import Proposal
from gaston.reasoning.hermes import HermesResponsesClient, HermesSettings
from gaston.services.proposals import proposal_store

G = "/api/gaston"


@pytest.fixture
def receipt() -> str:
    proposal_store.save(Proposal(
        proposal_id="r-1", status="pending_confirmation", effect="Enregistrer 3 achats estimés",
        durable_change_applied=False, owner_parent_id="test-parent",
        details={"type": "receipt_purchase_batch", "items": [
            {"label": label, "quantity_text": None, "needs_review": False, "confidence": 0.0}
            for label in ("Lait", "Oeufs", "Gruyère")]}))
    return f"{G}/proposals/r-1/confirm"


def test_only_the_kept_lines_reach_the_stock_and_the_history(parent_client, receipt) -> None:
    response = parent_client.post(receipt, json={"kept_items": [0, 2]})

    assert response.status_code == 200
    assert sorted(i["label"] for i in parent_client.get(f"{G}/inventory").json()["items"]) == ["gruyère", "lait"]
    recorded = parent_client.get(f"{G}/confirmations").json()[0]
    assert [i["label"] for i in recorded["details"]["items"]] == ["Lait", "Gruyère"]
    assert recorded["effect"] == "Enregistrer 2 achats estimés"


@pytest.mark.parametrize("kept", [[], [3], [-1], [0, 0]])
def test_an_impossible_selection_changes_nothing(parent_client, receipt, kept) -> None:
    assert parent_client.post(receipt, json={"kept_items": kept}).status_code == 422
    assert parent_client.get(f"{G}/inventory").json()["items"] == []
    assert len(parent_client.get(f"{G}/proposals").json()) == 1


def test_a_selection_means_nothing_outside_a_receipt(parent_client) -> None:
    proposal = parent_client.post(f"{G}/intents", json={
        "type": "report_stock", "payload": {"label": "Lait", "status": "low", "location": "frigo"}}).json()

    assert parent_client.post(f"{G}/proposals/{proposal['proposal_id']}/confirm", json={"kept_items": [0]}).status_code == 422


def test_a_bought_item_goes_where_the_family_keeps_it(parent_client, receipt) -> None:
    parent_client.post(f"{G}/inventory", json={"label": "lait", "location": "frigo", "status": "low"})

    parent_client.post(receipt, json={"kept_items": [0]})

    items = parent_client.get(f"{G}/inventory").json()["items"]
    assert [(i["label"], i["location"], i["status"]) for i in items] == [("lait", "frigo", "estimated")]


def test_gaston_says_which_lines_he_doubts() -> None:
    calls = []

    def request(*_args, **kwargs):
        calls.append(kwargs["json"])
        text = json.dumps([{"label": "lait", "quantity_text": None, "needs_review": False}, {"label": "crème", "quantity_text": None}])
        return {"output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]}

    draft = HermesResponsesClient(settings=HermesSettings("http://hermes", "key"), request=request).draft_receipt(
        source=b"\xff\xd8\xff", media_type="image/jpeg", filename="r.jpg")

    assert [i.needs_review for i in draft.proposal.items] == [False, True]
    assert "needs_review" in calls[0]["instructions"] and "texte brut" in calls[0]["instructions"]
