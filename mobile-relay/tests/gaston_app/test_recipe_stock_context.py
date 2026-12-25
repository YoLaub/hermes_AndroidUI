from datetime import UTC, datetime

from gaston.domain.inventory import StockObservation
from gaston.services.inventory import SQLiteInventoryStore
from gaston.services.reasoning import HermesSettings


def test_conversation_passes_the_whole_family_recipe_stock_to_gaston(parent_client, monkeypatch) -> None:
    store = SQLiteInventoryStore(":memory:")
    store.record(
        StockObservation(canonical_name="œufs", location="frigo", status="out", confidence=1.0, source="parent_report", note="raw text must not leave API"),
        owner_parent_id="test-parent",
        observed_at=datetime(2026, 8, 31, 8, 0, tzinfo=UTC),
    )
    store.record(
        StockObservation(canonical_name="lait", location="frigo", status="confirmed", confidence=1.0, source="parent_report"),
        owner_parent_id="other-parent",
        observed_at=datetime(2026, 8, 31, 8, 0, tzinfo=UTC),
    )

    class CapturingClient:
        def respond_to_conversation(self, **kwargs: object) -> dict[str, object]:
            inventory = kwargs["context"]["family_state"]["inventory"]
            assert {entry["label"] for entry in inventory} == {"œufs", "lait"}
            assert all("note" not in entry for entry in inventory)  # raw text stays server-side
            return {"kind": "answer", "message": "Les œufs sont épuisés.", "suggested_domains": ["meals", "stocks"]}

    monkeypatch.setattr("gaston.api.conversations.inventory_store", store)
    monkeypatch.setattr("gaston.api.conversations.GastonReasoningClient", lambda settings: CapturingClient())
    monkeypatch.setattr("gaston.api.conversations.HermesSettings.from_environment", lambda environment: HermesSettings("http://internal", "token"))

    response = parent_client.post("/api/gaston/conversations/opaque/messages", json={"message": "Qu'est-ce qu'on mange ?"})
    assert response.status_code == 200
