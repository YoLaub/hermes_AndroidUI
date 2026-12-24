"""An image the agent made on the server reaches its own phone's gallery: a single-use ticket to upload it, a
single-use id for the phone to fetch it, and nothing kept afterwards."""
import os
import re
import time

import pytest
from fastapi.testclient import TestClient

os.environ["MOBILE_RELAY_ADMIN_TOKEN"] = "test_admin_token_12345"
os.environ["MOBILE_CONTROL_TOKEN_JOHN"] = "token_for_john"
os.environ["MOBILE_CONTROL_TOKEN_PHONE_AGENT"] = "token_for_phone_agent"

import database
import phone_images
from models import MobileCommandResult
from server import ActiveSession, app, manager

PNG = b"\x89PNG\r\n\x1a\n" + b"p" * 200
JPEG = b"\xff\xd8\xff\xe0" + b"j" * 200
PHONE, PHONE_TOKEN = "dev_agent_01", "tok_agent_secret_AAAA"
OTHER, OTHER_TOKEN = "dev_plain_01", "tok_plain_secret_BBBB"


@pytest.fixture
def relay(monkeypatch, tmp_path):
    """The relay with a connected agent phone. `phone.answer` plays the phone when it receives a command."""
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setattr(phone_images, "transfers", phone_images.ImageTransfers())
    manager.active_sessions.clear()

    class Phone:
        commands = []
        fetched = []

        def fetch(self, image_id, device=PHONE, token=PHONE_TOKEN):
            return client.get(f"/api/phone-images/{image_id}", headers={"X-Device-Id": device, "X-Device-Token": token})

        async def answer(self, device_id, cmd, timeout):
            self.commands.append((device_id, cmd, timeout))
            return MobileCommandResult(command_id=cmd.command_id, status="success")

    phone = Phone()
    phone.commands, phone.fetched = [], []

    async def send(device_id, cmd, timeout=25.0):
        return await phone.answer(device_id, cmd, timeout)

    monkeypatch.setattr(manager, "send_command_to_device", send)
    with TestClient(app) as client:
        database.atomic_register_or_update_device(PHONE, PHONE_TOKEN, "Agent phone",
                                                  device_kind="agent_phone", profile="phone-agent")
        database.register_device(OTHER, OTHER_TOKEN, "Ordinary phone")
        manager.set_active_session(ActiveSession("standing_1", PHONE, "*", "phone-agent", "interaction", time.time() + 600))
        yield client, phone
    manager.active_sessions.clear()


def ask(client, token="token_for_phone_agent"):
    return client.post("/mcp", headers={"Authorization": f"Bearer {token}"}, json={
        "jsonrpc": "2.0", "id": 1, "method": "tools/call",
        "params": {"name": "mobile_image_upload", "arguments": {}}}).json()["result"]


def ticket(client):
    return re.search(r"X-Image-Ticket: ([\w-]+)", ask(client)["content"][0]["text"]).group(1)


def upload(client, tick, body=PNG):
    return client.post("/api/phone-images", headers={"X-Image-Ticket": tick}, content=body)


def test_the_tool_is_listed_and_gives_a_command_on_the_address_the_agent_already_uses(relay):
    client, _ = relay
    tools = client.post("/mcp", headers={"Authorization": "Bearer token_for_phone_agent"},
                        json={"jsonrpc": "2.0", "id": 1, "method": "tools/list"}).json()["result"]["tools"]
    assert "mobile_image_upload" in [t["name"] for t in tools]
    text = ask(client)["content"][0]["text"]
    assert "http://testserver/api/phone-images" in text and "--data-binary" in text


@pytest.mark.parametrize("body,mime", [(PNG, "image/png"), (JPEG, "image/jpeg")])
def test_the_phone_fetches_the_exact_bytes_once_and_the_agent_learns_it_is_saved(relay, body, mime):
    client, phone = relay

    async def answer(device_id, cmd, timeout):
        phone.commands.append((device_id, cmd, timeout))
        image = phone_images.transfers.claim(cmd.arguments.image_id, device_id)
        assert image.data == body and image.mime == mime
        assert phone_images.transfers.claim(cmd.arguments.image_id, device_id) is None
        return MobileCommandResult(command_id=cmd.command_id, status="success", message="secret path")

    phone.answer = answer
    res = upload(client, ticket(client), body)
    assert res.status_code == 200 and res.json()["status"] == "saved"
    assert "secret path" not in res.text
    device_id, cmd, timeout = phone.commands[0]
    assert device_id == PHONE and cmd.operation == "image_save" and cmd.session_id == "standing_1"
    assert timeout == 65.0 and 55_000 < cmd.expires_at - time.time() * 1000 <= 60_000


