from fastapi.testclient import TestClient


def create_shopping_proposal(client: TestClient) -> str:
    response = client.post(
        "/api/gaston/intents",
        json={"type": "add_shopping_item", "payload": {"label": "lait"}},
    )
    assert response.status_code == 201
    return response.json()["proposal_id"]


def test_a_pending_proposal_can_be_rejected(parent_client: TestClient) -> None:
    proposal_id = create_shopping_proposal(parent_client)

    response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/reject")

    assert response.status_code == 204
    pending_ids = {item["proposal_id"] for item in parent_client.get("/api/gaston/proposals").json()}
    assert proposal_id not in pending_ids


def test_a_rejected_proposal_cannot_be_rejected_twice(parent_client: TestClient) -> None:
    proposal_id = create_shopping_proposal(parent_client)
    parent_client.post(f"/api/gaston/proposals/{proposal_id}/reject")

    response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/reject")

    assert response.status_code == 409


def test_a_confirmed_proposal_cannot_be_rejected(parent_client: TestClient) -> None:
    proposal_id = create_shopping_proposal(parent_client)
    parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/reject")

    assert response.status_code == 409


def test_a_rejected_proposal_cannot_be_confirmed(parent_client: TestClient) -> None:
    proposal_id = create_shopping_proposal(parent_client)
    parent_client.post(f"/api/gaston/proposals/{proposal_id}/reject")

    response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert response.status_code == 409


def test_rejecting_a_missing_proposal_is_404(parent_client: TestClient) -> None:
    response = parent_client.post("/api/gaston/proposals/does-not-exist/reject")
    assert response.status_code == 404


def test_rejecting_never_applies_a_durable_effect(parent_client: TestClient, monkeypatch) -> None:
    from gaston.api import proposals as proposals_api

    def _must_not_be_called(*args: object, **kwargs: object) -> None:
        raise AssertionError("rejecting a proposal must never write anything durable")

    monkeypatch.setattr(proposals_api, "_apply_durable_effect", _must_not_be_called)
    proposal_id = create_shopping_proposal(parent_client)

    response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/reject")

    assert response.status_code == 204
