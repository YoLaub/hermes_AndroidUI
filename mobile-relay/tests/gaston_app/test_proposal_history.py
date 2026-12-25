from uuid import uuid4

from family_app import app
from fastapi.testclient import TestClient
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent


def client_for(parent_id: str) -> TestClient:
    app.dependency_overrides[require_parent] = lambda: ParentPrincipal(parent_id)
    return TestClient(app)


def create_proposal(client: TestClient, label: str) -> str:
    response = client.post(
        "/api/gaston/intents",
        json={"type": "add_shopping_item", "payload": {"label": label}},
    )
    assert response.status_code == 201
    return response.json()["proposal_id"]


def test_both_parents_see_the_same_family_pending_and_confirmations() -> None:
    suffix = uuid4().hex
    parent_a = client_for(f"parent-a-{suffix}")
    try:
        milk_id = create_proposal(parent_a, f"lait-{suffix}")
        bread_id = create_proposal(parent_a, f"pain-sans-gluten-{suffix}")
        assert parent_a.post(f"/api/gaston/proposals/{milk_id}/confirm").status_code == 200
    finally:
        parent_a.close()
        app.dependency_overrides.clear()

    parent_b = client_for(f"parent-b-{suffix}")
    try:
        apple_id = create_proposal(parent_b, f"pommes-{suffix}")
        b_pending = {item["proposal_id"] for item in parent_b.get("/api/gaston/proposals").json()}
        b_confirmations = parent_b.get("/api/gaston/confirmations").json()
    finally:
        parent_b.close()
        app.dependency_overrides.clear()

    parent_a = client_for(f"parent-a-{suffix}")
    try:
        a_pending = {item["proposal_id"] for item in parent_a.get("/api/gaston/proposals").json()}
        a_confirmations = parent_a.get("/api/gaston/confirmations").json()
    finally:
        parent_a.close()
        app.dependency_overrides.clear()

    # Both parents' pending queues contain the same not-yet-confirmed family proposals.
    for pending in (a_pending, b_pending):
        assert {bread_id, apple_id} <= pending
        assert milk_id not in pending

    # The milk confirmation, attributed to parent-a, is visible to both.
    for confirmations in (a_confirmations, b_confirmations):
        milk = next(c for c in confirmations if c["proposal_id"] == milk_id)
        assert milk == {
            "proposal_id": milk_id,
            "status": "confirmed",
            "confirmed_by": f"parent-a-{suffix}",
            "effect": f"Ajouter « lait-{suffix} » à la liste de courses",
            "details": {},
            "durable_change_applied": False,
        }
