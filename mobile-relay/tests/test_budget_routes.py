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


def test_forecast_route(client, app_auth, store, account):
    insert(store, "recurring", label="Salaire", amount=250000, day_of_month=28, account_id=account)
    f = client.get("/api/budget/forecast", params={"days": 10}, headers=app_auth).json()
    assert len(f["series"]) == 11 and f["scope"] == "checking"
    assert client.get("/api/budget/forecast", params={"days": 0}, headers=app_auth).status_code == 400
    assert client.get("/api/budget/forecast").status_code == 401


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


def _mario_import(store, account, n=11):
    mario = budget_tools.tools_for("hermes")
    rows = [{"date": "2026-11-01", "amount": -100, "label": f"x{i}"} for i in range(n)]
    with pytest.raises(budget_tools.BudgetError) as refused:
        mario.call("mario", "budget_add_transactions_from_import",
                   {"account_id": account, "source_ref": "r.csv", "rows": rows})
    return refused.value.payload["confirmation_id"]


def test_pending_validations_come_from_the_relay_with_their_frozen_impact(client, app_auth, store, account):
    confirmation = _mario_import(store, account)
    pending = client.get("/api/budget/pending", headers=app_auth).json()["pending"]
    assert [p["id"] for p in pending] == [confirmation]
    item = pending[0]
    assert item["tool"] == "budget_add_transactions_from_import" and item["actor"] == "hermes"
    assert item["impact"] == {"rows": 11, "from": "2026-11-01", "to": "2026-11-01", "amount": -1100}
    assert item["question"] and item["expires_at"] > item["created_at"]
    client.post(f"/api/budget/confirmations/{confirmation}", headers=app_auth)
    assert client.get("/api/budget/pending", headers=app_auth).json()["pending"] == []


def test_rejecting_a_validation_writes_nothing_and_closes_it(client, app_auth, store, account):
    confirmation = _mario_import(store, account)
    assert client.post(f"/api/budget/pending/{confirmation}/reject", headers=app_auth).status_code == 200
    assert client.get("/api/budget/pending", headers=app_auth).json()["pending"] == []
    late = client.post(f"/api/budget/confirmations/{confirmation}", headers=app_auth)
    assert late.status_code == 404 and store.count("transactions") == 0
    again = client.post(f"/api/budget/pending/{confirmation}/reject", headers=app_auth)
    assert again.status_code == 404


def test_recent_change_groups_for_receipts(client, app_auth, store, account):
    mario = budget_tools.tools_for("hermes")
    first = mario.call("mario", "budget_add_transaction",
                       {"account_id": account, "date": "2026-11-02", "amount": -500, "label": "Pain"})
    since = store.changes(first["change_group_id"])[0]["created_at"]
    second = mario.call("mario", "budget_add_transactions_from_import", {"account_id": account, "source_ref": "t.jpg",
                        "rows": [{"date": "2026-11-03", "amount": -100, "label": "a"},
                                 {"date": "2026-11-03", "amount": -200, "label": "b"}]})
    client.post(f"/api/budget/undo/{first['change_group_id']}", headers=app_auth)
    groups = client.get("/api/budget/changes", params={"since": since}, headers=app_auth).json()["changes"]
    assert [g["change_group_id"] for g in groups] == [second["change_group_id"], first["change_group_id"]]
    assert groups[0]["actor"] == "hermes" and groups[0]["undone"] is False
    assert groups[0]["counts"] == {"transactions": {"insert": 2}} and groups[0]["amount"] == -300
    assert groups[1]["undone"] is True
    later = client.get("/api/budget/changes", params={"since": "2999-01-01T00:00:00+00:00"}, headers=app_auth)
    assert later.json()["changes"] == []
    assert client.get("/api/budget/changes", headers={"Authorization": "Bearer nope"}).status_code == 401


def test_undo_from_the_app(client, app_auth, store):
    group = store.apply("hermes", [Op.insert("category", {"name": "X", "color": "#0E6B68"})])
    undone = client.post(f"/api/budget/undo/{group}", headers=app_auth)
    assert undone.status_code == 200 and store.count("category") == 0
    again = client.post(f"/api/budget/undo/{group}", headers=app_auth)
    assert again.status_code == 409 and again.json()["error_code"] == "BUDGET_UNDO_REFUSED"
    assert store.changes(group)[0]["undone_by"] == "user"


def test_transactions_can_list_the_unclassified_ones(client, app_auth, store, account):
    cat = insert(store, "category", name="Courses", color="#0E6B68")
    insert(store, "transactions", account_id=account, date="2026-11-08", amount=-100, label="Classée",
           source="hermes", category_id=cat)
    insert(store, "transactions", account_id=account, date="2026-11-09", amount=-200, label="Libre", source="hermes")
    found = client.get("/api/budget/transactions", params={"month": "2026-11", "uncategorized": "true"},
                       headers=app_auth).json()["transactions"]
    assert [t["label"] for t in found] == ["Libre"]


