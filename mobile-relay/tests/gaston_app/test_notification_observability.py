import logging
from pathlib import Path

from gaston.services import notifications as notifications_service
from gaston.services.devices import SQLiteDeviceStore
from gaston.services.fcm import SendResult
from gaston.services.notifications import notify_pending_validation
from test_notification_dispatch import RecordingSender


def _proposal():
    from gaston.domain.intents import Proposal

    return Proposal(
        proposal_id="p-obs", status="pending_confirmation", effect="…",
        durable_change_applied=False, details={"label": "lait"}, owner_parent_id="parent-a",
    )


def test_a_stale_token_is_pruned_from_the_device_store(monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="live", platform="android")
    store.register(parent_id="parent-b", fcm_token="stale", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)

    sender = RecordingSender(SendResult(delivered=1, dead_tokens=["stale"]))
    notify_pending_validation(_proposal(), sender=sender)

    assert sorted(store.list_all_tokens()) == ["live"]


def test_credentials_missing_but_devices_present_logs_a_warning(monkeypatch, tmp_path: Path, caplog) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)

    sender = RecordingSender(SendResult(disabled=True))
    with caplog.at_level(logging.WARNING, logger="gaston.notifications"):
        notify_pending_validation(_proposal(), sender=sender)

    assert any("no FCM credentials" in record.message for record in caplog.records)


def test_a_transient_failure_is_logged_at_warning_with_the_reason(monkeypatch, tmp_path: Path, caplog) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)

    sender = RecordingSender(SendResult(delivered=0, failures=["HTTP 503 UNAVAILABLE"]))
    with caplog.at_level(logging.WARNING, logger="gaston.notifications"):
        notify_pending_validation(_proposal(), sender=sender)

    assert any("HTTP 503 UNAVAILABLE" in record.message for record in caplog.records)


def test_a_normal_send_is_logged_at_info(monkeypatch, tmp_path: Path, caplog) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    store.register(parent_id="parent-a", fcm_token="tok", platform="android")
    monkeypatch.setattr(notifications_service, "device_store", store)

    with caplog.at_level(logging.INFO, logger="gaston.notifications"):
        notify_pending_validation(_proposal(), sender=RecordingSender(SendResult(delivered=1)))

    assert any("delivered to 1 device" in record.message for record in caplog.records)
