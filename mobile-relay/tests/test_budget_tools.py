"""Mario's budget write tools (SPEC-budget-hermes §5): direct undoable writes with a receipt, a frozen confirmation
for deletions, merges and batches of more than 10 rows, and only the `mario` profile may use them."""
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from budget_store import BudgetStore
from budget_tools import TOOLS, BudgetError, BudgetTools


@pytest.fixture
def tools(tmp_path):
    return BudgetTools(BudgetStore(str(tmp_path / "budget.db")))


def call(tools, tool, /, **args):
    return tools.call("mario", tool, args)


def error_of(tools, tool, /, profile="mario", **args):
    with pytest.raises(BudgetError) as caught:
        tools.call(profile, tool, args)
    return caught.value


@pytest.fixture
def acc(tools):
    return call(tools, "budget_upsert_account", name="Courant", type="checking", opening_balance=120000)["id"]


@pytest.fixture
def cat(tools):
    return call(tools, "budget_create_category", name="Courses", color="#0E6B68", description="Supermarché")["id"]


def add(tools, acc, **kw):
    values = {"account_id": acc, "date": "2026-11-03", "amount": -4250, "label": "Carrefour", **kw}
    return call(tools, "budget_add_transaction", **values)


def user_confirm(tools, confirmation_id):
    """Only the user confirms, from the app (actor user); the frozen write keeps its author."""
    return BudgetTools(tools.store, actor="user").run("budget_confirm", {"confirmation_id": confirmation_id})


def rows(n, **kw):
    return [{"date": "2026-11-%02d" % (i + 1), "amount": -100 * (i + 1), "label": f"Ligne {i}", **kw} for i in range(n)]


# ── Contract ─────────────────────────────────────────────────────────────────

def test_every_spec_tool_is_exposed_with_a_json_schema():
    names = {tool["name"] for tool in TOOLS}
    assert {"budget_add_transaction", "budget_update_transaction", "budget_add_transactions_from_import",
            "budget_create_category", "budget_update_category", "budget_merge_categories",
            "budget_delete_category", "budget_reclassify", "budget_upsert_recurring", "budget_upsert_goal",
            "budget_add_category_rule", "budget_undo", "budget_list_categories",
            "budget_query_transactions", "budget_upsert_account", "budget_get_forecast", "budget_list_accounts",
            "budget_publish_review", "budget_bank_status"} == names
    assert all(tool["inputSchema"]["type"] == "object" and tool["description"] for tool in TOOLS)


def test_mario_cannot_confirm_his_own_validation_request(tools, acc):
    refused = error_of(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.csv",
                       rows=rows(11))
    assert "app" in refused.message.lower()
    denied = error_of(tools, "budget_confirm", confirmation_id=refused.payload["confirmation_id"])
    assert denied.code == "INVALID_ARGUMENTS" and tools.store.count("transactions") == 0


def test_only_mario_may_use_the_budget_tools(tools):
    assert error_of(tools, "budget_list_categories", profile="john").code == "PROFILE_DENIED"


def test_unknown_tool_and_malformed_arguments_are_invalid_arguments(tools, acc):
    assert error_of(tools, "budget_drop_everything").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "budget_add_transaction", account_id=acc, date="03/11/2026", amount=-1,
                    label="x").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "budget_add_transaction", account_id=acc, date="2026-11-03", amount=-12.5,
                    label="x").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "budget_add_transaction", account_id=acc, date="2026-11-03", amount=-1, label="x",
                    surprise=1).code == "INVALID_ARGUMENTS"


# ── Direct writes and receipts ───────────────────────────────────────────────

def test_add_transaction_writes_as_hermes_and_returns_a_receipt(tools, acc, cat):
    receipt = add(tools, acc, category_id=cat)
    assert receipt["rows"] == 1 and receipt["change_group_id"] and receipt["id"]
    txn = tools.store.get("transactions", receipt["id"])
    assert txn["source"] == "hermes" and txn["amount"] == -4250 and txn["category_id"] == cat
    assert tools.store.changes(receipt["change_group_id"])[0]["actor"] == "hermes"


def test_a_doubtful_transaction_is_stored_to_review_with_its_question(tools, acc):
    receipt = add(tools, acc, status="to_review", review_hint="Santé ou Beauté ?")
    assert tools.store.get("transactions", receipt["id"])["review_hint"] == "Santé ou Beauté ?"


