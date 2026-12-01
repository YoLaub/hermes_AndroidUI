"""The Budget app's HTTP API on the relay (/api/budget/*), behind a dedicated budget token that opens nothing else.

The token is issued by the relay admin and stored only as a hash in budget.db; issuing a new one revokes the old.
App writes (categories, confirmations, undo) are recorded with actor `user`."""
import json

import budget_tools
import database
import pytest
import server
from budget_store import Op
from fastapi.testclient import TestClient

ADMIN = {"Authorization": "Bearer admin-test"}


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("BUDGET_DB_PATH", str(tmp_path / "budget.db"))
    monkeypatch.setenv("MOBILE_RELAY_ADMIN_TOKEN", "admin-test")
    monkeypatch.setenv("HERMES_PROFILE_TOKENS", json.dumps({"mario": "mario-test"}))
    with TestClient(server.app) as client:
        yield client


@pytest.fixture
def app_auth(client):
    token = client.post("/api/budget/app-token", headers=ADMIN).json()["token"]
    return {"Authorization": "Bearer " + token}


@pytest.fixture
def store(client):
    return budget_tools.tools_for("hermes").store


def insert(store, entity, **values):
    return store.changes(store.apply("hermes", [Op.insert(entity, values)]))[0]["entity_id"]


@pytest.fixture
def account(store):
    return insert(store, "account", name="Courant", type="checking", opening_balance=1000)


# ── Token ────────────────────────────────────────────────────────────────────

def test_only_the_admin_issues_the_budget_token(client):
    assert client.post("/api/budget/app-token").status_code == 401
    assert client.post("/api/budget/app-token", headers={"Authorization": "Bearer nope"}).status_code == 401
    token = client.post("/api/budget/app-token", headers=ADMIN).json()["token"]
    assert len(token) >= 32


def test_reads_need_a_valid_budget_token(client, app_auth):
    assert client.get("/api/budget/summary").status_code == 401
    assert client.get("/api/budget/summary", headers={"Authorization": "Bearer nope"}).status_code == 401
    assert client.get("/api/budget/summary", headers=app_auth).status_code == 200


def test_a_new_token_revokes_the_previous_one(client, app_auth):
    client.post("/api/budget/app-token", headers=ADMIN)
    assert client.get("/api/budget/summary", headers=app_auth).status_code == 401


def test_the_budget_token_opens_nothing_else(client, app_auth):
    assert client.get("/api/memory/validations", headers=app_auth).status_code == 401
    result = client.post("/mcp", headers=app_auth, json={"jsonrpc": "2.0", "id": 1, "method": "tools/list"})
    assert result.status_code == 401


def test_the_token_is_stored_only_as_a_hash(client, app_auth, tmp_path):
    raw = app_auth["Authorization"][7:].encode()
    assert raw not in (tmp_path / "budget.db").read_bytes()


# ── Reads ────────────────────────────────────────────────────────────────────

def test_summary_transactions_and_categories(client, app_auth, store, account):
    cat = insert(store, "category", name="Courses", color="#0E6B68")
    insert(store, "transactions", account_id=account, date="2026-11-08", amount=-4250, label="Carrefour",
           source="hermes", category_id=cat)
    s = client.get("/api/budget/summary", params={"month": "2026-11", "scope": "checking"}, headers=app_auth).json()
    assert s["balance"] == 1000 - 4250 and s["categories"][0]["name"] == "Courses"
    txns = client.get("/api/budget/transactions", params={"month": "2026-11", "category": cat}, headers=app_auth)
    assert [t["label"] for t in txns.json()["transactions"]] == ["Carrefour"]
    cats = client.get("/api/budget/categories", headers=app_auth).json()["categories"]
    assert [c["name"] for c in cats] == ["Courses"]


def test_bad_query_is_400(client, app_auth):
    assert client.get("/api/budget/summary", params={"month": "2026-13"}, headers=app_auth).status_code == 400
    assert client.get("/api/budget/summary", params={"scope": "credit"}, headers=app_auth).status_code == 400


