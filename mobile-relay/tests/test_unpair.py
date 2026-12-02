"""Unpairing a phone: the admin deletes its registration so it can pair again with a fresh code,
without the device token the phone has lost. A connected phone is disconnected at once."""
import json
import os
import signal

import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

os.environ["MOBILE_RELAY_DB_PATH"] = "/tmp/test_mobile_relay.db"
os.environ["MOBILE_RELAY_ADMIN_TOKEN"] = "test_admin_token_12345"

import database
from database import atomic_register_or_update_device, init_db
from server import app, manager

client = None


@pytest.fixture(scope="module", autouse=True)
def _shared_client():
    global client
    with TestClient(app) as c:
        client = c
        yield


ADMIN = {"X-Admin-Token": "test_admin_token_12345"}
DEVICE, TOKEN = "dev_agent_01", "tok_agent_secret_AAAA"


@pytest.fixture(autouse=True)
def fail_fast_instead_of_hanging():
    def _boom(*_):
        raise TimeoutError("relay stayed silent for 15s (expected a message)")
    old = signal.signal(signal.SIGALRM, _boom)
    signal.alarm(15)
    yield
    signal.alarm(0)
    signal.signal(signal.SIGALRM, old)


@pytest.fixture(autouse=True)
def fresh_state():
    if os.path.exists("/tmp/test_mobile_relay.db"):
        os.remove("/tmp/test_mobile_relay.db")
    init_db()
    assert atomic_register_or_update_device(DEVICE, TOKEN, "Agent phone",
                                            device_kind="agent_phone", profile="phone-agent")[0]
    manager.active_connections.clear()
    manager.active_sessions.clear()
    manager.pending_commands.clear()
    manager.device_in_flight.clear()


def test_unpairing_requires_the_admin_token():
    assert client.delete(f"/api/devices/{DEVICE}").status_code == 401
    assert client.delete(f"/api/devices/{DEVICE}", headers={"X-Admin-Token": "wrong"}).status_code == 401
    assert database.is_device_registered(DEVICE)


def test_unknown_device_is_not_found():
    assert client.delete("/api/devices/dev_nobody", headers=ADMIN).status_code == 404


def test_unpaired_phone_can_pair_again_with_a_new_code_and_no_device_token():
    blocked_code = client.post("/api/pair/generate", headers=ADMIN, json={"device_kind": "agent_phone"}).json()["code"]
    blocked = client.post("/api/pair/verify", json={"device_kind": "agent_phone", "code": blocked_code,
                                                    "device_id": DEVICE, "device_name": "Agent"})
    assert blocked.status_code == 403

    res = client.delete(f"/api/devices/{DEVICE}", headers=ADMIN)
    assert res.status_code == 200 and res.json() == {"ok": True}
    assert not database.is_device_registered(DEVICE)
    assert not database.verify_device_token(DEVICE, TOKEN, device_kind="agent_phone")

    code = client.post("/api/pair/generate", headers=ADMIN, json={"device_kind": "agent_phone"}).json()["code"]
    ok = client.post("/api/pair/verify", json={"device_kind": "agent_phone", "code": code,
                                               "device_id": DEVICE, "device_name": "Agent"})
    assert ok.status_code == 200
    assert database.device_profile(DEVICE) == "phone-agent"


def test_unpairing_disconnects_a_connected_phone_and_ends_its_session():
    with client.websocket_connect("/ws/device") as ws:
        ws.send_text(json.dumps({"protocol": "mobile-control/1", "type": "auth",
                                 "device_id": DEVICE, "device_token": TOKEN}))
        assert ws.receive_json()["type"] == "auth_ok"
        assert ws.receive_json()["active"] is True

        assert client.delete(f"/api/devices/{DEVICE}", headers=ADMIN).status_code == 200

        with pytest.raises(WebSocketDisconnect):
            ws.receive_json()
    assert DEVICE not in manager.active_connections
    assert DEVICE not in manager.active_sessions