def test_the_app_classifies_a_transaction_as_user_and_can_undo_it(client, app_auth, store, account):
    cat = insert(store, "category", name="Santé", color="#2F5FA7")
    txn = insert(store, "transactions", account_id=account, date="2026-11-09", amount=-200, label="Pharmacie",
                 source="hermes", status="to_review", review_hint="Santé ?")
    done = client.post(f"/api/budget/transactions/{txn}/category", headers=app_auth, json={"category_id": cat})
    assert done.status_code == 200
    row = store.get("transactions", txn)
    assert (row["category_id"], row["status"], row["review_hint"]) == (cat, "ok", None)
    assert store.changes(done.json()["change_group_id"])[0]["actor"] == "user"
    assert client.post(f"/api/budget/undo/{done.json()['change_group_id']}", headers=app_auth).status_code == 200
    assert store.get("transactions", txn)["category_id"] is None


def test_classifying_changes_only_the_category(client, app_auth, store, account):
    cat = insert(store, "category", name="Santé", color="#2F5FA7")
    txn = insert(store, "transactions", account_id=account, date="2026-11-09", amount=-200, label="Pharmacie",
                 source="hermes")
    sneaky = client.post(f"/api/budget/transactions/{txn}/category", headers=app_auth,
                         json={"category_id": cat, "amount": 999999})
    assert sneaky.status_code == 400 and store.get("transactions", txn)["amount"] == -200
    missing = client.post(f"/api/budget/transactions/{txn}/category", headers=app_auth, json={"category_id": "nope"})
    assert missing.status_code == 404 and missing.json()["error_code"] == "BUDGET_NOT_FOUND"
    assert client.post(f"/api/budget/transactions/{txn}/category", json={"category_id": cat}).status_code == 401


def test_the_app_marks_a_transfer_between_own_accounts(client, app_auth, store, account):
    txn = insert(store, "transactions", account_id=account, date="2026-11-03", amount=66000,
                 label="VIR de LIVRET EPARGNE POPULAIRE", source="import", status="to_review", review_hint="Interne ?")
    done = client.post(f"/api/budget/transactions/{txn}/internal-transfer", headers=app_auth)
    assert done.status_code == 200
    row = store.get("transactions", txn)
    assert (row["kind"], row["status"], row["review_hint"], row["category_id"]) == ("internal_transfer", "ok", None, None)
    assert store.changes(done.json()["change_group_id"])[0]["actor"] == "user"
    unclassified = client.get("/api/budget/transactions", params={"month": "2026-11", "uncategorized": "true"},
                              headers=app_auth).json()["transactions"]
    assert unclassified == []  # an internal transfer has no category to give: it leaves Non classé
    missing = client.post("/api/budget/transactions/nope/internal-transfer", headers=app_auth)
    assert missing.status_code == 404 and missing.json()["error_code"] == "BUDGET_NOT_FOUND"
    assert client.post(f"/api/budget/transactions/{txn}/internal-transfer").status_code == 401


# ── Reviews ──────────────────────────────────────────────────────────────────

def _publish(period_end="2026-11-14"):
    return budget_tools.tools_for("hermes").call("mario", "budget_publish_review", {
        "period_start": "2026-11-01", "period_end": period_end, "status": "complete", "headline": "Calme.",
        "todo": [{"text": "Classer 2 opérations"}]})["id"]


def test_the_app_reads_mario_reviews_newest_first(client, app_auth, account):
    first, second = _publish(), _publish("2026-11-28")

    listed = client.get("/api/budget/reviews", headers=app_auth).json()["reviews"]
    assert [r["id"] for r in listed] == [second, first]
    assert listed[0]["todo"] == [{"text": "Classer 2 opérations", "amount": None, "date": None}]
    assert "net" in listed[0]["figures"]
    assert [r["id"] for r in client.get("/api/budget/reviews?limit=1", headers=app_auth).json()["reviews"]] == [second]
    assert client.get(f"/api/budget/reviews/{first}", headers=app_auth).json()["id"] == first


def test_review_routes_need_the_token_and_report_unknown_ids(client, app_auth):
    assert client.get("/api/budget/reviews").status_code == 401
    missing = client.get("/api/budget/reviews/nope", headers=app_auth)
    assert missing.status_code == 404 and missing.json()["error_code"] == "BUDGET_NOT_FOUND"
    assert client.get("/api/budget/reviews?limit=0", headers=app_auth).status_code == 400
