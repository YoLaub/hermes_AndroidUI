from io import BytesIO
from urllib.error import HTTPError

import pytest
from family_app import app
from fastapi.testclient import TestClient
from gaston.services.reasoning import HermesSettings


def test_internal_http_error_becomes_controlled_503_for_parent(monkeypatch) -> None:
    class FailingInternalClient:
        def respond_to_conversation(self, **kwargs: object) -> dict[str, object]:
            raise HTTPError("http://internal", 500, "Internal error", hdrs=None, fp=BytesIO())

    app.dependency_overrides.clear()
    from gaston.domain.principals import ParentPrincipal
    from gaston.security.dependencies import require_parent

    app.dependency_overrides[require_parent] = lambda: ParentPrincipal("test-parent")
    monkeypatch.setattr("gaston.api.conversations.GastonReasoningClient", lambda settings: FailingInternalClient())
    monkeypatch.setattr(
        "gaston.api.conversations.HermesSettings.from_environment",
        lambda environment: HermesSettings("http://internal", "token"),
    )
    try:
        client = TestClient(app, raise_server_exceptions=False)
        response = client.post("/api/gaston/conversations/opaque/messages", json={"message": "Qu'est-ce qu'on mange ce soir ?"})
    finally:
        app.dependency_overrides.clear()

    assert response.status_code == 503
    assert response.json() == {"detail": "Gaston conversation is unavailable"}

def test_parent_conversation_turns_meal_proposal_into_confirmable_api_proposal(parent_client, monkeypatch) -> None:
    class MealClient:
        def respond_to_conversation(self, *, conversation_id: str, message: str, context: dict[str, object]) -> dict[str, object]:
            assert message == "Qu'est-ce qu'on mange ce soir ?"
            assert context == {
                "allowed_domains": ["meals", "stocks", "shopping"],
                "family_state": {"inventory": [], "confirmed_menu": []},
            }
            return {
                "kind": "proposal",
                "message": "Je te propose un dîner.",
                "proposal": {"recipe": {"name": "Poulet rôti, légumes et sarrasin"}},
                "suggested_domains": ["meals", "stocks"],
                "durable_change_applied": False,
            }

    from gaston.services.inventory import SQLiteInventoryStore

    monkeypatch.setattr("gaston.api.conversations.inventory_store", SQLiteInventoryStore(":memory:"))
    monkeypatch.setattr(
        "gaston.api.conversations.GastonReasoningClient",
        lambda settings: MealClient(),
    )
    monkeypatch.setattr(
        "gaston.api.conversations.HermesSettings.from_environment",
        lambda environment: HermesSettings("http://internal", "token"),
    )

    response = parent_client.post(
        "/api/gaston/conversations/opaque-conversation/messages",
        json={"message": "Qu'est-ce qu'on mange ce soir ?"},
    )

    assert response.status_code == 200
    payload = response.json()
    assert payload["kind"] == "proposal"
    assert payload["message"] == "Je te propose un dîner."
    assert payload["proposal"]["status"] == "pending_confirmation"
    assert payload["proposal"]["durable_change_applied"] is False


def test_parent_conversation_rejects_an_invalid_shopping_proposal(parent_client, monkeypatch) -> None:
    class ShoppingClient:
        def respond_to_conversation(self, **_kwargs: object) -> dict[str, object]:
            return {"kind": "proposal", "message": "Courses.", "proposal": {"type": "shopping_list", "title": "Courses", "items": []}, "suggested_domains": ["shopping"], "durable_change_applied": False}

    monkeypatch.setattr("gaston.api.conversations.GastonReasoningClient", lambda settings: ShoppingClient())
    monkeypatch.setattr("gaston.api.conversations.HermesSettings.from_environment", lambda environment: HermesSettings("http://internal", "token"))

    response = parent_client.post("/api/gaston/conversations/opaque/messages", json={"message": "Fais les courses"})

    assert response.status_code == 502
    assert response.json() == {"detail": "Gaston shopping proposal is invalid"}


@pytest.mark.parametrize("contract", [None, "family.shopping-proposal/v2"])
def test_parent_conversation_rejects_shopping_proposal_without_the_v1_contract(parent_client, monkeypatch, contract: str | None) -> None:
    class ShoppingClient:
        def respond_to_conversation(self, **_kwargs: object) -> dict[str, object]:
            proposal: dict[str, object] = {
                "type": "shopping_list",
                "title": "Courses",
                "items": [{"label": "tomates"}],
            }
            if contract is not None:
                proposal["contract"] = contract
            return {"kind": "proposal", "message": "Courses.", "proposal": proposal}

    monkeypatch.setattr("gaston.api.conversations.GastonReasoningClient", lambda settings: ShoppingClient())
    monkeypatch.setattr("gaston.api.conversations.HermesSettings.from_environment", lambda environment: HermesSettings("http://internal", "token"))

    response = parent_client.post("/api/gaston/conversations/opaque/messages", json={"message": "Fais les courses"})

    assert response.status_code == 502
    assert response.json() == {"detail": "Gaston shopping proposal is invalid"}


def test_parent_conversation_accepts_shopping_proposal_with_the_v1_contract(parent_client, monkeypatch) -> None:
    class ShoppingClient:
        def respond_to_conversation(self, **_kwargs: object) -> dict[str, object]:
            return {
                "kind": "proposal",
                "message": "Courses.",
                "proposal": {
                    "type": "shopping_list",
                    "contract": "family.shopping-proposal/v1",
                    "title": "Courses",
                    "items": [{"label": "tomates"}],
                },
            }

    monkeypatch.setattr("gaston.api.conversations.GastonReasoningClient", lambda settings: ShoppingClient())
    monkeypatch.setattr("gaston.api.conversations.HermesSettings.from_environment", lambda environment: HermesSettings("http://internal", "token"))

    response = parent_client.post("/api/gaston/conversations/opaque/messages", json={"message": "Fais les courses"})

    assert response.status_code == 200
    assert response.json()["proposal"]["details"]["contract"] == "family.shopping-proposal/v1"