def test_references_to_missing_rows_are_budget_not_found(tools, acc):
    assert error_of(tools, "budget_add_transaction", account_id="nope", date="2026-11-03", amount=-1,
                    label="x").code == "BUDGET_NOT_FOUND"
    assert error_of(tools, "budget_add_transaction", account_id=acc, date="2026-11-03", amount=-1, label="x",
                    category_id="nope").code == "BUDGET_NOT_FOUND"
    assert error_of(tools, "budget_update_transaction", id="nope", label="y").code == "BUDGET_NOT_FOUND"


def test_update_transaction_changes_only_the_given_fields(tools, acc, cat):
    txn = add(tools, acc, status="to_review", review_hint="?")["id"]
    call(tools, "budget_update_transaction", id=txn, category_id=cat, status="ok")
    row = tools.store.get("transactions", txn)
    assert row["category_id"] == cat and row["status"] == "ok" and row["label"] == "Carrefour"


def test_category_create_and_update_are_direct(tools, cat):
    call(tools, "budget_update_category", id=cat, description="Courses alimentaires", monthly_budget=40000)
    row = tools.store.get("category", cat)
    assert row["description"] == "Courses alimentaires" and row["monthly_budget"] == 40000
    assert error_of(tools, "budget_create_category", name="X", color="#FF0000").code == "INVALID_ARGUMENTS"


def test_a_category_can_be_put_in_a_group_and_taken_out(tools, cat):
    food = call(tools, "budget_create_category", name="Alimentaire", color="#0E6B68", parent_id=cat)["id"]
    assert tools.store.get("category", food)["parent_id"] == cat
    receipt = call(tools, "budget_update_category", id=food, parent_id=None)
    assert tools.store.get("category", food)["parent_id"] is None
    call(tools, "budget_undo", change_group_id=receipt["change_group_id"])
    assert tools.store.get("category", food)["parent_id"] == cat


def test_groups_have_one_level_only(tools, cat):
    food = call(tools, "budget_create_category", name="Alimentaire", color="#0E6B68", parent_id=cat)["id"]
    other = call(tools, "budget_create_category", name="Charges fixes", color="#2F5FA7")["id"]
    assert error_of(tools, "budget_create_category", name="Bio", color="#0E6B68",
                    parent_id=food).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "budget_update_category", id=cat, parent_id=other).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "budget_update_category", id=other, parent_id=other).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "budget_update_category", id=other, parent_id="nope").code == "BUDGET_NOT_FOUND"


def test_deleting_a_group_leaves_its_categories_at_the_top(tools, acc, cat):
    food = call(tools, "budget_create_category", name="Alimentaire", color="#0E6B68", parent_id=cat)["id"]
    other = call(tools, "budget_create_category", name="Divers", color="#98A2AD")["id"]
    refused = error_of(tools, "budget_delete_category", id=cat, reassign_to=other)
    receipt = user_confirm(tools, refused.payload["confirmation_id"])
    assert tools.store.get("category", cat) is None and tools.store.get("category", food)["parent_id"] is None
    call(tools, "budget_undo", change_group_id=receipt["change_group_id"])
    assert tools.store.get("category", food)["parent_id"] == cat


def test_merging_a_group_moves_its_categories_to_the_target(tools, cat):
    food = call(tools, "budget_create_category", name="Alimentaire", color="#0E6B68", parent_id=cat)["id"]
    target = call(tools, "budget_create_category", name="Achats", color="#B8741A")["id"]
    refused = error_of(tools, "budget_merge_categories", source_ids=[cat], target_id=target)
    user_confirm(tools, refused.payload["confirmation_id"])
    assert tools.store.get("category", food)["parent_id"] == target


def test_merging_a_group_into_one_of_its_categories_lifts_that_one_to_the_top(tools, cat):
    food = call(tools, "budget_create_category", name="Alimentaire", color="#0E6B68", parent_id=cat)["id"]
    cloth = call(tools, "budget_create_category", name="Vêtements", color="#0E6B68", parent_id=cat)["id"]
    refused = error_of(tools, "budget_merge_categories", source_ids=[cat], target_id=food)
    user_confirm(tools, refused.payload["confirmation_id"])
    assert tools.store.get("category", food)["parent_id"] is None
    assert tools.store.get("category", cloth)["parent_id"] is None


