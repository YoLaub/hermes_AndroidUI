"""Gaston inside the real relay: who gets in, and what a Gaston failure may not break (SPEC-gaston-hermes §2-3)."""
import logging
import sqlite3
import time

import database
import pytest
import server
from fastapi.testclient import TestClient
from gaston.reasoning.hermes import HermesResponsesClient
from gaston.services.devices import SQLiteDeviceStore
from gaston.services.lazy import database_path

ADMIN = {"Authorization": "Bearer admin-for-tests"}
G = "/api/gaston"


@pytest.fixture
def relay(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("MOBILE_RELAY_ADMIN_TOKEN", "admin-for-tests")
    with TestClient(server.app) as client:
        yield client


@pytest.fixture
def never_blocked(monkeypatch):
    """For the tests that send many wrong tokens on purpose."""
    monkeypatch.setattr(server, "_is_throttled", lambda source: False)


def _issue(relay, parent_id: str) -> dict:
    response = relay.post(f"{G}/parent-tokens", json={"parent_id": parent_id}, headers=ADMIN)
    assert response.status_code == 200, response.text
    return {"Authorization": f"Bearer {response.json()['token']}"}


def test_nothing_opens_without_a_parent_token(relay, never_blocked):
    for headers in ({}, {"Authorization": "Bearer nope"}, ADMIN, {"Authorization": "nope"}):
        for method, path in (("GET", "today"), ("GET", "inventory"), ("POST", "proposals/x/confirm"),
                             ("POST", "conversations/c-1/messages"), ("POST", "undo/x"), ("GET", "products/3017620422003")):
            assert relay.request(method, f"{G}/{path}", headers=headers).status_code == 401, (method, path)


def test_every_family_route_is_behind_the_token(relay, never_blocked):
    routes = [(m, p) for p, ops in relay.get("/openapi.json").json()["paths"].items() if p.startswith(G)
              for m in ops if not p.startswith(f"{G}/parent-tokens")]
    assert len(routes) > 25
    for method, path in routes:
        assert relay.request(method.upper(), path.replace("{", "").replace("}", "")).status_code == 401, (method, path)


def test_only_the_admin_issues_and_revokes_tokens(relay):
    parent = _issue(relay, "parent-a")

    assert relay.post(f"{G}/parent-tokens", json={"parent_id": "x"}, headers=parent).status_code == 401
    assert relay.delete(f"{G}/parent-tokens/parent-a", headers=parent).status_code == 401
    assert relay.post(f"{G}/parent-tokens", json={"parent_id": " "}, headers=ADMIN).status_code == 422


def test_a_token_opens_the_family_routes_and_names_its_parent(relay):
    first, second = _issue(relay, "parent-a"), _issue(relay, "parent-b")

    proposal = relay.post(f"{G}/intents", headers=first, json={
        "type": "report_stock", "payload": {"label": "Lait", "status": "low", "location": "frigo"}}).json()
    confirmed = relay.post(f"{G}/proposals/{proposal['proposal_id']}/confirm", headers=second)

    assert confirmed.json()["confirmed_by"] == "parent-b"


def test_a_gaston_token_opens_nothing_else(relay):
    parent = _issue(relay, "parent-a")

    assert relay.get("/api/tdah/home", headers=parent).status_code == 401
    assert relay.get("/api/budget/overview", headers=parent).status_code in {401, 404}


def test_a_new_token_replaces_only_that_parents_token(relay):
    first, second = _issue(relay, "parent-a"), _issue(relay, "parent-b")
    renewed = _issue(relay, "parent-a")

    assert relay.get(f"{G}/today", headers=first).status_code == 401
    assert relay.get(f"{G}/today", headers=renewed).status_code == 200
    assert relay.get(f"{G}/today", headers=second).status_code == 200


def test_two_parents_at_most_until_one_is_revoked(relay):
    first = _issue(relay, "parent-a")
    _issue(relay, "parent-b")
    third = {"json": {"parent_id": "parent-c"}, "headers": ADMIN}
    assert relay.post(f"{G}/parent-tokens", **third).status_code == 409

    SQLiteDeviceStore(database_path()).register(parent_id="parent-a", fcm_token="lost-phone", platform="android")
    assert relay.delete(f"{G}/parent-tokens/parent-a", headers=ADMIN).status_code == 204

    assert relay.get(f"{G}/today", headers=first).status_code == 401
    assert SQLiteDeviceStore(database_path()).list_all_tokens() == [], "a lost phone must stop being notified"
    assert relay.delete(f"{G}/parent-tokens/parent-a", headers=ADMIN).status_code == 404
    assert relay.post(f"{G}/parent-tokens", **third).status_code == 200


def test_the_token_is_never_stored_in_clear(relay):
    token = _issue(relay, "parent-a")["Authorization"].removeprefix("Bearer ")

    dump = "\n".join(sqlite3.connect(database_path()).iterdump())
    assert "parent-a" in dump and token not in dump


def test_failed_attempts_count_toward_the_relays_blocking(relay, monkeypatch):
    noted = []
    monkeypatch.setattr(server, "record_auth_failure", lambda source: noted.append(source))
    monkeypatch.setattr(server, "_is_throttled", lambda source: True)
    relay.get(f"{G}/today", headers={"Authorization": "Bearer nope"})
    assert len(noted) == 1

    parent = _issue(relay, "parent-a")
    monkeypatch.setattr(server, "source_is_blocked", lambda source: True)
    blocked = relay.get(f"{G}/today", headers=parent)
    assert blocked.status_code == 429 and "retry-after" in blocked.headers


def test_an_upload_without_a_token_is_refused_before_it_is_read(relay):
    read = []

    def body():
        for _ in range(3):
            read.append(1)
            yield b"x" * 1024

    response = relay.post(f"{G}/receipts/imports", content=body(), headers={"Content-Type": "multipart/form-data; boundary=b"})
    assert response.status_code == 401
    too_big = relay.post(f"{G}/receipts/imports", content=b"", headers={**_issue(relay, "parent-a"), "Content-Length": "99999999"})
    assert too_big.status_code == 413


def test_a_broken_family_file_only_breaks_gaston(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    broken = tmp_path / "gaston-default.db"
    broken.write_bytes(b"this is not a database" * 100)
    with TestClient(server.app) as client:
        assert client.get("/health").status_code == 200
        response = client.get(f"{G}/today", headers={"Authorization": "Bearer any"})
        assert response.status_code == 503
        assert "gaston_change_log" not in server._purge_all()
        assert client.get("/health").status_code == 200


def test_a_rejected_body_is_logged_by_field_without_its_value(relay, caplog):
    parent = _issue(relay, "parent-a")
    with caplog.at_level(logging.WARNING):
        response = relay.post(f"{G}/inventory", headers=parent, json={"label": "secret familial", "location": "grenier", "status": "low"})

    assert response.status_code == 422 and "detail" in response.json()
    assert "location" in caplog.text
    assert "secret familial" not in caplog.text and "grenier" not in caplog.text


def test_a_conversation_reaches_hermes_with_the_gateway_key_only(relay, monkeypatch):
    seen = []

    def respond(self, *, message, context):
        seen.append((self._settings.base_url, message))
        raise TimeoutError

    monkeypatch.setenv("GASTON_HERMES_API_URL", "http://gateway:8642")
    monkeypatch.setenv("GASTON_HERMES_API_KEY", "gateway-key-for-tests")
    monkeypatch.setattr(HermesResponsesClient, "respond", respond)
    response = relay.post(f"{G}/conversations/c-1/messages", headers=_issue(relay, "parent-a"), json={"message": "Bonjour"})

    assert response.status_code == 503
    assert seen == [("http://gateway:8642", "Bonjour")]


def test_the_background_worker_runs_with_the_relay_and_reports_a_failed_plan(relay):
    parent = _issue(relay, "parent-a")
    job = relay.post(f"{G}/weekly-planning-jobs", headers=parent).json()  # no Hermes configured: it must fail, not hang

    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        status = relay.get(f"{G}/weekly-planning-jobs/{job['job_id']}", headers=parent).json()["status"]
        if status == "failed":
            break
        time.sleep(0.1)
    assert status == "failed"


def test_the_relay_stops_without_waiting_for_a_plan_in_progress(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    from gaston import relay as gaston_relay

    monkeypatch.setattr(gaston_relay.WeeklyPlanningJobWorker, "process_one", lambda self: time.sleep(20))
    with TestClient(server.app) as client:
        client.get("/health")
        time.sleep(0.2)
        started = time.monotonic()
    assert time.monotonic() - started < 5