# ── Category configuration (the only app writes) ─────────────────────────────

def test_create_and_patch_category_as_user(client, app_auth, store):
    created = client.post("/api/budget/categories", headers=app_auth,
                          json={"name": "Santé", "color": "#2F5FA7", "description": "Pharmacie, médecin"})
    assert created.status_code == 200
    receipt = created.json()
    assert store.changes(receipt["change_group_id"])[0]["actor"] == "user"
    patched = client.patch(f"/api/budget/categories/{receipt['id']}", headers=app_auth,
                           json={"monthly_budget": 5000, "archived": True})
    assert patched.status_code == 200
    row = store.get("category", receipt["id"])
    assert row["monthly_budget"] == 5000 and row["archived"] == 1


def test_category_errors_carry_the_code(client, app_auth):
    missing = client.patch("/api/budget/categories/nope", headers=app_auth, json={"name": "x"})
    assert missing.status_code == 404 and missing.json()["error_code"] == "BUDGET_NOT_FOUND"
    bad = client.post("/api/budget/categories", headers=app_auth, json={"name": "x", "color": "#FF0000"})
    assert bad.status_code == 400 and bad.json()["error_code"] == "INVALID_ARGUMENTS"


def test_merge_up_to_10_transactions_is_direct_from_the_app(client, app_auth, store, account):
    a = insert(store, "category", name="A", color="#0E6B68")
    b = insert(store, "category", name="B", color="#2F5FA7")
    insert(store, "transactions", account_id=account, date="2026-11-01", amount=-1, label="x", source="hermes",
           category_id=a)
    merged = client.post("/api/budget/categories/merge", headers=app_auth, json={"source_ids": [a], "target_id": b})
    assert merged.status_code == 200 and store.get("category", a) is None


def test_merge_of_more_than_10_needs_confirmation_then_runs_as_user(client, app_auth, store, account):
    a = insert(store, "category", name="A", color="#0E6B68")
    b = insert(store, "category", name="B", color="#2F5FA7")
    for i in range(11):
        insert(store, "transactions", account_id=account, date="2026-11-01", amount=-1, label=f"x{i}",
               source="hermes", category_id=a)
    refused = client.post("/api/budget/categories/merge", headers=app_auth, json={"source_ids": [a], "target_id": b})
    assert refused.status_code == 409
    body = refused.json()
    assert body["error_code"] == "BUDGET_VALIDATION_REQUIRED" and body["impact"]["rows"] == 11
    confirmed = client.post(f"/api/budget/confirmations/{body['confirmation_id']}", headers=app_auth)
    assert confirmed.status_code == 200 and store.get("category", a) is None
    assert store.changes(confirmed.json()["change_group_id"])[0]["actor"] == "user"


def test_the_app_confirms_a_validation_mario_asked_for(client, app_auth, store, account):
    mario = budget_tools.tools_for("hermes")
    rows = [{"date": "2026-11-01", "amount": -1, "label": f"x{i}"} for i in range(11)]
    with pytest.raises(budget_tools.BudgetError) as refused:
        mario.call("mario", "budget_add_transactions_from_import",
                   {"account_id": account, "source_ref": "r.csv", "rows": rows})
    confirmation = refused.value.payload["confirmation_id"]
    confirmed = client.post(f"/api/budget/confirmations/{confirmation}", headers=app_auth)
    assert confirmed.status_code == 200 and store.count("transactions") == 11
    assert store.changes(confirmed.json()["change_group_id"])[0]["actor"] == "hermes"  # Mario authored the rows


def test_undo_from_the_app(client, app_auth, store):
    group = store.apply("hermes", [Op.insert("category", {"name": "X", "color": "#0E6B68"})])
    undone = client.post(f"/api/budget/undo/{group}", headers=app_auth)
    assert undone.status_code == 200 and store.count("category") == 0
    again = client.post(f"/api/budget/undo/{group}", headers=app_auth)
    assert again.status_code == 409 and again.json()["error_code"] == "BUDGET_UNDO_REFUSED"
    assert store.changes(group)[0]["undone_by"] == "user"
