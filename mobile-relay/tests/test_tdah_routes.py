"""The TDAH app's HTTP API on the relay (/api/tdah/*, SPEC-tdah-hermes §6), behind a dedicated token that opens
nothing else. The app reads; its only writes are the person's own triage of an item and undo (actor `user`)."""
import json
from datetime import date, datetime, timedelta, timezone

import database
import pytest
import server
import tdah_tools
from fastapi.testclient import TestClient

ADMIN = {"Authorization": "Bearer admin-test"}


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("TDAH_DB_PATH", str(tmp_path / "tdah.db"))
    monkeypatch.setenv("MOBILE_RELAY_ADMIN_TOKEN", "admin-test")
    monkeypatch.setenv("HERMES_PROFILE_TOKENS", json.dumps({"tdah": "tdah-test"}))
    with TestClient(server.app) as client:
        yield client


@pytest.fixture
def auth(client):
    token = client.post("/api/tdah/app-token", headers=ADMIN).json()["token"]
    return {"Authorization": "Bearer " + token}


@pytest.fixture
def agent(client):
    """The agent's tools on the same file, to put data in as the agent would."""
    tools = tdah_tools.default_tools()

    def call(name, **args):
        return tools.call("tdah", name, args)
    return call


def day(offset):
    return (date.today() + timedelta(days=offset)).isoformat()


def test_only_the_admin_issues_the_app_token(client):
    assert client.post("/api/tdah/app-token").status_code == 401
    assert client.post("/api/tdah/app-token", headers={"Authorization": "Bearer tdah-test"}).status_code == 401


def test_every_route_needs_the_app_token(client, auth):
    for path in ("/api/tdah/home", "/api/tdah/items", "/api/tdah/captures"):
        assert client.get(path).status_code == 401
        assert client.get(path, headers=ADMIN).status_code == 401
        assert client.get(path, headers={"Authorization": "Bearer tdah-test"}).status_code == 401
        assert client.get(path, headers=auth).status_code == 200


def test_the_app_token_opens_nothing_else(client, auth):
    assert client.get("/api/budget/summary", headers=auth).status_code == 401
    body = {"jsonrpc": "2.0", "id": 1, "method": "tools/list", "params": {}}
    assert client.post("/mcp", json=body, headers=auth).status_code == 401


def test_home_when_nothing_was_dropped_yet(client, auth):
    assert client.get("/api/tdah/home", headers=auth).json() == {
        "next_action": None, "to_triage": 0, "deadlines": [], "uncertain_deadlines": []}


