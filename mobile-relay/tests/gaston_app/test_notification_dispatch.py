from pathlib import Path

from gaston.services import notifications as notifications_service
from gaston.services.devices import SQLiteDeviceStore
from gaston.services.fcm import FcmSettings, SendResult


class RecordingSender:
    def __init__(self, result: SendResult | None = None) -> None:
        self.calls: list[tuple[list[str], dict[str, str]]] = []
        self._result = result or SendResult(delivered=0)

    def send_data_message(self, tokens: list[str], data: dict[str, str]) -> SendResult:
        self.calls.append((tokens, data))
        return self._result


def test_submitting_an_intent_pushes_to_both_parents_devices(parent_client, monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok-a", platform="android")
    store.register(parent_id="parent-b", fcm_token="tok-b", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)

    sender = RecordingSender()
    monkeypatch.setattr(notifications_service, "FcmSender", lambda _settings: sender)

    response = parent_client.post(
        "/api/gaston/intents",
        json={"type": "add_shopping_item", "payload": {"label": "lait"}},
    )
    assert response.status_code == 201
    proposal_id = response.json()["proposal_id"]

    assert len(sender.calls) == 1
    tokens, data = sender.calls[0]
    assert sorted(tokens) == ["tok-a", "tok-b"]
    # A bare add_shopping_item proposal carries no structured subject; the payload stays minimal.
    assert data == {"type": "pending_validation", "proposalId": proposal_id}


def test_no_devices_registered_means_no_send(parent_client, monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    monkeypatch.setattr(notifications_service, "device_store", store)
    sender = RecordingSender()
    monkeypatch.setattr(notifications_service, "FcmSender", lambda _settings: sender)

    parent_client.post("/api/gaston/intents", json={"type": "add_shopping_item", "payload": {"label": "lait"}})
    assert sender.calls == []


def test_a_sender_failure_never_breaks_the_request(parent_client, monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok-a", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)

    class Exploding:
        def send_data_message(self, tokens, data):
            raise RuntimeError("boom")

    monkeypatch.setattr(notifications_service, "FcmSender", lambda _settings: Exploding())
    assert parent_client.post(
        "/api/gaston/intents", json={"type": "add_shopping_item", "payload": {"label": "lait"}}
    ).status_code == 201


def test_a_conversation_proposal_pushes_to_both_parents(parent_client, monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok-a", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)
    sender = RecordingSender()
    monkeypatch.setattr(notifications_service, "FcmSender", lambda _settings: sender)

    class MealClient:
        def respond_to_conversation(self, **_kwargs):
            return {"kind": "proposal", "message": "…", "proposal": {"recipe": {"name": "Gratin"}}}

    monkeypatch.setattr("gaston.api.conversations.GastonReasoningClient", lambda settings: MealClient())
    monkeypatch.setattr(
        "gaston.api.conversations.HermesSettings.from_environment",
        lambda environment: __import__("gaston.services.reasoning", fromlist=["HermesSettings"]).HermesSettings("http://internal", "token"),
    )
    from gaston.services.inventory import SQLiteInventoryStore
    monkeypatch.setattr("gaston.api.conversations.inventory_store", SQLiteInventoryStore(":memory:"))

    response = parent_client.post("/api/gaston/conversations/c1/messages", json={"message": "On mange quoi ?"})
    assert response.status_code == 200
    assert response.json()["kind"] == "proposal"
    assert len(sender.calls) == 1
    assert sender.calls[0][1]["subject"] == "Gratin"


def test_a_conversation_answer_does_not_push(parent_client, monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok-a", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)
    sender = RecordingSender()
    monkeypatch.setattr(notifications_service, "FcmSender", lambda _settings: sender)

    class AnswerClient:
        def respond_to_conversation(self, **_kwargs):
            return {"kind": "answer", "message": "Ce soir : pâtes."}

    monkeypatch.setattr("gaston.api.conversations.GastonReasoningClient", lambda settings: AnswerClient())
    monkeypatch.setattr(
        "gaston.api.conversations.HermesSettings.from_environment",
        lambda environment: __import__("gaston.services.reasoning", fromlist=["HermesSettings"]).HermesSettings("http://internal", "token"),
    )
    from gaston.services.inventory import SQLiteInventoryStore
    monkeypatch.setattr("gaston.api.conversations.inventory_store", SQLiteInventoryStore(":memory:"))

    parent_client.post("/api/gaston/conversations/c1/messages", json={"message": "On mange quoi ?"})
    assert sender.calls == []


def test_fcm_settings_disabled_without_a_service_account() -> None:
    assert FcmSettings.from_environment({}).enabled is False
    assert FcmSettings.from_environment({"GASTON_FCM_SERVICE_ACCOUNT_JSON": "not json"}).enabled is False
    settings = FcmSettings.from_environment(
        {"GASTON_FCM_SERVICE_ACCOUNT_JSON": '{"project_id": "gaston-ee431"}'}
    )
    assert settings.enabled is True
    assert settings.project_id == "gaston-ee431"


def test_weekly_planning_failed_pushes_a_bare_relaunch_notice(monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok-a", platform="android")
    store.register(parent_id="parent-b", fcm_token="tok-b", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)

    sender = RecordingSender(SendResult(delivered=1, dead_tokens=["tok-b"]))
    notifications_service.notify_weekly_planning_failed(sender=sender)

    assert len(sender.calls) == 1
    tokens, data = sender.calls[0]
    assert sorted(tokens) == ["tok-a", "tok-b"]
    assert data == {"type": "weekly_planning_failed"}
    # A dead token reported by the send is pruned like anywhere else.
    assert store.list_all_tokens() == ["tok-a"]


def test_weekly_planning_failed_push_is_best_effort(monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok-a", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)

    class Exploding:
        def send_data_message(self, tokens, data):
            raise RuntimeError("boom")

    notifications_service.notify_weekly_planning_failed(sender=Exploding())  # must not raise
