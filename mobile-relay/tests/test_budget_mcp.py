"""The budget tools are served on the relay's existing /mcp endpoint, listed and callable for `mario` only."""
import json

import database
import pytest
import server
from fastapi.testclient import TestClient


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("BUDGET_DB_PATH", str(tmp_path / "budget.db"))
    monkeypatch.setenv("MOBILE_RELAY_ADMIN_TOKEN", "admin-test")
    monkeypatch.setenv("HERMES_PROFILE_TOKENS", json.dumps({"john": "john-test", "mario": "mario-test"}))
    with TestClient(server.app) as client:
        yield client


def rpc(client, method, params=None, token="mario-test"):
    response = client.post("/mcp", headers={"Authorization": "Bearer " + token},
                           json={"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}})
    assert response.status_code == 200
    return response.json()["result"]


def names(result):
    return {tool["name"] for tool in result["tools"]}


def test_mario_sees_the_budget_tools_and_john_does_not(client):
    assert "budget_add_transaction" in names(rpc(client, "tools/list"))
    john = names(rpc(client, "tools/list", token="john-test"))
    assert not any(name.startswith("budget_") for name in john) and "mobile_control_status" in john


def test_mario_writes_and_gets_a_json_receipt(client, tmp_path):
    result = rpc(client, "tools/call", {"name": "budget_upsert_account",
                                        "arguments": {"name": "Courant", "type": "checking"}})
    assert not result.get("isError")
    receipt = json.loads(result["content"][0]["text"])
    assert receipt["rows"] == 1 and receipt["change_group_id"]
    assert (tmp_path / "budget.db").exists()


def test_errors_carry_the_normalized_code_first(client):
    result = rpc(client, "tools/call", {"name": "budget_list_categories", "arguments": {}}, token="john-test")
    assert result["isError"] and result["content"][0]["text"].startswith("PROFILE_DENIED:")
    result = rpc(client, "tools/call", {"name": "budget_update_transaction", "arguments": {"id": "x", "label": "y"}})
    assert result["isError"] and result["content"][0]["text"].startswith("BUDGET_NOT_FOUND:")


def test_validation_required_hands_back_the_confirmation_and_impact(client):
    account = json.loads(rpc(client, "tools/call", {"name": "budget_upsert_account", "arguments": {
        "name": "Courant", "type": "checking"}})["content"][0]["text"])["id"]
    rows = [{"date": "2026-11-%02d" % (i + 1), "amount": -100, "label": "x"} for i in range(11)]
    result = rpc(client, "tools/call", {"name": "budget_add_transactions_from_import", "arguments": {
        "account_id": account, "source_ref": "r.csv", "rows": rows}})
    text = result["content"][0]["text"]
    assert result["isError"] and text.startswith("BUDGET_VALIDATION_REQUIRED:")
    payload = json.loads(text.split(":", 1)[1])
    assert payload["impact"]["rows"] == 11 and payload["confirmation_id"]