def test_home_shows_the_next_action_with_its_item_and_reason(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage", due_at=day(3))["id"]
    agent("tdah_set_next_action", item_id=item_id, reason="C'est le plus proche")
    home = client.get("/api/tdah/home", headers=auth).json()
    assert home["next_action"]["reason"] == "C'est le plus proche"
    assert home["next_action"]["chosen_by"] == "agent"
    assert home["next_action"]["item"]["title"] == "Appeler le garage"


def test_home_drops_a_next_action_whose_item_is_no_longer_open_and_brings_it_back_on_undo(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    agent("tdah_set_next_action", item_id=item_id, reason="C'est le plus proche")
    receipt = client.post(f"/api/tdah/items/{item_id}/state", headers=auth,
                          json={"state": "postponed", "postponed_until": day(1)}).json()
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"] is None
    undone = client.post(f"/api/tdah/undo/{receipt['change_group_id']}", headers=auth)
    assert undone.status_code == 200, undone.text
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"]["item"]["title"] == "Appeler le garage"


def test_home_counts_the_captures_still_to_triage(client, auth, agent):
    agent("tdah_add_capture", source="text", raw_text="un")
    kept = agent("tdah_add_capture", source="voice", raw_text="deux")["id"]
    agent("tdah_add_capture", source="text", raw_text="trois")
    agent("tdah_update_capture", id=kept, status="kept")
    assert client.get("/api/tdah/home", headers=auth).json()["to_triage"] == 2


def test_home_lists_open_dated_items_nearest_first_late_ones_included(client, auth, agent):
    agent("tdah_create_item", kind="task", title="Plus tard", due_at=day(20))
    agent("tdah_create_item", kind="deadline", title="En retard", due_at=day(-2))
    agent("tdah_create_item", kind="task", title="Bientôt", due_at=day(1))
    done = agent("tdah_create_item", kind="task", title="Déjà fait", due_at=day(2))["id"]
    agent("tdah_update_item", id=done, state="done")
    agent("tdah_create_item", kind="idea", title="Sans date")
    titles = [i["title"] for i in client.get("/api/tdah/home", headers=auth).json()["deadlines"]]
    assert titles == ["En retard", "Bientôt", "Plus tard"]


def test_home_keeps_the_five_nearest_deadlines(client, auth, agent):
    for n in range(7):
        agent("tdah_create_item", kind="task", title=f"Tâche {n}", due_at=day(n))
    titles = [i["title"] for i in client.get("/api/tdah/home", headers=auth).json()["deadlines"]]
    assert titles == [f"Tâche {n}" for n in range(5)]


def test_home_lists_uncertain_dates_with_the_persons_words(client, auth, agent):
    agent("tdah_create_item", kind="task", title="Relancer le plombier", due_uncertain=True,
          due_hint="début de semaine prochaine")
    uncertain = client.get("/api/tdah/home", headers=auth).json()["uncertain_deadlines"]
    assert [(i["title"], i["due_hint"]) for i in uncertain] == [("Relancer le plombier", "début de semaine prochaine")]


def test_the_app_reads_each_items_reminder_null_when_none_was_asked(client, auth, agent):
    reminded = agent("tdah_create_item", kind="task", title="Appeler le garage", due_at=day(0),
                     remind_at="2026-12-17T15:00")["id"]
    agent("tdah_create_item", kind="deadline", title="Dossier", due_uncertain=True, due_hint="début de semaine")
    agent("tdah_set_next_action", item_id=reminded, reason="C'est aujourd'hui")
    items = {i["title"]: i for i in client.get("/api/tdah/items", headers=auth).json()["items"]}
    assert items["Appeler le garage"]["remind_at"] == "2026-12-17T15:00" and items["Dossier"]["remind_at"] is None
    home = client.get("/api/tdah/home", headers=auth).json()
    assert home["next_action"]["item"]["remind_at"] == "2026-12-17T15:00"
    assert home["deadlines"][0]["remind_at"] == "2026-12-17T15:00"
    assert home["uncertain_deadlines"][0]["remind_at"] is None
    assert agent("tdah_get_next_action")["next_action"]["item"]["remind_at"] == "2026-12-17T15:00"


def test_the_app_reads_each_items_duration_null_when_none_was_given(client, auth, agent):
    timed = agent("tdah_create_item", kind="task", title="Envoyer un message", due_at=day(0), duration_min=5)["id"]
    agent("tdah_create_item", kind="deadline", title="Dossier", due_uncertain=True, due_hint="début de semaine")
    agent("tdah_set_next_action", item_id=timed, reason="Un message suffit")
    items = {i["title"]: i for i in client.get("/api/tdah/items", headers=auth).json()["items"]}
    assert items["Envoyer un message"]["duration_min"] == 5 and items["Dossier"]["duration_min"] is None
    home = client.get("/api/tdah/home", headers=auth).json()
    assert home["next_action"]["item"]["duration_min"] == 5
    assert home["deadlines"][0]["duration_min"] == 5
    assert home["uncertain_deadlines"][0]["duration_min"] is None
    assert agent("tdah_get_next_action")["next_action"]["item"]["duration_min"] == 5


def test_home_shows_the_alternatives_with_their_item_rows_and_reasons_in_order(client, auth, agent):
    first = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    second = agent("tdah_create_item", kind="task", title="Envoyer le dossier", duration_min=5)["id"]
    third = agent("tdah_create_item", kind="task", title="Ranger le bureau")["id"]
    agent("tdah_set_next_action", item_id=first, reason="Échéance vendredi.",
          alternatives=[{"item_id": third, "reason": "Puis le bureau."}, {"item_id": second, "reason": "Simple."}])
    items = {i["id"]: i for i in client.get("/api/tdah/items", headers=auth).json()["items"]}
    shown = client.get("/api/tdah/home", headers=auth).json()["next_action"]["alternatives"]
    assert shown == [{"item": items[third], "reason": "Puis le bureau."}, {"item": items[second], "reason": "Simple."}]


def test_home_keeps_only_alternatives_still_open_tasks_and_writes_nothing(client, auth, agent):
    first = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    second = agent("tdah_create_item", kind="task", title="Envoyer le dossier")["id"]
    third = agent("tdah_create_item", kind="task", title="Ranger le bureau")["id"]
    agent("tdah_set_next_action", item_id=first, reason="Échéance vendredi.",
          alternatives=[{"item_id": second, "reason": "Ensuite."}, {"item_id": third, "reason": "Puis."}])
    client.post(f"/api/tdah/items/{second}/state", json={"state": "done"}, headers=auth)
    agent("tdah_update_item", id=third, kind="idea")
    changes = client.get("/api/tdah/changes", headers=auth).json()["changes"]
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"]["alternatives"] == []
    assert client.get("/api/tdah/changes", headers=auth).json()["changes"] == changes


def test_home_shows_an_open_deadline_among_the_alternatives(client, auth, agent):
    first = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    deadline = agent("tdah_create_item", kind="deadline", title="Dossier à rendre", due_at=day(4))["id"]
    agent("tdah_set_next_action", item_id=first, reason="En retard.",
          alternatives=[{"item_id": deadline, "reason": "Puis le dossier."}])
    [shown] = client.get("/api/tdah/home", headers=auth).json()["next_action"]["alternatives"]
    assert shown["item"]["id"] == deadline and shown["item"]["kind"] == "deadline"
    response = client.post("/api/tdah/next-action/choose", headers=auth, json={"item_id": deadline})
    assert response.status_code == 200, response.text


def test_home_alternatives_are_empty_when_none_were_stored(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    agent("tdah_set_next_action", item_id=item_id, reason="Seule tâche ouverte.")
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"]["alternatives"] == []
    agent("tdah_set_next_action", kind="triage", reason="On trie ?")
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"]["alternatives"] == []


def test_items_and_captures_can_be_filtered(client, auth, agent):
    agent("tdah_create_item", kind="task", title="Tâche")
    agent("tdah_create_item", kind="idea", title="Idée")
    agent("tdah_add_capture", source="text", raw_text="brut")
    assert [i["title"] for i in client.get("/api/tdah/items?kind=idea", headers=auth).json()["items"]] == ["Idée"]
    assert len(client.get("/api/tdah/items?state=open", headers=auth).json()["items"]) == 2
    assert len(client.get("/api/tdah/captures?status=new", headers=auth).json()["captures"]) == 1
    assert client.get("/api/tdah/items?state=lost", headers=auth).status_code == 400


def test_the_app_reads_the_group_names_its_items_point_to(client, auth, agent):
    assert client.get("/api/tdah/groups").status_code == 401
    assert client.get("/api/tdah/groups", headers={"Authorization": "Bearer tdah-test"}).status_code == 401
    item_id = agent("tdah_create_item", kind="task", title="Appeler la mutuelle")["id"]
    agent("tdah_group_items", item_ids=[item_id], group_name="Paperasse santé")
    [group] = client.get("/api/tdah/groups", headers=auth).json()["groups"]
    [item] = client.get("/api/tdah/items", headers=auth).json()["items"]
    assert group["name"] == "Paperasse santé" and item["group_id"] == group["id"]


def test_the_person_can_postpone_without_a_reason(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    response = client.post(f"/api/tdah/items/{item_id}/state", headers=auth,
                           json={"state": "postponed", "postponed_until": day(7)})
    assert response.status_code == 200
    item = agent("tdah_list_items", state="postponed")["items"][0]
    assert item["state_reason"] is None and item["postponed_until"] == day(7)


def test_the_persons_triage_is_recorded_as_theirs_and_can_be_undone(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    receipt = client.post(f"/api/tdah/items/{item_id}/state", headers=auth,
                          json={"state": "abandoned", "reason": "Plus utile"}).json()
    store = tdah_tools.default_tools().store
    assert store.changes(receipt["change_group_id"])[0]["actor"] == "user"
    assert store.get("item", item_id)["state_reason"] == "Plus utile"
    assert client.post(f"/api/tdah/undo/{receipt['change_group_id']}", headers=auth).status_code == 200
    assert store.get("item", item_id)["state"] == "open"


def test_the_triage_route_changes_only_the_state(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    response = client.post(f"/api/tdah/items/{item_id}/state", headers=auth, json={"state": "done", "title": "x"})
    assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS"


def test_the_person_delegates_to_someone_named_and_can_undo_it(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    agent("tdah_set_next_action", item_id=item_id, reason="C'est le plus proche")
    response = client.post(f"/api/tdah/items/{item_id}/state", headers=auth,
                           json={"state": "delegated", "delegated_to": "Léa", "reason": "Elle passe devant"})
    assert response.status_code == 200, response.text
    item = agent("tdah_list_items", state="delegated")["items"][0]
    assert item["delegated_to"] == "Léa" and item["state_reason"] == "Elle passe devant"
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"] is None
    assert client.post(f"/api/tdah/undo/{response.json()['change_group_id']}", headers=auth).status_code == 200
    assert agent("tdah_list_items", state="open")["items"][0]["delegated_to"] is None
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"]["item"]["title"] == "Appeler le garage"


def test_delegating_without_saying_to_whom_is_refused(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    for body in ({"state": "delegated"}, {"state": "delegated", "delegated_to": " "}):
        response = client.post(f"/api/tdah/items/{item_id}/state", headers=auth, json=body)
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS"


def test_the_person_picks_a_day_for_an_uncertain_date_and_can_undo_it(client, auth, agent):
    item_id = agent("tdah_create_item", kind="deadline", title="Dossier", due_uncertain=True,
                    due_hint="début de semaine prochaine")["id"]
    response = client.post(f"/api/tdah/items/{item_id}/due", headers=auth, json={"due_at": day(4)})
    assert response.status_code == 200, response.text
    store = tdah_tools.default_tools().store
    [change] = store.changes(response.json()["change_group_id"])
    assert change["actor"] == "user"
    home = client.get("/api/tdah/home", headers=auth).json()
    assert home["uncertain_deadlines"] == [] and home["deadlines"][0]["due_hint"] == "début de semaine prochaine"
    assert client.post(f"/api/tdah/undo/{response.json()['change_group_id']}", headers=auth).status_code == 200
    assert client.get("/api/tdah/home", headers=auth).json()["uncertain_deadlines"][0]["id"] == item_id


def test_the_day_route_takes_only_a_real_day(client, auth, agent):
    item_id = agent("tdah_create_item", kind="deadline", title="Dossier", due_uncertain=True, due_hint="bientôt")["id"]
    for body in ({}, {"due_at": "2026-02-30"}, {"due_at": day(1), "due_uncertain": True}, {"due_at": day(1), "item_id": "x"},
                 {"due_at": day(1) + "T10:00"}):
        response = client.post(f"/api/tdah/items/{item_id}/due", headers=auth, json=body)
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS", body
    assert client.post("/api/tdah/items/nope/due", headers=auth, json={"due_at": day(1)}).status_code == 404
    assert client.post(f"/api/tdah/items/{item_id}/due", json={"due_at": day(1)}).status_code == 401
    assert agent("tdah_list_items")["items"][0]["due_uncertain"] == 1


def test_the_person_chooses_another_next_action_among_the_alternatives_and_can_undo_it(client, auth, agent):
    first = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    second = agent("tdah_create_item", kind="task", title="Envoyer le dossier")["id"]
    agent("tdah_set_next_action", item_id=first, reason="Échéance vendredi.",
          alternatives=[{"item_id": second, "reason": "Un message suffit."}])
    response = client.post("/api/tdah/next-action/choose", headers=auth, json={"item_id": second})
    assert response.status_code == 200, response.text
    shown = client.get("/api/tdah/home", headers=auth).json()["next_action"]
    assert (shown["item"]["id"], shown["reason"], shown["chosen_by"]) == (second, "Un message suffit.", "user")
    assert [(a["item"]["id"], a["reason"]) for a in shown["alternatives"]] == [(first, "Échéance vendredi.")]
    assert client.post(f"/api/tdah/undo/{response.json()['change_group_id']}", headers=auth).status_code == 200
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"]["item"]["id"] == first


def test_choosing_takes_only_a_stored_alternative(client, auth, agent):
    first = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    other = agent("tdah_create_item", kind="task", title="Autre")["id"]
    agent("tdah_set_next_action", item_id=first, reason="Échéance vendredi.")
    for body in ({"item_id": other}, {"item_id": first}, {}, {"item_id": other, "reason": "x"}):
        response = client.post("/api/tdah/next-action/choose", headers=auth, json=body)
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS", body
    assert client.post("/api/tdah/next-action/choose", json={"item_id": other}).status_code == 401
    assert client.get("/api/tdah/home", headers=auth).json()["next_action"]["item"]["id"] == first


def test_a_queued_gesture_applies_when_the_item_did_not_change_since_it_was_read(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    read = client.get("/api/tdah/items", headers=auth).json()["items"][0]["updated_at"]
    response = client.post(f"/api/tdah/items/{item_id}/state", headers=auth,
                           json={"state": "done", "expected_updated_at": read})
    assert response.status_code == 200, response.text
    assert agent("tdah_list_items")["items"][0]["state"] == "done"


def test_a_queued_gesture_on_an_item_changed_since_is_refused_and_writes_nothing(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    agent("tdah_set_next_action", item_id=item_id, reason="C'est le plus proche")
    read = client.get("/api/tdah/home", headers=auth).json()["next_action"]["item"]["updated_at"]
    tdah_tools.default_tools().store._clock = lambda: datetime.now(timezone.utc) + timedelta(seconds=1)
    agent("tdah_update_item", id=item_id, state="postponed", state_reason="Demain", postponed_until=day(1))
    changes = client.get("/api/tdah/changes", headers=auth).json()["changes"]
    response = client.post(f"/api/tdah/items/{item_id}/state", headers=auth,
                           json={"state": "done", "expected_updated_at": read})
    assert response.status_code == 409
    assert response.json() == {"error_code": "INVALID_ARGUMENTS", "changed": True,
                               "message": "the item changed since it was read"}
    assert agent("tdah_list_items")["items"][0]["state"] == "postponed"
    assert client.get("/api/tdah/changes", headers=auth).json()["changes"] == changes


def test_the_expected_updated_at_is_a_string(client, auth, agent):
    item_id = agent("tdah_create_item", kind="task", title="Appeler le garage")["id"]
    for expected in (None, 12, ["x"]):
        response = client.post(f"/api/tdah/items/{item_id}/state", headers=auth,
                               json={"state": "done", "expected_updated_at": expected})
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS", expected
    assert agent("tdah_list_items")["items"][0]["state"] == "open"


def test_errors_are_normalised(client, auth):
    response = client.post("/api/tdah/items/nope/state", headers=auth, json={"state": "done"})
    assert response.status_code == 404 and response.json()["error_code"] == "TDAH_NOT_FOUND"
    response = client.post("/api/tdah/undo/nope", headers=auth)
    assert response.status_code == 409 and response.json()["error_code"] == "TDAH_UNDO_REFUSED"


def test_recent_change_groups_for_receipts_newest_first(client, auth, agent):
    capture = agent("tdah_add_capture", source="text", raw_text="garage et semis")
    first = agent("tdah_create_item", kind="task", title="Appeler le garage", capture_id=capture["id"])
    agent("tdah_update_capture", id=capture["id"], status="processed")
    client.post(f"/api/tdah/undo/{first['change_group_id']}", headers=auth)
    changes = client.get("/api/tdah/changes", headers=auth).json()["changes"]
    assert [c["counts"] for c in changes] == [{"capture": {"update": 1}}, {"item": {"insert": 1}},
                                              {"capture": {"insert": 1}}]
    assert changes[1]["actor"] == "agent" and changes[1]["undone"] is True
    assert changes[1]["titles"] == ["Appeler le garage"] and changes[0]["titles"] == []
    since = changes[0]["created_at"]
    assert [c["change_group_id"] for c in client.get(f"/api/tdah/changes?since={since}", headers=auth)
            .json()["changes"]] == [changes[0]["change_group_id"]]
    assert client.get("/api/tdah/changes?limit=0", headers=auth).status_code == 400


# ── Photos (issue #61) ───────────────────────────────────────────────────────

JPEG = b"\xff\xd8\xff\xe0" + b"\x00" * 64


def post_photo(client, headers, data=JPEG, mime="image/jpeg"):
    return client.post("/api/tdah/photos", content=data, headers={**headers, "Content-Type": mime})


def test_the_app_stores_a_photo_and_gets_a_ref_the_agent_can_use(client, auth, agent):
    response = post_photo(client, auth)
    assert response.status_code == 201
    ref = response.json()["file_ref"]
    receipt = agent("tdah_add_capture_with_items", source="photo", file_ref=ref,
                    items=[{"kind": "task", "title": "Renouveler la carte d'identité"}])
    assert client.get("/api/tdah/captures", headers=auth).json()["captures"][0]["file_ref"] == ref
    assert client.post(f"/api/tdah/undo/{receipt['change_group_id']}", headers=auth).status_code == 200
    assert not tdah_tools.default_tools().photos.exists(ref)


def test_storing_a_photo_needs_the_app_token(client, auth):
    assert post_photo(client, {}).status_code == 401
    assert post_photo(client, ADMIN).status_code == 401
    assert post_photo(client, {"Authorization": "Bearer tdah-test"}).status_code == 401


def test_only_an_image_within_the_limit_is_stored(client, auth):
    for data, mime in ((b"%PDF-1.7", "application/pdf"), (b"<html>", "image/jpeg"), (b"", "image/jpeg")):
        response = post_photo(client, auth, data, mime)
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS"
    too_big = post_photo(client, auth, JPEG + b"\x00" * (10 * 1024 * 1024))
    assert too_big.status_code == 413 and too_big.json()["error_code"] == "INVALID_ARGUMENTS"


# ── Projects and missions (T-24, issue #71) ──────────────────────────────────

MISSION_PATHS = ("/api/tdah/projects", "/api/tdah/projects/{project}", "/api/tdah/missions/{mission}")


def new_mission(agent):
    project_id = agent("tdah_upsert_project", title="Lettre au bailleur", kind="digital",
                       outcome="Une lettre prête à envoyer")["id"]
    mission_id = agent("tdah_create_mission", project_id=project_id, goal="Rédiger la lettre")["id"]
    return project_id, mission_id


def test_the_app_reads_projects_as_the_agent_does(client, auth, agent):
    project_id, mission_id = new_mission(agent)
    agent("tdah_upsert_project", title="Bureau", kind="real_world", steps=[{"title": "Vider", "state": "done"},
                                                                          {"title": "Trier"}])
    listed = client.get("/api/tdah/projects", headers=auth).json()
    assert listed == agent("tdah_list_projects")
    assert [p["title"] for p in listed["projects"]] == ["Lettre au bailleur", "Bureau"]
    assert listed["projects"][1]["steps_done"] == 1 and listed["projects"][1]["steps_total"] == 2
    filtered = client.get("/api/tdah/projects?kind=real_world&state=exploring", headers=auth).json()
    assert [p["title"] for p in filtered["projects"]] == ["Bureau"]
    bad = client.get("/api/tdah/projects?kind=nope", headers=auth)
    assert bad.status_code == 400 and bad.json()["error_code"] == "INVALID_ARGUMENTS"


def test_the_app_reads_one_project_and_one_mission(client, auth, agent):
    project_id, mission_id = new_mission(agent)
    project = client.get(f"/api/tdah/projects/{project_id}", headers=auth).json()
    assert project == {"project": agent("tdah_list_projects")["projects"][0]}
    assert [m["id"] for m in project["project"]["missions"]] == [mission_id]
    assert project["project"]["missions"][0]["has_document"] is False
    found = client.get(f"/api/tdah/missions/{mission_id}", headers=auth).json()
    assert found == agent("tdah_get_mission", mission_id=mission_id)
    assert found["mission"]["authorisations"] == [] and found["mission"]["document"] is None


def test_an_unknown_project_or_mission_is_not_found(client, auth):
    for path in ("/api/tdah/projects/nope", "/api/tdah/missions/nope"):
        response = client.get(path, headers=auth)
        assert response.status_code == 404 and response.json()["error_code"] == "TDAH_NOT_FOUND"


def test_project_and_mission_reads_need_the_app_token(client, auth, agent):
    project_id, mission_id = new_mission(agent)
    for template in MISSION_PATHS:
        path = template.format(project=project_id, mission=mission_id)
        assert client.get(path).status_code == 401
        assert client.get(path, headers=ADMIN).status_code == 401
        assert client.get(path, headers={"Authorization": "Bearer tdah-test"}).status_code == 401
        assert client.get(path, headers=auth).status_code == 200


def grant(client, auth, mission_id, capability="document.write", **extra):
    return client.post(f"/api/tdah/missions/{mission_id}/authorisations", headers=auth,
                       json={"capability": capability, **extra})


def test_the_person_grants_an_authorisation_and_can_undo_it(client, auth, agent):
    _, mission_id = new_mission(agent)
    response = grant(client, auth, mission_id, scope={"folder": "lettres"})
    assert response.status_code == 200
    receipt = response.json()
    assert receipt["change_group_id"] and receipt["summary"] == "authorisation granted"
    assert receipt["authorisation"]["capability"] == "document.write" and receipt["authorisation"]["valid"] is True
    [row] = agent("tdah_get_mission", mission_id=mission_id)["mission"]["authorisations"]
    assert row["id"] == receipt["id"] and json.loads(row["scope"]) == {"folder": "lettres"} and row["granted_at"]
    assert client.get("/api/tdah/changes", headers=auth).json()["changes"][0]["actor"] == "user"
    assert client.post(f"/api/tdah/undo/{receipt['change_group_id']}", headers=auth).status_code == 200
    assert agent("tdah_get_mission", mission_id=mission_id)["mission"]["authorisations"] == []


def test_granting_a_valid_capability_again_answers_with_the_existing_row(client, auth, agent):
    _, mission_id = new_mission(agent)
    first = grant(client, auth, mission_id).json()
    again = grant(client, auth, mission_id).json()
    assert again["id"] == first["id"] and again["change_group_id"] is None
    assert again["authorisation"]["valid"] is True
    assert len(agent("tdah_get_mission", mission_id=mission_id)["mission"]["authorisations"]) == 1
    assert grant(client, auth, mission_id, "items.write").json()["id"] != first["id"]


def test_a_grant_needs_a_known_capability_and_mission(client, auth, agent):
    _, mission_id = new_mission(agent)
    for body in ({"capability": "web.post"}, {}, {"capability": "document.write", "scope": "all"},
                 {"capability": "document.write", "extra": 1}):
        response = client.post(f"/api/tdah/missions/{mission_id}/authorisations", headers=auth, json=body)
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS"
    response = grant(client, auth, "nope")
    assert response.status_code == 404 and response.json()["error_code"] == "TDAH_NOT_FOUND"


def test_granting_the_missing_capability_lets_the_blocked_mission_resume(client, auth, agent):
    _, mission_id = new_mission(agent)
    with pytest.raises(tdah_tools.TdahError):
        agent("tdah_write_mission_document", mission_id=mission_id, content="Madame, Monsieur")
    assert agent("tdah_get_mission", mission_id=mission_id)["mission"]["status"] == "blocked"
    receipt = grant(client, auth, mission_id).json()
    found = agent("tdah_get_mission", mission_id=mission_id)["mission"]
    assert found["status"] == "needs_decision" and found["status_reason"] == "Autorisation accordée : document.write"
    agent("tdah_report_mission_status", mission_id=mission_id, status="running", reason="Je rédige")
    assert agent("tdah_get_mission", mission_id=mission_id)["mission"]["status"] == "running"
    assert receipt["rows"] == 2


def test_granting_another_capability_leaves_a_blocked_mission_blocked(client, auth, agent):
    _, mission_id = new_mission(agent)
    with pytest.raises(tdah_tools.TdahError):
        agent("tdah_write_mission_document", mission_id=mission_id, content="Madame, Monsieur")
    grant(client, auth, mission_id, "items.write")
    found = agent("tdah_get_mission", mission_id=mission_id)["mission"]
    assert found["status"] == "blocked" and found["status_reason"] == "Autorisation manquante : document.write"


def test_undoing_the_grant_puts_the_mission_back_as_blocked(client, auth, agent):
    _, mission_id = new_mission(agent)
    with pytest.raises(tdah_tools.TdahError):
        agent("tdah_write_mission_document", mission_id=mission_id, content="Madame, Monsieur")
    receipt = grant(client, auth, mission_id).json()
    assert client.post(f"/api/tdah/undo/{receipt['change_group_id']}", headers=auth).status_code == 200
    found = agent("tdah_get_mission", mission_id=mission_id)["mission"]
    assert found["status"] == "blocked" and found["authorisations"] == []


def revoke(client, auth, mission_id, authorisation_id):
    return client.delete(f"/api/tdah/missions/{mission_id}/authorisations/{authorisation_id}", headers=auth)


def test_the_person_revokes_an_authorisation_which_stays_in_history_and_can_undo_it(client, auth, agent):
    _, mission_id = new_mission(agent)
    granted = grant(client, auth, mission_id).json()
    response = revoke(client, auth, mission_id, granted["id"])
    assert response.status_code == 200
    receipt = response.json()
    assert receipt["change_group_id"] and receipt["summary"] == "authorisation revoked"
    assert receipt["authorisation"]["valid"] is False and receipt["authorisation"]["revoked_at"]
    [row] = agent("tdah_get_mission", mission_id=mission_id)["mission"]["authorisations"]
    assert row["id"] == granted["id"] and row["valid"] is False
    assert client.get("/api/tdah/changes", headers=auth).json()["changes"][0]["actor"] == "user"
    with pytest.raises(tdah_tools.TdahError) as refused:
        agent("tdah_write_mission_document", mission_id=mission_id, content="Madame, Monsieur")
    assert refused.value.code == "TDAH_NOT_AUTHORISED"
    grant_again = grant(client, auth, mission_id).json()
    assert grant_again["id"] != granted["id"] and grant_again["change_group_id"]


def test_undoing_a_revocation_makes_the_authorisation_valid_again(client, auth, agent):
    _, mission_id = new_mission(agent)
    granted = grant(client, auth, mission_id).json()
    receipt = revoke(client, auth, mission_id, granted["id"]).json()
    assert client.post(f"/api/tdah/undo/{receipt['change_group_id']}", headers=auth).status_code == 200
    [row] = agent("tdah_get_mission", mission_id=mission_id)["mission"]["authorisations"]
    assert row["valid"] is True


def test_revoking_twice_is_idempotent(client, auth, agent):
    _, mission_id = new_mission(agent)
    granted = grant(client, auth, mission_id).json()
    first = revoke(client, auth, mission_id, granted["id"]).json()
    again = revoke(client, auth, mission_id, granted["id"])
    assert again.status_code == 200 and again.json()["change_group_id"] is None
    assert again.json()["authorisation"]["revoked_at"] == first["authorisation"]["revoked_at"]


def test_revoking_an_unknown_or_another_missions_authorisation_is_not_found(client, auth, agent):
    project_id, mission_id = new_mission(agent)
    other = agent("tdah_create_mission", project_id=project_id, goal="Autre lettre")["id"]
    granted = grant(client, auth, other).json()
    for mission, authorisation in ((mission_id, granted["id"]), (mission_id, "nope"), ("nope", granted["id"])):
        response = revoke(client, auth, mission, authorisation)
        assert response.status_code == 404 and response.json()["error_code"] == "TDAH_NOT_FOUND"
    assert agent("tdah_get_mission", mission_id=other)["mission"]["authorisations"][0]["valid"] is True


def verify(client, auth, mission_id, **body):
    return client.post(f"/api/tdah/missions/{mission_id}/verify", headers=auth, json=body)


def done_mission(client, auth, agent):
    _, mission_id = new_mission(agent)
    grant(client, auth, mission_id)
    agent("tdah_report_mission_status", mission_id=mission_id, status="done", reason="Lettre rédigée",
          result="La lettre est dans le document")
    return mission_id


def test_the_person_verifies_a_done_result_and_can_undo_it(client, auth, agent):
    mission_id = done_mission(client, auth, agent)
    response = verify(client, auth, mission_id, verified=True)
    assert response.status_code == 200
    receipt = response.json()
    assert receipt["change_group_id"] and receipt["summary"] == "result verified"
    assert agent("tdah_get_mission", mission_id=mission_id)["mission"]["result_verified"] is True
    assert client.get("/api/tdah/changes", headers=auth).json()["changes"][0]["actor"] == "user"
    with pytest.raises(tdah_tools.TdahError):
        agent("tdah_report_mission_status", mission_id=mission_id, status="running", reason="Je reprends")
    assert client.post(f"/api/tdah/undo/{receipt['change_group_id']}", headers=auth).status_code == 200
    assert agent("tdah_get_mission", mission_id=mission_id)["mission"]["result_verified"] is False


def test_the_person_can_unverify_a_result(client, auth, agent):
    mission_id = done_mission(client, auth, agent)
    verify(client, auth, mission_id, verified=True)
    response = verify(client, auth, mission_id, verified=False)
    assert response.status_code == 200 and response.json()["summary"] == "result no longer verified"
    found = agent("tdah_get_mission", mission_id=mission_id)["mission"]
    assert found["result_verified"] is False and found["status"] == "done"


def test_only_a_done_mission_with_a_result_can_be_verified(client, auth, agent):
    _, mission_id = new_mission(agent)
    response = verify(client, auth, mission_id, verified=True)
    assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS"
    assert agent("tdah_get_mission", mission_id=mission_id)["mission"]["result_verified"] is False
    response = verify(client, auth, "nope", verified=True)
    assert response.status_code == 404 and response.json()["error_code"] == "TDAH_NOT_FOUND"


def test_a_verification_takes_a_boolean_and_no_note(client, auth, agent):
    mission_id = done_mission(client, auth, agent)
    for body in ({}, {"verified": "yes"}, {"verified": True, "note": "Parfait"}):
        response = client.post(f"/api/tdah/missions/{mission_id}/verify", headers=auth, json=body)
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS"
    assert agent("tdah_get_mission", mission_id=mission_id)["mission"]["result_verified"] is False


def test_mission_writes_need_the_app_token(client, auth, agent):
    _, mission_id = new_mission(agent)
    aid = grant(client, auth, mission_id).json()["id"]
    calls = ((client.post, f"/api/tdah/missions/{mission_id}/authorisations", {"capability": "items.write"}),
             (client.delete, f"/api/tdah/missions/{mission_id}/authorisations/{aid}", None),
             (client.post, f"/api/tdah/missions/{mission_id}/verify", {"verified": False}))
    for method, path, body in calls:
        kwargs = {} if body is None else {"json": body}
        for headers in ({}, ADMIN, {"Authorization": "Bearer tdah-test"}):
            assert method(path, headers=headers, **kwargs).status_code == 401
    found = agent("tdah_get_mission", mission_id=mission_id)["mission"]
    assert [a["capability"] for a in found["authorisations"]] == ["document.write"]
    assert found["authorisations"][0]["valid"] is True


def test_undoing_a_revocation_is_refused_while_another_valid_row_holds_that_capability(client, auth, agent):
    _, mission_id = new_mission(agent)
    first = grant(client, auth, mission_id).json()
    revoked = revoke(client, auth, mission_id, first["id"]).json()
    second = grant(client, auth, mission_id).json()
    response = client.post(f"/api/tdah/undo/{revoked['change_group_id']}", headers=auth)
    assert response.status_code == 409 and response.json()["error_code"] == "TDAH_UNDO_REFUSED"
    revoke(client, auth, mission_id, second["id"])
    with pytest.raises(tdah_tools.TdahError) as refused:
        agent("tdah_write_mission_document", mission_id=mission_id, content="Madame, Monsieur")
    assert refused.value.code == "TDAH_NOT_AUTHORISED"
    assert not [a for a in agent("tdah_get_mission", mission_id=mission_id)["mission"]["authorisations"] if a["valid"]]


def test_a_missing_authorisation_is_a_403(client, auth, agent, monkeypatch):
    """Spec §6: TDAH_NOT_AUTHORISED maps to 403, here when the app's action is run by a non-person actor."""
    monkeypatch.setattr(tdah_tools, "tools_for", lambda actor: tdah_tools.TdahTools(
        tdah_tools.default_tools().store, actor="agent"))
    _, mission_id = new_mission(agent)
    response = grant(client, auth, mission_id)
    assert response.status_code == 403 and response.json()["error_code"] == "TDAH_NOT_AUTHORISED"


# ── Confirmation beyond limits (T-23): only the app confirms or rejects ──────

def propose(agent, reason="Envoyer dépasse mes limites"):
    project = agent("tdah_upsert_project", title="Lettre", kind="digital")["id"]
    mission = agent("tdah_create_mission", project_id=project, goal="Rédiger")["id"]
    tdah_tools.default_tools().store.apply("user", [tdah_tools.Op.insert("authorisation", {
        "mission_id": mission, "capability": "items.write", "granted_at": "2026-12-17T09:00:00+00:00"})])
    try:
        agent("tdah_propose_action", mission_id=mission, tool="tdah_create_item",
              arguments={"kind": "task", "title": "Envoyer"}, reason=reason)
    except tdah_tools.TdahError as error:
        return mission, error.payload["confirmation_id"]
    raise AssertionError("the proposal was not frozen")


def test_the_app_lists_the_open_pending_actions(client, auth, agent):
    mission, confirmation = propose(agent)
    [pending] = client.get("/api/tdah/pending", headers=auth).json()["pending"]
    assert pending["id"] == confirmation and pending["mission_id"] == mission
    assert pending["tool"] == "tdah_create_item" and pending["arguments"]["title"] == "Envoyer"
    assert pending["reason"] == "Envoyer dépasse mes limites" and pending["created_at"]


def test_the_person_confirms_once_with_a_receipt(client, auth, agent):
    _, confirmation = propose(agent)
    response = client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    assert response.status_code == 200 and response.json()["change_group_id"]
    assert [i["title"] for i in agent("tdah_list_items")["items"]] == ["Envoyer"]
    again = client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    assert again.status_code == 404 and again.json()["error_code"] == "TDAH_NOT_FOUND"
    assert client.get("/api/tdah/pending", headers=auth).json()["pending"] == []
    assert len(agent("tdah_list_items")["items"]) == 1


def test_a_rejected_action_can_no_longer_be_confirmed(client, auth, agent):
    _, confirmation = propose(agent)
    response = client.post(f"/api/tdah/pending/{confirmation}/reject", headers=auth)
    assert response.status_code == 200 and response.json() == {"rejected": confirmation}
    for path in (f"/api/tdah/pending/{confirmation}/reject", f"/api/tdah/confirmations/{confirmation}"):
        refused = client.post(path, headers=auth)
        assert refused.status_code == 404 and refused.json()["error_code"] == "TDAH_NOT_FOUND"
    assert agent("tdah_list_items")["items"] == []


def test_confirming_for_a_verified_mission_is_refused(client, auth, agent):
    mission, confirmation = propose(agent)
    tdah_tools.default_tools().store.apply("user", [tdah_tools.Op.update("mission", mission, {"result_verified": 1})])
    refused = client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    assert refused.status_code == 400 and refused.json()["error_code"] == "INVALID_ARGUMENTS"


def test_pending_routes_need_the_app_token(client, auth, agent):
    _, confirmation = propose(agent)
    for headers in ({}, ADMIN, {"Authorization": "Bearer tdah-test"}):
        assert client.get("/api/tdah/pending", headers=headers).status_code == 401
        assert client.post(f"/api/tdah/confirmations/{confirmation}", headers=headers).status_code == 401
        assert client.post(f"/api/tdah/pending/{confirmation}/reject", headers=headers).status_code == 401
    assert agent("tdah_list_items")["items"] == []
    assert len(client.get("/api/tdah/pending", headers=auth).json()["pending"]) == 1


def test_the_pending_list_names_the_item_the_person_confirms(client, auth, agent):
    mission, _ = propose(agent)
    item = agent("tdah_create_item", kind="task", title="Appeler le bailleur")["id"]
    try:
        agent("tdah_propose_action", mission_id=mission, tool="tdah_update_item",
              arguments={"id": item, "state": "abandoned", "state_reason": "Plus utile"}, reason="Abandonner ?")
    except tdah_tools.TdahError:
        pass
    agent("tdah_update_item", id=item, title="Appeler la propriétaire")
    created, updated = client.get("/api/tdah/pending", headers=auth).json()["pending"]
    assert created["item_title"] == "Envoyer" and updated["item_title"] == "Appeler la propriétaire"


# ── Calendar appointments: the phone writes them (issue #73) ─────────────────

EVENT = {"title": "Dentiste", "start": "2026-12-18T14:30", "end": "2026-12-18T15:00", "location": "12 rue Haute"}


def propose_event(client, auth, agent, reason="Rendez-vous chez le dentiste ?", **event):
    project = agent("tdah_upsert_project", title="Soins", kind="digital")["id"]
    mission = agent("tdah_create_mission", project_id=project, goal="Prendre rendez-vous")["id"]
    client.post(f"/api/tdah/missions/{mission}/authorisations", headers=auth, json={"capability": "calendar.write"})
    try:
        agent("tdah_propose_calendar_event", mission_id=mission, reason=reason, **{**EVENT, **event})
    except tdah_tools.TdahError as error:
        return mission, error.payload["confirmation_id"]
    raise AssertionError("the proposal was not frozen")


def test_the_pending_list_shows_the_appointment_to_confirm(client, auth, agent):
    mission, confirmation = propose_event(client, auth, agent)
    [pending] = client.get("/api/tdah/pending", headers=auth).json()["pending"]
    assert pending["id"] == confirmation and pending["mission_id"] == mission
    assert pending["tool"] == "calendar_create" and pending["reason"] == "Rendez-vous chez le dentiste ?"
    assert pending["event"] == EVENT and pending["item_title"] is None


def test_an_appointment_without_location_shows_none(client, auth, agent):
    propose_event(client, auth, agent, location=None)
    [pending] = client.get("/api/tdah/pending", headers=auth).json()["pending"]
    assert pending["event"] == {**EVENT, "location": None}


def test_confirming_an_appointment_hands_the_event_to_the_phone_once(client, auth, agent):
    mission, confirmation = propose_event(client, auth, agent)
    response = client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    assert response.status_code == 200
    body = response.json()
    assert body["event"] == EVENT and body["tool"] == "calendar_create" and body["mission_id"] == mission
    assert body["confirmation_id"] == confirmation and body["change_group_id"]
    again = client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    assert again.status_code == 404 and again.json()["error_code"] == "TDAH_NOT_FOUND"
    found = agent("tdah_get_mission", mission_id=mission)["mission"]
    assert (found["status"], found["status_reason"]) == ("running", "Rendez-vous en cours de création")


def test_confirming_an_appointment_after_revoking_calendar_write_is_a_403(client, auth, agent):
    mission, confirmation = propose_event(client, auth, agent)
    [row] = agent("tdah_get_mission", mission_id=mission)["mission"]["authorisations"]
    client.delete(f"/api/tdah/missions/{mission}/authorisations/{row['id']}", headers=auth)
    refused = client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    assert refused.status_code == 403 and refused.json()["error_code"] == "TDAH_NOT_AUTHORISED"
    assert len(client.get("/api/tdah/pending", headers=auth).json()["pending"]) == 1


def claim_event(client, auth, agent):
    mission, confirmation = propose_event(client, auth, agent)
    client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    return mission, confirmation


def test_the_phone_reports_a_created_appointment_once(client, auth, agent):
    mission, confirmation = claim_event(client, auth, agent)
    path = f"/api/tdah/calendar/{confirmation}/outcome"
    response = client.post(path, headers=auth, json={"outcome": "created"})
    assert response.status_code == 200
    body = response.json()
    assert body["outcome"] == "created" and body["confirmation_id"] == confirmation and body["change_group_id"]
    found = agent("tdah_get_mission", mission_id=mission)["mission"]
    assert (found["status"], found["status_reason"]) == ("running",
                                                         "Rendez-vous créé : Dentiste, le 18 décembre 2026 à 14 h 30")
    again = client.post(path, headers=auth, json={"outcome": "created"})
    assert again.status_code == 404 and again.json()["error_code"] == "TDAH_NOT_FOUND"


def test_a_failed_appointment_carries_the_phones_detail(client, auth, agent):
    mission, confirmation = claim_event(client, auth, agent)
    response = client.post(f"/api/tdah/calendar/{confirmation}/outcome", headers=auth,
                           json={"outcome": "failed", "detail": "Calendrier introuvable"})
    assert response.status_code == 200
    found = agent("tdah_get_mission", mission_id=mission)["mission"]
    assert (found["status"], found["status_reason"]) == ("needs_decision",
                                                         "Le rendez-vous n'a pas pu être créé : Calendrier introuvable")


def test_an_outcome_route_refuses_a_bad_body_or_an_unclaimed_proposal(client, auth, agent):
    _, confirmation = propose_event(client, auth, agent)
    path = f"/api/tdah/calendar/{confirmation}/outcome"
    refused = client.post(path, headers=auth, json={"outcome": "created"})
    assert refused.status_code == 404 and refused.json()["error_code"] == "TDAH_NOT_FOUND"
    client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    for body in ({}, {"outcome": "maybe"}, {"outcome": "created", "event_id": "42"}):
        refused = client.post(path, headers=auth, json=body)
        assert refused.status_code == 400 and refused.json()["error_code"] == "INVALID_ARGUMENTS"
    for headers in ({}, ADMIN, {"Authorization": "Bearer tdah-test"}):
        assert client.post(path, headers=headers, json={"outcome": "created"}).status_code == 401


def test_the_phone_reports_a_cancelled_appointment_after_creating_it(client, auth, agent):
    mission, confirmation = claim_event(client, auth, agent)
    path = f"/api/tdah/calendar/{confirmation}/cancelled"
    early = client.post(path, headers=auth)
    assert early.status_code == 404 and early.json()["error_code"] == "TDAH_NOT_FOUND"
    client.post(f"/api/tdah/calendar/{confirmation}/outcome", headers=auth, json={"outcome": "created"})
    response = client.post(path, headers=auth)
    assert response.status_code == 200 and response.json()["outcome"] == "cancelled"
    found = agent("tdah_get_mission", mission_id=mission)["mission"]
    assert (found["status"], found["status_reason"]) == ("needs_decision", "Rendez-vous annulé : Dentiste")
    assert client.post(path, headers=auth).status_code == 404
    for headers in ({}, ADMIN, {"Authorization": "Bearer tdah-test"}):
        assert client.post(path, headers=headers).status_code == 401


def test_an_appointment_is_rejected_like_any_proposal(client, auth, agent):
    mission, confirmation = propose_event(client, auth, agent)
    response = client.post(f"/api/tdah/pending/{confirmation}/reject", headers=auth)
    assert response.status_code == 200 and response.json() == {"rejected": confirmation}
    assert client.get("/api/tdah/pending", headers=auth).json()["pending"] == []
    refused = client.post(f"/api/tdah/confirmations/{confirmation}", headers=auth)
    assert refused.status_code == 404 and refused.json()["error_code"] == "TDAH_NOT_FOUND"
    assert agent("tdah_get_mission", mission_id=mission)["mission"]["status_reason"] == "Action refusée"


# ── Mind map of an idea (spec §12.5, #105) ───────────────────────────────────

def _idea(agent, title="Jardinage"):
    return agent("tdah_upsert_project", kind="idea", title=title)["id"]


def test_the_person_reads_the_same_map_as_the_agent(client, auth, agent):
    idea = _idea(agent)
    node = agent("tdah_add_idea_node", project_id=idea, branch="unknowns", label="Faut-il des photos ?")["node_id"]
    response = client.get(f"/api/tdah/projects/{idea}/map", headers=auth)
    assert response.status_code == 200, response.text
    assert response.json() == agent("tdah_get_idea_map", project_id=idea)
    assert response.json()["branches"][3] == {"branch": "unknowns", "label": "Inconnues",
                                              "nodes": [{"id": node, "label": "Faut-il des photos ?",
                                                         "children": []}]}
    assert client.get(f"/api/tdah/projects/{idea}/map").status_code == 401


def test_the_person_adds_renames_and_removes_nodes_each_undoable(client, auth, agent):
    idea = _idea(agent)
    added = client.post(f"/api/tdah/projects/{idea}/map/nodes", headers=auth,
                        json={"branch": "benefits", "label": " Des légumes frais "})
    assert added.status_code == 200, added.text
    assert set(added.json()) == {"node_id", "change_group_id"}
    node = added.json()["node_id"]
    child = client.post(f"/api/tdah/projects/{idea}/map/nodes", headers=auth,
                        json={"branch": "benefits", "parent_id": node, "label": "Tomates"}).json()["node_id"]
    renamed = client.patch(f"/api/tdah/map/nodes/{node}", headers=auth, json={"label": "Des légumes"})
    assert renamed.status_code == 200 and set(renamed.json()) == {"change_group_id"}
    shown = client.get(f"/api/tdah/projects/{idea}/map", headers=auth).json()["branches"][1]["nodes"]
    assert shown == [{"id": node, "label": "Des légumes", "children": [{"id": child, "label": "Tomates",
                                                                         "children": []}]}]
    changes = client.get("/api/tdah/changes", headers=auth).json()["changes"]
    assert [c["actor"] for c in changes[:3]] == ["user", "user", "user"]
    removed = client.delete(f"/api/tdah/map/nodes/{node}", headers=auth)
    assert removed.status_code == 200 and set(removed.json()) == {"change_group_id"}
    assert client.get(f"/api/tdah/projects/{idea}/map", headers=auth).json()["count"] == 0
    assert client.post(f"/api/tdah/undo/{removed.json()['change_group_id']}", headers=auth).status_code == 200
    assert client.get(f"/api/tdah/projects/{idea}/map", headers=auth).json()["branches"][1]["nodes"] == shown


def test_a_map_route_answers_the_refusal_with_its_reason(client, auth, agent):
    idea = _idea(agent)
    parent = agent("tdah_add_idea_node", project_id=idea, branch="unknowns", label="Quel budget ?")["node_id"]
    child = agent("tdah_add_idea_node", project_id=idea, branch="unknowns", label="50 €", parent_id=parent)["node_id"]
    deep = client.post(f"/api/tdah/projects/{idea}/map/nodes", headers=auth,
                       json={"branch": "unknowns", "parent_id": child, "label": "x"})
    assert deep.status_code == 400
    assert deep.json()["error_code"] == "INVALID_ARGUMENTS" and deep.json()["reason"] == "too_deep"
    for i in range(28):
        agent("tdah_add_idea_node", project_id=idea, branch="interest", label=f"Nœud {i}")
    full = client.post(f"/api/tdah/projects/{idea}/map/nodes", headers=auth, json={"branch": "interest", "label": "x"})
    assert full.status_code == 400 and full.json()["reason"] == "map_full"


def test_map_routes_take_only_their_keys_and_known_rows(client, auth, agent):
    idea = _idea(agent)
    task = agent("tdah_upsert_project", kind="real_world", title="Bureau")["id"]
    node = agent("tdah_add_idea_node", project_id=idea, branch="unknowns", label="x")["node_id"]
    nodes = f"/api/tdah/projects/{idea}/map/nodes"
    for body in ({"branch": "interest"}, {"branch": "interest", "label": "x", "project_id": task},
                 {"branch": "interest", "label": "x", "mission_id": "m"}, {"branch": "nope", "label": "x"},
                 {"branch": "interest", "label": "  "}):
        response = client.post(nodes, headers=auth, json=body)
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS", body
    for body in ({}, {"label": "x", "node_id": "y"}, {"label": ""}):
        response = client.patch(f"/api/tdah/map/nodes/{node}", headers=auth, json=body)
        assert response.status_code == 400 and response.json()["error_code"] == "INVALID_ARGUMENTS", body
    assert client.get(f"/api/tdah/projects/{task}/map", headers=auth).status_code == 400
    assert client.get("/api/tdah/projects/nope/map", headers=auth).status_code == 404
    assert client.post("/api/tdah/projects/nope/map/nodes", headers=auth,
                       json={"branch": "interest", "label": "x"}).status_code == 404
    assert client.patch("/api/tdah/map/nodes/nope", headers=auth, json={"label": "x"}).status_code == 404
    assert client.delete("/api/tdah/map/nodes/nope", headers=auth).status_code == 404
    assert client.delete(f"/api/tdah/map/nodes/{node}").status_code == 401
    assert agent("tdah_get_idea_map", project_id=idea)["count"] == 1


def test_undoing_an_add_the_person_built_on_is_refused(client, auth, agent):
    idea = _idea(agent)
    added = agent("tdah_add_idea_node", project_id=idea, branch="unknowns", label="Quel budget ?")
    client.post(f"/api/tdah/projects/{idea}/map/nodes", headers=auth,
                json={"branch": "unknowns", "parent_id": added["node_id"], "label": "50 €"})
    response = client.post(f"/api/tdah/undo/{added['change_group_id']}", headers=auth)
    assert response.status_code == 409 and response.json()["error_code"] == "TDAH_UNDO_REFUSED"