def test_only_the_phone_it_is_meant_for_can_download_and_only_once(relay):
    client, phone = relay
    image_id = phone_images.transfers.put(PHONE, PNG, "image/png")
    assert phone.fetch(image_id, token="wrong").status_code == 401
    assert phone.fetch(image_id, OTHER, OTHER_TOKEN).status_code == 404
    assert client.get(f"/api/phone-images/{image_id}").status_code == 401
    ok = phone.fetch(image_id)
    assert ok.status_code == 200 and ok.content == PNG and ok.headers["content-type"] == "image/png"
    assert ok.headers["cache-control"] == "no-store"
    assert phone.fetch(image_id).status_code == 404


def test_nothing_is_kept_when_the_phone_never_fetches_it(relay):
    client, phone = relay

    async def answer(device_id, cmd, timeout):
        phone.commands.append(cmd)
        return MobileCommandResult(command_id=cmd.command_id, status="rejected", error_code="DEVICE_LOCKED", message="Verrouillé.")

    phone.answer = answer
    res = upload(client, ticket(client))
    assert res.status_code == 502
    assert res.json() == {"status": "error", "error_code": "DEVICE_LOCKED", "message": "Verrouillé."}
    assert phone.fetch(phone.commands[0].arguments.image_id).status_code == 404


def test_a_ticket_works_once_and_a_new_one_replaces_the_old(relay):
    client, phone = relay
    first, second = ticket(client), ticket(client)
    assert upload(client, first).status_code == 401
    assert upload(client, second).status_code == 200
    assert upload(client, second).status_code == 401
    assert upload(client, "made-up").status_code == 401
    assert client.post("/api/phone-images", content=PNG).status_code == 401
    assert len(phone.commands) == 1


def test_a_ticket_expires_after_five_minutes(relay, monkeypatch):
    client, phone = relay
    tick = ticket(client)
    later = time.time() + 301
    monkeypatch.setattr(phone_images, "now", lambda: later)
    assert upload(client, tick).status_code == 401
    assert phone.commands == []


@pytest.mark.parametrize("body,code", [
    (b"", 400), (b"<html>not an image</html>", 400), (b"GIF89a" + b"x" * 50, 400),
    (PNG + b"x" * (10 * 1024 * 1024), 413),
])
def test_anything_but_a_bounded_jpeg_or_png_never_reaches_the_phone(relay, body, code):
    client, phone = relay
    res = upload(client, ticket(client), body)
    assert res.status_code == code and res.json()["error_code"] == "INVALID_ARGUMENTS"
    assert phone.commands == []


def test_a_body_without_a_declared_length_is_still_bounded(relay):
    client, phone = relay
    chunks = (b"x" * 1024 * 1024 for _ in range(12))
    assert upload(client, ticket(client), chunks).status_code == 413
    assert phone.commands == []


def test_john_cannot_get_a_ticket(relay):
    client, _ = relay
    manager.set_active_session(ActiveSession("ses_j", OTHER, "com.x", "john", "interaction", time.time() + 600))
    out = ask(client, "token_for_john")
    assert out["isError"] and out["content"][0]["text"].startswith("PROFILE_DENIED")


def test_no_ticket_without_a_connected_phone_and_none_honoured_after_it_left(relay):
    client, phone = relay
    tick = ticket(client)
    manager.active_sessions.clear()
    res = upload(client, tick)
    assert res.status_code == 502 and res.json()["error_code"] == "SESSION_REQUIRED"
    assert ask(client)["content"][0]["text"].startswith("SESSION_REQUIRED")
    assert phone.commands == []


def test_a_ticket_survives_a_phone_reconnection(relay):
    client, phone = relay
    tick = ticket(client)
    manager.set_active_session(ActiveSession("standing_2", PHONE, "*", "phone-agent", "interaction", time.time() + 600))
    assert upload(client, tick).status_code == 200
    assert phone.commands[0][1].session_id == "standing_2"


def test_logs_carry_neither_the_ticket_nor_the_image_id(relay, caplog):
    client, phone = relay
    caplog.set_level("INFO")
    tick = ticket(client)
    upload(client, tick)
    logged = "\n".join(r.getMessage() for r in caplog.records if r.name == "mobile-relay")
    assert tick not in logged and phone.commands[0][1].arguments.image_id not in logged
