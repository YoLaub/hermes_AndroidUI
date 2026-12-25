from family_app import app
from fastapi.testclient import TestClient
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent


def parent_client_for(parent_id: str) -> TestClient:
    app.dependency_overrides[require_parent] = lambda: ParentPrincipal(parent_id)
    return TestClient(app)


def test_a_proposal_is_visible_and_confirmable_by_either_parent() -> None:
    """The two authorized parents share one family queue (see docs/plans/2026-09-02-etat-familial-partage.md)."""
    creator = parent_client_for("parent-a")
    try:
        created = creator.post(
            "/api/gaston/intents",
            json={"type": "add_shopping_item", "payload": {"label": "lait"}},
        )
        proposal_id = created.json()["proposal_id"]
    finally:
        creator.close()
        app.dependency_overrides.clear()

    other_parent = parent_client_for("parent-b")
    try:
        assert other_parent.get(f"/api/gaston/proposals/{proposal_id}").status_code == 200
        assert proposal_id in {p["proposal_id"] for p in other_parent.get("/api/gaston/proposals").json()}

        confirmed = other_parent.post(f"/api/gaston/proposals/{proposal_id}/confirm")
        assert confirmed.status_code == 200
        # Attribution is kept: the other parent confirmed what parent-a requested.
        assert confirmed.json()["confirmed_by"] == "parent-b"

        # A second confirm by anyone is still refused.
        assert other_parent.post(f"/api/gaston/proposals/{proposal_id}/confirm").status_code == 409
    finally:
        other_parent.close()
        app.dependency_overrides.clear()


def test_confirmation_records_the_parent_and_confirmed_proposal_details(parent_client) -> None:
    created = parent_client.post(
        "/api/gaston/intents",
        json={"type": "add_shopping_item", "payload": {"label": "lait"}},
    )
    proposal_id = created.json()["proposal_id"]

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert confirmed.status_code == 200
    assert confirmed.json()["confirmed_by"] == "test-parent"
    assert confirmed.json()["effect"] == "Ajouter « lait » à la liste de courses"
    assert confirmed.json()["details"] == {}
    assert confirmed.json()["durable_change_applied"] is False
