"""The TDAH tools are served on the relay's /mcp endpoint. The `tdah` profile sees and may call its own tools only
(SPEC-tdah-hermes §3: no mobile control, no other relay tool); no other profile may call them."""
import json
import logging
from datetime import datetime, timedelta, timezone

import database
import pytest
import server
import tdah_tools
from fastapi.testclient import TestClient
from tdah_store import TdahStore


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("TDAH_DB_PATH", str(tmp_path / "tdah.db"))
    monkeypatch.setenv("MOBILE_RELAY_ADMIN_TOKEN", "admin-test")
    monkeypatch.setenv("HERMES_PROFILE_TOKENS",
                       json.dumps({"john": "john-test", "mario": "mario-test", "tdah": "tdah-test"}))
    with TestClient(server.app) as client:
        yield client


def rpc(client, method, params=None, token="tdah-test"):
    response = client.post("/mcp", headers={"Authorization": "Bearer " + token},
                           json={"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}})
    assert response.status_code == 200
    return response.json()["result"]


def names(result):
    return {tool["name"] for tool in result["tools"]}


def test_tdah_sees_only_its_own_tools(client):
    assert names(rpc(client, "tools/list")) == {tool["name"] for tool in tdah_tools.TOOLS}


def test_other_profiles_do_not_see_the_tdah_tools(client):
    for token in ("john-test", "mario-test"):
        assert not any(name.startswith("tdah_") for name in names(rpc(client, "tools/list", token=token)))


def test_tdah_writes_and_gets_a_json_receipt(client, tmp_path):
    result = rpc(client, "tools/call", {"name": "tdah_add_capture", "arguments": {"source": "text", "raw_text": "x"}})
    assert not result.get("isError")
    receipt = json.loads(result["content"][0]["text"])
    assert receipt["rows"] == 1 and receipt["change_group_id"]
    assert (tmp_path / "tdah.db").exists()


def test_only_tdah_may_store_a_drop_in_one_call(client):
    arguments = {"source": "text", "raw_text": "x", "items": [{"kind": "task", "title": "Garage"}]}
    result = rpc(client, "tools/call", {"name": "tdah_add_capture_with_items", "arguments": arguments})
    assert not result.get("isError") and len(json.loads(result["content"][0]["text"])["item_ids"]) == 1
    denied = rpc(client, "tools/call", {"name": "tdah_add_capture_with_items", "arguments": arguments}, token="john-test")
    assert denied["isError"] and denied["content"][0]["text"].startswith("PROFILE_DENIED:")


@pytest.mark.parametrize("tool", ["mobile_control_status", "aether_get_status", "budget_list_categories"])
def test_tdah_may_not_call_any_other_relay_tool(client, tool):
    result = rpc(client, "tools/call", {"name": tool, "arguments": {}})
    assert result["isError"] and result["content"][0]["text"].startswith("PROFILE_DENIED:")


def test_no_other_profile_may_call_a_tdah_tool(client):
    for token in ("john-test", "mario-test"):
        result = rpc(client, "tools/call", {"name": "tdah_list_items", "arguments": {}}, token=token)
        assert result["isError"] and result["content"][0]["text"].startswith("PROFILE_DENIED:")


def test_errors_carry_the_normalized_code_first(client):
    result = rpc(client, "tools/call", {"name": "tdah_update_item", "arguments": {"id": "x", "title": "y"}})
    assert result["isError"] and result["content"][0]["text"].startswith("TDAH_NOT_FOUND:")


def test_startup_purges_the_tdah_history_past_90_days(tmp_path, monkeypatch):
    path = str(tmp_path / "tdah.db")
    old = datetime.now(timezone.utc) - timedelta(days=91)
    TdahStore(path, clock=lambda: old).apply("agent", [
        tdah_tools.Op.insert("capture", {"source": "text", "received_at": old.isoformat()})])
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("TDAH_DB_PATH", path)
    monkeypatch.setattr(tdah_tools, "_instances", {})
    with TestClient(server.app):
        pass
    assert TdahStore(path).count("change_log") == 0


def test_an_unreachable_tdah_file_does_not_stop_the_relay(tmp_path, monkeypatch, caplog):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("TDAH_DB_PATH", str(tmp_path))  # a directory: cannot be opened as SQLite
    monkeypatch.setattr(tdah_tools, "_instances", {})
    with caplog.at_level(logging.WARNING), TestClient(server.app) as client:
        assert client.get("/health").status_code == 200
    assert any("event=tdah_purge_failed" in r.getMessage() for r in caplog.records)


def test_a_mission_write_without_authorisation_is_refused_through_mcp(client):
    def tool(name, **arguments):
        return rpc(client, "tools/call", {"name": name, "arguments": arguments})
    project = json.loads(tool("tdah_upsert_project", title="Lettre", kind="digital")["content"][0]["text"])
    mission = json.loads(tool("tdah_create_mission", project_id=project["id"], goal="Rédiger")["content"][0]["text"])
    refused = tool("tdah_create_item", kind="task", title="Relire", mission_id=mission["id"])
    text = refused["content"][0]["text"]
    assert refused["isError"] and text.startswith("TDAH_NOT_AUTHORISED:") and "items.write" in text
    items = json.loads(tool("tdah_list_items")["content"][0]["text"])["items"]
    assert items == []


def call_tool(client, name, arguments, token="tdah-test"):
    return rpc(client, "tools/call", {"name": name, "arguments": arguments}, token=token)


def test_a_proposal_beyond_the_limits_answers_validation_required_with_its_confirmation_id(client):
    project = json.loads(call_tool(client, "tdah_upsert_project", {"title": "Lettre", "kind": "digital"})
                         ["content"][0]["text"])["id"]
    mission = json.loads(call_tool(client, "tdah_create_mission", {"project_id": project, "goal": "Rédiger"})
                         ["content"][0]["text"])["id"]
    tdah_tools.default_tools().store.apply("user", [tdah_tools.Op.insert("authorisation", {
        "mission_id": mission, "capability": "items.write", "granted_at": "2026-12-17T09:00:00+00:00"})])
    result = call_tool(client, "tdah_propose_action", {
        "mission_id": mission, "tool": "tdah_create_item", "arguments": {"kind": "task", "title": "Envoyer"},
        "reason": "Envoyer dépasse mes limites"})
    assert result["isError"]
    code, _, body = result["content"][0]["text"].partition(": ")
    payload = json.loads(body)
    assert code == "TDAH_VALIDATION_REQUIRED" and payload["confirmation_id"]
    assert payload["question"] == "Envoyer dépasse mes limites"
    items = json.loads(call_tool(client, "tdah_list_items", {})["content"][0]["text"])["items"]
    assert items == []


def test_the_agent_cannot_confirm_over_mcp(client):
    assert not {"app_confirm", "tdah_confirm"} & names(rpc(client, "tools/list"))
    for name in ("app_confirm", "tdah_confirm"):
        result = call_tool(client, name, {"confirmation_id": "x"})
        assert result["isError"] and result["content"][0]["text"].split(":")[0] in ("INVALID_ARGUMENTS",
                                                                                   "PROFILE_DENIED")


def test_the_agent_edits_an_idea_map_but_not_through_the_persons_actions(client):
    listed = names(rpc(client, "tools/list"))
    assert {"tdah_get_idea_map", "tdah_add_idea_node", "tdah_rename_idea_node", "tdah_remove_idea_node"} <= listed
    assert not any(name.startswith("app_") for name in listed)
    idea = json.loads(call_tool(client, "tdah_upsert_project", {"title": "Jardinage", "kind": "idea"})
                      ["content"][0]["text"])["id"]
    for name in ("app_add_idea_node", "app_get_idea_map"):
        result = call_tool(client, name, {"project_id": idea, "branch": "interest", "label": "x"})
        assert result["isError"] and result["content"][0]["text"].split(":")[0] in ("INVALID_ARGUMENTS",
                                                                                   "PROFILE_DENIED")
    parent = json.loads(call_tool(client, "tdah_add_idea_node", {"project_id": idea, "branch": "unknowns",
                                                                 "label": "Quel budget ?"})["content"][0]["text"])
    child = json.loads(call_tool(client, "tdah_add_idea_node", {"project_id": idea, "branch": "unknowns",
                                                                "label": "50 €", "parent_id": parent["node_id"]})
                       ["content"][0]["text"])
    deep = call_tool(client, "tdah_add_idea_node", {"project_id": idea, "branch": "unknowns", "label": "x",
                                                    "parent_id": child["node_id"]})
    code, _, body = deep["content"][0]["text"].partition(": ")
    assert deep["isError"] and code == "INVALID_ARGUMENTS" and json.loads(body)["reason"] == "too_deep"
