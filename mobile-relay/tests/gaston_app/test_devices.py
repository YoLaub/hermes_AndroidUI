from pathlib import Path

from family_app import app
from fastapi.testclient import TestClient
from gaston.api import devices as devices_api
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent
from gaston.services.devices import SQLiteDeviceStore


def parent_client_for(parent_id: str) -> TestClient:
    app.dependency_overrides[require_parent] = lambda: ParentPrincipal(parent_id)
    return TestClient(app)


def test_register_and_unregister_a_parent_device(monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    monkeypatch.setattr(devices_api, "device_store", store)

    client = parent_client_for("parent-a")
    try:
        registered = client.post("/api/gaston/devices", json={"fcm_registration_token": "tok-1"})
        assert registered.status_code == 204
        assert store.list_tokens_for_parent(parent_id="parent-a") == ["tok-1"]

        # Re-registering the same token is idempotent, not an error.
        assert client.post("/api/gaston/devices", json={"fcm_registration_token": "tok-1", "platform": "android"}).status_code == 204
        assert store.list_tokens_for_parent(parent_id="parent-a") == ["tok-1"]

        removed = client.request("DELETE", "/api/gaston/devices", json={"fcm_registration_token": "tok-1"})
        assert removed.status_code == 204
        assert store.list_tokens_for_parent(parent_id="parent-a") == []
    finally:
        client.close()
        app.dependency_overrides.clear()


def test_unregistering_an_unknown_token_is_a_no_op(monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    monkeypatch.setattr(devices_api, "device_store", store)
    client = parent_client_for("parent-a")
    try:
        assert client.request("DELETE", "/api/gaston/devices", json={"fcm_registration_token": "never-seen"}).status_code == 204
    finally:
        client.close()
        app.dependency_overrides.clear()


def test_both_parents_tokens_are_returned_for_a_family_wide_push(monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    monkeypatch.setattr(devices_api, "device_store", store)

    a = parent_client_for("parent-a")
    try:
        a.post("/api/gaston/devices", json={"fcm_registration_token": "tok-a"})
    finally:
        a.close()
        app.dependency_overrides.clear()

    b = parent_client_for("parent-b")
    try:
        b.post("/api/gaston/devices", json={"fcm_registration_token": "tok-b"})
    finally:
        b.close()
        app.dependency_overrides.clear()

    assert sorted(store.list_all_tokens()) == ["tok-a", "tok-b"]


def test_a_blank_or_unknown_field_is_rejected(monkeypatch, tmp_path: Path) -> None:
    store = SQLiteDeviceStore(tmp_path / "state.db")
    monkeypatch.setattr(devices_api, "device_store", store)
    client = parent_client_for("parent-a")
    try:
        assert client.post("/api/gaston/devices", json={"fcm_registration_token": "   "}).status_code == 422
        assert client.post("/api/gaston/devices", json={"fcm_registration_token": "t", "surprise": 1}).status_code == 422
        assert client.post("/api/gaston/devices", json={"fcm_registration_token": "t", "platform": "ios"}).status_code == 422
    finally:
        client.close()
        app.dependency_overrides.clear()


def test_devices_requires_authentication() -> None:
    client = TestClient(app)
    # No dependency override and no bearer → the auth dependency rejects it.
    assert client.post("/api/gaston/devices", json={"fcm_registration_token": "tok"}).status_code in (401, 503)