def test_upserts_create_then_update(tools, acc, cat):
    rec = call(tools, "budget_upsert_recurring", label="Loyer", amount=-85000, day_of_month=5, account_id=acc,
               category_id=cat)["id"]
    call(tools, "budget_upsert_recurring", id=rec, amount=-87000)
    assert tools.store.get("recurring", rec)["amount"] == -87000
    goal = call(tools, "budget_upsert_goal", name="Vacances", target_amount=150000, due_date="2027-06-30",
                account_id=acc)["id"]
    call(tools, "budget_upsert_goal", id=goal, saved_amount=30000)
    assert tools.store.get("goal", goal)["saved_amount"] == 30000
    assert error_of(tools, "budget_upsert_goal", id="nope", saved_amount=1).code == "BUDGET_NOT_FOUND"
    assert error_of(tools, "budget_upsert_account", name="Sans type").code == "INVALID_ARGUMENTS"


def test_category_rule(tools, cat):
    rule = call(tools, "budget_add_category_rule", match="Pharmacie", category_id=cat)["id"]
    assert tools.store.get("category_rule", rule)["match"] == "Pharmacie"


def test_import_of_at_most_10_rows_is_direct_and_one_undoable_group(tools, acc):
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="releve-nov.csv",
                   rows=rows(10))
    assert receipt["rows"] == 10 and tools.store.count("transactions") == 10
    txn = tools.store.changes(receipt["change_group_id"])[0]
    assert txn["after"]["source"] == "import" and txn["after"]["source_ref"] == "releve-nov.csv"
    call(tools, "budget_undo", change_group_id=receipt["change_group_id"])
    assert tools.store.count("transactions") == 0


def test_reimporting_the_same_statement_adds_nothing(tools, acc):
    call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="releve.pdf", rows=rows(5))
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="releve.pdf",
                   rows=rows(5))
    assert receipt["rows"] == 0 and receipt["skipped"] == 5 and receipt["change_group_id"] is None
    assert tools.store.count("transactions") == 5


def test_an_overlapping_statement_adds_only_the_new_lines(tools, acc):
    call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="oct.pdf", rows=rows(4))
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="nov.pdf",
                   rows=rows(6))
    assert receipt["rows"] == 2 and receipt["skipped"] == 4 and tools.store.count("transactions") == 6


def test_a_line_already_added_by_hand_is_not_imported_twice(tools, acc):
    add(tools, acc, date="2026-11-01", amount=-100, label="Ligne 0")
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.pdf", rows=rows(2))
    assert receipt["rows"] == 1 and receipt["skipped"] == 1


def test_duplicates_compare_labels_without_case_or_extra_spaces(tools, acc):
    call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="a.pdf",
         rows=[{"date": "2026-10-21", "amount": 10000, "label": "VIR DGFIP  Finances"}])
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="b.pdf",
                   rows=[{"date": "2026-10-21", "amount": 10000, "label": " vir dgfip finances"}])
    assert receipt["rows"] == 0 and receipt["skipped"] == 1


def test_identical_lines_of_one_statement_are_both_kept_and_counted(tools, acc):
    twin = {"date": "2026-10-21", "amount": 10000, "label": "VIR DGFIP"}
    call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="a.pdf", rows=[twin])
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="b.pdf",
                   rows=[twin, twin])
    assert receipt["rows"] == 1 and receipt["skipped"] == 1 and tools.store.count("transactions") == 2


def test_duplicates_are_looked_for_in_the_same_account_only(tools, acc):
    other = call(tools, "budget_upsert_account", name="Livret", type="savings")["id"]
    call(tools, "budget_add_transactions_from_import", account_id=other, source_ref="a.pdf", rows=rows(3))
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="a.pdf", rows=rows(3))
    assert receipt["rows"] == 3 and receipt["skipped"] == 0


# ── Statement balances ───────────────────────────────────────────────────────

def test_an_import_whose_lines_match_the_statement_balances_goes_through(tools, acc):
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.pdf",
                   rows=rows(3), opening_balance=50000, closing_balance=50000 - 600)
    assert receipt["rows"] == 3


