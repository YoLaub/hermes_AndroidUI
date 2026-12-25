from pathlib import Path

from gaston.api import proposals as proposals_api
from gaston.api import stock_reports
from gaston.services.inventory import SQLiteInventoryStore


def test_stock_list_is_drafted_as_one_pending_confirmation(monkeypatch, parent_client, tmp_path: Path) -> None:
    inventory_store = SQLiteInventoryStore(tmp_path / "inventory.db")
    monkeypatch.setattr(proposals_api, "inventory_store", inventory_store)
    calls: list[dict[str, object]] = []

    class FakeReasoningClient:
        def __init__(self, **_kwargs) -> None:
            pass

        def respond_to_conversation(self, **kwargs) -> dict[str, object]:
            calls.append(kwargs)
            return {
                "kind": "proposal",
                "message": "Brouillon prêt.",
                "proposal": {
                    "type": "report_stock_batch",
                    "items": [
                        {"label": "œufs", "status": "out", "location": "frigo"},
                        {"label": "lait", "status": "low", "location": "frigo"},
                    ],
                },
                "suggested_domains": ["stocks"],
                "durable_change_applied": False,
            }

    monkeypatch.setattr(stock_reports, "GastonReasoningClient", FakeReasoningClient, raising=False)
    response = parent_client.post(
        "/api/gaston/stock-reports/batch",
        json={"items_text": "œufs, lait", "location": "frigo"},
    )

    assert response.status_code == 201
    assert calls == [{
        "conversation_id": "stock-report-batch",
        "message": "œufs, lait",
        "context": {"allowed_domains": ["stocks"], "location": "frigo"},
    }]
    assert response.json()["status"] == "pending_confirmation"
    assert response.json()["durable_change_applied"] is False
    assert response.json()["details"] == {
        "type": "report_stock_batch",
        "items": [
            {"label": "œufs", "status": "out", "location": "frigo"},
            {"label": "lait", "status": "low", "location": "frigo"},
        ],
    }
    assert inventory_store.list_active() == []
    assert "œufs, lait" not in response.text


def test_stock_report_is_drafted_by_internal_gaston_without_parent_text(monkeypatch, parent_client, tmp_path: Path) -> None:
    inventory_store = SQLiteInventoryStore(tmp_path / "inventory.db")
    monkeypatch.setattr(proposals_api, "inventory_store", inventory_store)
    calls: list[dict[str, object]] = []

    class FakeReasoningClient:
        def __init__(self, **_kwargs) -> None:
            pass

        def respond_to_conversation(self, **kwargs) -> dict[str, object]:
            calls.append(kwargs)
            return {
                "kind": "proposal",
                "message": "Brouillon prêt.",
                "proposal": {"type": "report_stock", "label": "œufs", "status": "out", "location": "frigo"},
                "suggested_domains": ["stocks"],
                "durable_change_applied": False,
            }

    monkeypatch.setattr(stock_reports, "GastonReasoningClient", FakeReasoningClient, raising=False)
    response = parent_client.post(
        "/api/gaston/stock-reports",
        json={"message": "Il n’y a plus d’œufs", "location": "frigo"},
    )

    assert response.status_code == 201
    assert calls == [{
        "conversation_id": "stock-report",
        "message": "Il n’y a plus d’œufs",
        "context": {"allowed_domains": ["stocks"], "location": "frigo"},
    }]
    assert response.json()["status"] == "pending_confirmation"
    assert response.json()["durable_change_applied"] is False
    assert response.json()["details"] == {"type": "report_stock", "label": "œufs", "status": "out", "location": "frigo"}
    assert inventory_store.list_active() == []
    assert "Il n’y a plus d’œufs" not in response.text


def test_stock_report_rejects_non_conversational_input_before_calling_gaston(monkeypatch, parent_client) -> None:
    class UnexpectedClient:
        def __init__(self, **_kwargs) -> None:
            raise AssertionError("Gaston must not receive invalid stock-report input")

    monkeypatch.setattr(stock_reports, "GastonReasoningClient", UnexpectedClient, raising=False)

    for message in ("   ", "ligne une\nligne deux", "x" * 501):
        response = parent_client.post("/api/gaston/stock-reports", json={"message": message, "location": "frigo"})
        assert response.status_code == 422


def test_stock_report_rejects_gaston_proposal_for_another_location(monkeypatch, parent_client) -> None:
    class FakeReasoningClient:
        def __init__(self, **_kwargs) -> None:
            pass

        def respond_to_conversation(self, **_kwargs) -> dict[str, object]:
            return {
                "kind": "proposal",
                "message": "Brouillon prêt.",
                "proposal": {"type": "report_stock", "label": "œufs", "status": "out", "location": "cellier"},
                "suggested_domains": ["stocks"],
                "durable_change_applied": False,
            }

    monkeypatch.setattr(stock_reports, "GastonReasoningClient", FakeReasoningClient, raising=False)
    before = parent_client.get("/api/gaston/proposals").json()
    response = parent_client.post(
        "/api/gaston/stock-reports",
        json={"message": "Il n’y a plus d’œufs", "location": "frigo"},
    )

    assert response.status_code == 422
    assert response.json()["detail"] == "stock report needs clarification"
    assert parent_client.get("/api/gaston/proposals").json() == before


def test_stock_batch_rejects_invalid_input_or_proposal_before_persisting(monkeypatch, parent_client) -> None:
    class UnexpectedClient:
        def __init__(self, **_kwargs) -> None:
            raise AssertionError("Gaston must not receive invalid stock-list input")

    monkeypatch.setattr(stock_reports, "GastonReasoningClient", UnexpectedClient, raising=False)
    for items_text in ("   ", "x" * 5001):
        assert parent_client.post(
            "/api/gaston/stock-reports/batch", json={"items_text": items_text, "location": "frigo"}
        ).status_code == 422

    class WrongLocationClient:
        def __init__(self, **_kwargs) -> None:
            pass

        def respond_to_conversation(self, **_kwargs) -> dict[str, object]:
            return {
                "kind": "proposal",
                "proposal": {
                    "type": "report_stock_batch",
                    "items": [{"label": "lait", "status": "low", "location": "cellier"}],
                },
            }

    monkeypatch.setattr(stock_reports, "GastonReasoningClient", WrongLocationClient)
    before = parent_client.get("/api/gaston/proposals").json()
    response = parent_client.post(
        "/api/gaston/stock-reports/batch", json={"items_text": "lait", "location": "frigo"}
    )
    assert response.status_code == 422
    assert response.json() == {"detail": "stock report needs clarification"}
    assert parent_client.get("/api/gaston/proposals").json() == before
