"""/api/story/* on the relay (SPEC-ecriture-hermes §5.2, §6): a dedicated token that opens nothing else."""
import json
import time

import database
import pytest
import server
from fastapi.testclient import TestClient
from story import relay

ADMIN = {"Authorization": "Bearer admin-test"}
ANSWER = json.dumps({"reply": "Oui.", "question": "Et après ?", "leads": ["a"], "warnings": [], "core_ready": False,
                     "notes": [{"kind": "rule", "content": "La nuit", "quote": "la nuit"}],
                     "proposals": [{"kind": "rule", "content": "Toujours"}]}, ensure_ascii=False)


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("STORY_DB_PATH", str(tmp_path / "stories.db"))
    monkeypatch.setenv("MOBILE_RELAY_ADMIN_TOKEN", "admin-test")
    monkeypatch.setenv("HERMES_PROFILE_TOKENS", json.dumps({"john": "john-test"}))
    monkeypatch.setattr(relay, "agent", lambda: lambda request: ANSWER)
    with TestClient(server.app) as client:
        yield client


@pytest.fixture
def auth(client):
    return {"Authorization": "Bearer " + client.post("/api/story/app-token", headers=ADMIN).json()["token"]}


@pytest.fixture
def story(client, auth):
    drop = client.post("/api/story/ideas", headers=auth, json={"text": "un train, la nuit", "source": "voice", "client_id": "d"}).json()
    return client.post(f"/api/story/ideas/{drop['id']}/file", headers=auth, json={"story_id": None}).json()["story_id"]


def answered(client, auth, story):
    for _ in range(200):
        book = client.get(f"/api/story/stories/{story}", headers=auth).json()
        if book["turns"] and book["turns"][-1]["status"] != "pending":
            return book
        time.sleep(0.01)
    pytest.fail("still pending")


def test_only_the_admin_issues_the_token(client):
    assert client.post("/api/story/app-token").status_code == 401
    assert client.post("/api/story/app-token", headers={"Authorization": "Bearer john-test"}).status_code == 401


def test_every_route_needs_the_app_token(client, auth, monkeypatch):
    monkeypatch.setattr(server, "source_is_blocked", lambda source: False)  # so many refusals would block us
    assert len(relay._ROUTES) >= 15
    for method, path, *_ in relay._ROUTES:
        for headers in ({}, ADMIN, {"Authorization": "Bearer john-test"}):
            assert client.request(method, relay.PREFIX + path, json={}, headers=headers).status_code == 401, path


def test_too_many_wrong_tokens_block_the_source(client):
    codes = [client.get("/api/story/stories").status_code for _ in range(30)]
    assert codes[0] == 401 and codes[-1] == 429


def test_the_app_token_opens_nothing_else(client, auth):
    for path in ("/api/tdah/home", "/api/budget/summary"):
        assert client.get(path, headers=auth).status_code == 401


def test_an_idea_becomes_a_developed_story(client, auth, story):
    assert client.get("/api/story/ideas", headers=auth).json() == {"ideas": []}
    sent = client.post(f"/api/story/stories/{story}/turns", headers=auth, json={"text": "", "client_id": "t"})
    assert sent.status_code == 202
    book = answered(client, auth, story)
    assert [e["quote"] for e in book["entries"]] == ["la nuit"]
    listed = client.get("/api/story/stories", headers=auth).json()["stories"]
    assert (listed[0]["id"], listed[0]["question"]) == (story, "Et après ?")
    kept = client.post(f"/api/story/stories/{story}/proposals/{book['proposals'][0]['id']}", headers=auth, json={"accepted": True})
    group = kept.json()["change_group"]
    assert client.post(f"/api/story/stories/{story}/undo/{group}", headers=auth).status_code == 200
    again = client.post(f"/api/story/stories/{story}/undo/{group}", headers=auth)
    assert (again.status_code, again.json()["error_code"]) == (409, "STORY_UNDO_REFUSED")


def test_open_paths_are_linked_from_the_app(client, auth, story):
    base = f"/api/story/stories/{story}"
    client.patch(base, headers=auth, json={"format": "game", "target": 2})
    first = client.post(base + "/scenes", headers=auth, json={"title": "A", "choices": [{"label": "x", "to": "Nulle part"}]}).json()["id"]
    assert client.post(base + "/links", headers=auth, json={"to": "Nulle part", "scene_id": first}).status_code == 200
    progress = client.get(base, headers=auth).json()["progress"]
    assert (progress["paths"], progress["paths_closed"], progress["target"]) == (1, 1, 2)
    for body in ({"to": "Nulle part", "scene_id": first}, {"to": "x"}, {"to": 1, "scene_id": first}):
        assert client.post(base + "/links", headers=auth, json=body).status_code == 400