def test_an_import_missing_a_line_is_refused_with_the_gap(tools, acc):
    refused = error_of(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.pdf",
                       rows=rows(3), opening_balance=50000, closing_balance=50000 - 1000)
    assert refused.code == "INVALID_ARGUMENTS" and "-4.00" in str(refused)
    assert tools.store.count("transactions") == 0


def test_the_balance_check_counts_the_lines_already_imported(tools, acc):
    call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.pdf", rows=rows(2))
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.pdf",
                   rows=rows(3), opening_balance=0, closing_balance=-600)
    assert receipt["rows"] == 1 and receipt["skipped"] == 2


def test_statement_balances_go_together(tools, acc):
    refused = error_of(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.pdf",
                       rows=rows(3), opening_balance=50000)
    assert refused.code == "INVALID_ARGUMENTS"


# ── Validation in the chat ───────────────────────────────────────────────────

def test_import_of_more_than_10_rows_needs_validation_and_writes_nothing(tools, acc):
    refused = error_of(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.csv",
                       rows=rows(11))
    assert refused.code == "BUDGET_VALIDATION_REQUIRED" and tools.store.count("transactions") == 0
    impact = refused.payload["impact"]
    assert impact == {"rows": 11, "from": "2026-11-01", "to": "2026-11-11", "amount": -6600}
    receipt = user_confirm(tools, refused.payload["confirmation_id"])
    assert receipt["rows"] == 11 and tools.store.count("transactions") == 11


def test_validation_counts_only_the_new_lines(tools, acc):
    call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.pdf", rows=rows(10))
    receipt = call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.pdf", rows=rows(15))
    assert receipt["rows"] == 5 and receipt["skipped"] == 10


