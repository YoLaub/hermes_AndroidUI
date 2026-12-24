import pytest
from fastapi.testclient import TestClient


def test_add_shopping_item_creates_proposal_without_durable_write(parent_client: TestClient) -> None:
    response = parent_client.post(
        "/api/gaston/intents",
        json={
            "type": "add_shopping_item",
            "payload": {"label": "lait"},
        },
    )

    assert response.status_code == 201
    proposal = response.json()
    assert proposal["status"] == "pending_confirmation"
    assert proposal["effect"] == "Ajouter « lait » à la liste de courses"
    assert proposal["durable_change_applied"] is False
    assert proposal["proposal_id"]


def test_report_stock_creates_a_non_durable_parent_proposal(parent_client: TestClient) -> None:
    response = parent_client.post(
        "/api/gaston/intents",
        json={
            "type": "report_stock",
            "payload": {"label": "lait", "status": "out", "location": "frigo"},
        },
    )

    assert response.status_code == 201
    proposal = response.json()
    assert proposal["status"] == "pending_confirmation"
    assert proposal["effect"] == "Signaler « lait » comme épuisé dans le frigo"
    assert proposal["durable_change_applied"] is False
    assert proposal["details"] == {
        "type": "report_stock",
        "label": "lait",
        "status": "out",
        "location": "frigo",
    }
    assert "owner_parent_id" not in proposal


@pytest.mark.parametrize(
    "payload",
    [
        {"status": "out", "location": "frigo"},
        {"label": "lait", "location": "frigo"},
        {"label": "lait", "status": "out"},
        {"label": "   ", "status": "out", "location": "frigo"},
        {"label": "lait", "status": "missing", "location": "frigo"},
        {"label": "lait", "status": "out", "location": "garage"},
    ],
)
def test_report_stock_rejects_missing_or_invalid_required_payload_values(
    parent_client: TestClient, payload: dict[str, str]
) -> None:
    response = parent_client.post("/api/gaston/intents", json={"type": "report_stock", "payload": payload})

    assert response.status_code == 422


def test_report_stock_rejects_unexpected_payload_keys(parent_client: TestClient) -> None:
    response = parent_client.post(
        "/api/gaston/intents",
        json={
            "type": "report_stock",
            "payload": {
                "label": "lait",
                "status": "out",
                "location": "frigo",
                "unexpected": "value",
            },
        },
    )

    assert response.status_code == 422


def test_arbitrary_tool_like_intent_is_rejected(parent_client: TestClient) -> None:
    response = parent_client.post(
        "/api/gaston/intents",
        json={"type": "run_terminal", "payload": {"command": "cat /etc/passwd"}},
    )

    assert response.status_code == 422