def test_the_notebook_is_edited_by_hand(client, auth, story):
    base = f"/api/story/stories/{story}"
    assert client.patch(base, headers=auth, json={"format": "film"}).status_code == 200
    entry = client.post(base + "/entries", headers=auth, json={"kind": "place", "content": "Le quai"}).json()["id"]
    assert client.patch(f"{base}/entries/{entry}", headers=auth, json={"content": "La gare"}).status_code == 200
    one, two = (client.post(base + "/scenes", headers=auth, json={"title": t}).json()["id"] for t in "AB")
    assert client.patch(f"{base}/scenes/{one}", headers=auth, json={"act": 2}).status_code == 200
    assert client.put(base + "/scenes/order", headers=auth, json={"ids": [two, one]}).status_code == 200
    book = client.get(base, headers=auth).json()
    assert [(s["title"], s["act"]) for s in book["scenes"]] == [("B", None), ("A", 2)]
    assert client.delete(f"{base}/scenes/{one}", headers=auth).status_code == 200
    assert client.delete(f"{base}/entries/{entry}", headers=auth).status_code == 200
    assert client.delete(base, headers=auth).status_code == 200
    gone = client.get(base, headers=auth)
    assert (gone.status_code, gone.json()["error_code"]) == (404, "STORY_NOT_FOUND")


def test_a_sheet_is_made_corrected_and_removed_from_the_app(client, auth, story):
    base = f"/api/story/stories/{story}"
    made = client.post(base + "/sheets", headers=auth, json={"kind": "place", "title": "Le quai", "boxes": {"size": "Long"}})
    assert made.status_code == 201
    one = f"{base}/sheets/{made.json()['id']}"
    assert client.patch(one, headers=auth, json={"boxes": {"size": "Court"}}).status_code == 200
    assert client.patch(one, headers=auth, json={"kind": "character"}).status_code == 400
    assert client.get(base, headers=auth).json()["sheets"][0]["boxes"] == {"size": "Court"}
    assert client.delete(one, headers=auth).status_code == 200
    assert client.get(base, headers=auth).json()["sheets"] == []


@pytest.mark.parametrize("body", [{}, {"text": 3}, {"text": "x", "other": 1}, {"text": "x", "client_id": 3}, {"text": "x" * 20_001}])
def test_a_wrong_body_is_named_without_quoting_it(client, auth, story, body):
    answer = client.post(f"/api/story/stories/{story}/turns", headers=auth, json=body)
    assert (answer.status_code, answer.json()["error_code"]) == (400, "INVALID_ARGUMENTS")
    assert "xxxx" not in answer.text


def test_a_broken_story_file_leaves_the_relay_running(client, auth, tmp_path, monkeypatch):
    broken = tmp_path / "broken.db"
    broken.write_bytes(b"not a database" * 100)
    monkeypatch.setenv("STORY_DB_PATH", str(broken))
    answer = client.get("/api/story/stories", headers=auth)
    assert (answer.status_code, answer.json()["error_code"]) == (503, "STORY_UNAVAILABLE")
    assert client.get("/health").status_code == 200
    server._purge_all()


def test_logs_never_hold_the_text(client, auth, story, caplog):
    caplog.set_level("DEBUG")
    client.post(f"/api/story/stories/{story}/turns", headers=auth, json={"text": "MOTSECRET la nuit"})
    answered(client, auth, story)
    assert "outcome=ok" in caplog.text
    assert "MOTSECRET" not in caplog.text and "Et après" not in caplog.text


def test_a_change_through_the_story_is_prepared_then_applied(client, auth, story):
    made = client.post(f"/api/story/stories/{story}/revisions", headers=auth, json={"text": "Plus de train.", "client_id": "r"})
    assert made.status_code == 202
    for _ in range(200):
        found = client.get(f"/api/story/stories/{story}", headers=auth).json()["revision"]
        if found["status"] != "pending":
            break
        time.sleep(0.01)
    assert (found["status"], found["changes"]) == ("ready", [])
    done = client.post(f"/api/story/stories/{story}/revisions/{found['id']}", headers=auth, json={"apply": []})
    assert done.status_code == 200
    assert client.get(f"/api/story/stories/{story}", headers=auth).json()["revision"] is None