def test_a_confirmed_import_skips_lines_added_since_it_was_frozen(tools, acc):
    refused = error_of(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.csv",
                       rows=rows(11))
    call(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.csv", rows=rows(3))
    receipt = user_confirm(tools, refused.payload["confirmation_id"])
    assert receipt["rows"] == 8 and receipt["skipped"] == 3 and tools.store.count("transactions") == 11


def test_a_confirmation_is_used_once(tools, acc):
    refused = error_of(tools, "budget_add_transactions_from_import", account_id=acc, source_ref="r.csv",
                       rows=rows(11))
    user_confirm(tools, refused.payload["confirmation_id"])
    with pytest.raises(BudgetError) as again:
        user_confirm(tools, refused.payload["confirmation_id"])
    assert again.value.code == "BUDGET_NOT_FOUND" and tools.store.count("transactions") == 11


def test_delete_category_always_needs_validation_then_reassigns(tools, acc, cat):
    target = call(tools, "budget_create_category", name="Divers", color="#98A2AD")["id"]
    txn = add(tools, acc, category_id=cat)["id"]
    call(tools, "budget_add_category_rule", match="Carrefour", category_id=cat)
    refused = error_of(tools, "budget_delete_category", id=cat, reassign_to=target)
    assert refused.code == "BUDGET_VALIDATION_REQUIRED"
    assert refused.payload["impact"]["rows"] == 1 and tools.store.get("category", cat) is not None
    receipt = user_confirm(tools, refused.payload["confirmation_id"])
    assert tools.store.get("category", cat) is None
    assert tools.store.get("transactions", txn)["category_id"] == target
    call(tools, "budget_undo", change_group_id=receipt["change_group_id"])
    assert tools.store.get("category", cat) is not None and tools.store.get("transactions", txn)["category_id"] == cat


def test_delete_category_to_unclassified_drops_its_rules(tools, acc, cat):
    txn = add(tools, acc, category_id=cat)["id"]
    rule = call(tools, "budget_add_category_rule", match="Carrefour", category_id=cat)["id"]
    refused = error_of(tools, "budget_delete_category", id=cat, reassign_to=None)
    user_confirm(tools, refused.payload["confirmation_id"])
    assert tools.store.get("transactions", txn)["category_id"] is None
    assert tools.store.get("category_rule", rule) is None


def test_merge_categories_needs_validation_then_moves_everything_to_the_target(tools, acc, cat):
    other = call(tools, "budget_create_category", name="Supermarché", color="#2F5FA7")["id"]
    target = call(tools, "budget_create_category", name="Alimentation", color="#B8741A")["id"]
    add(tools, acc, category_id=cat, amount=-1000, date="2026-10-02")
    add(tools, acc, category_id=other, amount=-2000, date="2026-11-20")
    refused = error_of(tools, "budget_merge_categories", source_ids=[cat, other], target_id=target)
    assert refused.payload["impact"] == {"rows": 2, "from": "2026-10-02", "to": "2026-11-20", "amount": -3000}
    user_confirm(tools, refused.payload["confirmation_id"])
    assert tools.store.get("category", cat) is None and tools.store.get("category", other) is None
    txns = tools.call("mario", "budget_query_transactions", {"category_id": target})["transactions"]
    assert len(txns) == 2


def test_merge_into_one_of_its_sources_is_invalid(tools, cat):
    assert error_of(tools, "budget_merge_categories", source_ids=[cat], target_id=cat).code == "INVALID_ARGUMENTS"


def test_reclassify_up_to_10_is_direct_more_needs_validation_on_frozen_rows(tools, acc, cat):
    for i in range(3):
        add(tools, acc, label=f"PHARMACIE {i}")
    receipt = call(tools, "budget_reclassify", label_contains="pharmacie", target_category_id=cat)
    assert receipt["rows"] == 3
    for i in range(11):
        add(tools, acc, label=f"LIDL {i}")
    refused = error_of(tools, "budget_reclassify", label_contains="lidl", target_category_id=cat)
    assert refused.code == "BUDGET_VALIDATION_REQUIRED" and refused.payload["impact"]["rows"] == 11
    add(tools, acc, label="LIDL late")  # arrives after the request: not part of what was validated
    receipt = user_confirm(tools, refused.payload["confirmation_id"])
    assert receipt["rows"] == 11
    late = [t for t in tools.call("mario", "budget_query_transactions", {})["transactions"] if t["label"] == "LIDL late"]
    assert late[0]["category_id"] is None


def test_undo_by_mario_and_refusals(tools, acc):
    receipt = add(tools, acc)
    call(tools, "budget_undo", change_group_id=receipt["change_group_id"])
    assert error_of(tools, "budget_undo", change_group_id=receipt["change_group_id"]).code == "BUDGET_UNDO_REFUSED"


# ── Reads ────────────────────────────────────────────────────────────────────

def test_list_categories_gives_descriptions_rules_and_review_count(tools, acc, cat):
    call(tools, "budget_add_category_rule", match="Pharmacie", category_id=cat)
    add(tools, acc, status="to_review", review_hint="?")
    listing = call(tools, "budget_list_categories")
    assert listing["categories"][0]["description"] == "Supermarché"
    assert listing["rules"][0]["match"] == "Pharmacie" and listing["to_review"] == 1


def test_list_accounts_gives_ids_and_todays_balance(tools, acc):
    add(tools, acc, date="2000-01-01", amount=-2000)
    add(tools, acc, date="2999-01-01", amount=-5000)  # future-dated: not in today's balance
    savings = call(tools, "budget_upsert_account", name="Livret", type="savings")["id"]
    listing = call(tools, "budget_list_accounts")["accounts"]
    assert [(a["id"], a["name"], a["type"], a["balance"]) for a in listing] == [
        (acc, "Courant", "checking", 118000), (savings, "Livret", "savings", 0)]


def test_query_transactions_filters_by_month_status_and_limit(tools, acc):
    add(tools, acc, date="2026-10-31")
    add(tools, acc, date="2026-11-01", status="to_review", review_hint="?")
    add(tools, acc, date="2026-11-30")
    november = call(tools, "budget_query_transactions", month="2026-11")["transactions"]
    assert [t["date"] for t in november] == ["2026-11-30", "2026-11-01"]
    assert len(call(tools, "budget_query_transactions", status="to_review")["transactions"]) == 1
    assert len(call(tools, "budget_query_transactions", limit=1)["transactions"]) == 1
    assert error_of(tools, "budget_query_transactions", limit=1000).code == "INVALID_ARGUMENTS"


def test_mario_reads_the_forecast(tools, acc):
    f = call(tools, "budget_get_forecast", days=7)
    assert len(f["series"]) == 8 and f["low_point"]["balance"] == 120000
    assert error_of(tools, "budget_get_forecast", days=1000).code == "INVALID_ARGUMENTS"
