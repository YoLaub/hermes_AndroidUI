"""Budget storage (SPEC-budget-hermes §4): its own SQLite file, amounts in integer cents, and every write recorded
in change_log so a whole group of changes can be undone (by Mario or by the user)."""
import sqlite3
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from budget_store import BudgetStore, Op, UndoRefused


@pytest.fixture
def store(tmp_path):
    return BudgetStore(str(tmp_path / "budget.db"))


def _account(store, **kw):
    values = {"name": "Courant", "type": "checking", "opening_balance": 120000, **kw}
    group = store.apply("user", [Op.insert("account", values)])
    return store.changes(group)[0]["entity_id"]


def _category(store, **kw):
    values = {"name": "Courses", "color": "#0E6B68", "description": "Supermarché", **kw}
    group = store.apply("hermes", [Op.insert("category", values)])
    return store.changes(group)[0]["entity_id"]


def test_creates_every_table_of_the_spec(store):
    assert {"account", "category", "transactions", "recurring", "goal", "category_rule", "change_log"} <= store.tables()


def test_the_file_is_separate_from_the_relay_database(tmp_path):
    path = tmp_path / "budget.db"
    BudgetStore(str(path))
    assert path.exists()


def test_amounts_must_be_integer_cents(store):
    with pytest.raises(sqlite3.IntegrityError):
        _account(store, opening_balance=12.5)


def test_account_type_is_checking_or_savings(store):
    with pytest.raises(sqlite3.IntegrityError):
        _account(store, type="credit")


def test_category_color_is_one_of_the_six_design_colors(store):
    with pytest.raises(sqlite3.IntegrityError):
        _category(store, color="#FF0000")


def test_transaction_defaults_and_enums(store):
    acc = _account(store)
    group = store.apply("hermes", [Op.insert("transactions", {
        "account_id": acc, "date": "2026-11-03", "amount": -4250, "label": "Pharmacie",
        "source": "hermes", "status": "to_review", "review_hint": "Santé ou Beauté ?"})])
    row = store.get("transactions", store.changes(group)[0]["entity_id"])
    assert row["kind"] == "normal" and row["category_id"] is None and row["status"] == "to_review"
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("hermes", [Op.insert("transactions", {
            "account_id": acc, "date": "2026-11-03", "amount": -1, "label": "x", "source": "bank"})])


def test_a_transaction_must_reference_an_existing_account(store):
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("hermes", [Op.insert("transactions", {
            "account_id": "missing", "date": "2026-11-03", "amount": -1, "label": "x", "source": "hermes"})])


def test_unknown_entity_or_column_is_rejected_before_touching_sql(store):
    with pytest.raises(ValueError):
        store.apply("user", [Op.insert("paired_devices", {"name": "x"})])
    with pytest.raises(ValueError):
        store.apply("user", [Op.insert("account", {"name": "x", "type": "checking", "drop table": 1})])


def test_actor_is_user_or_hermes(store):
    with pytest.raises(ValueError):
        store.apply("import", [Op.insert("account", {"name": "x", "type": "checking"})])


def test_every_write_is_logged_with_before_and_after(store):
    cat = _category(store)
    group = store.apply("user", [Op.update("category", cat, {"monthly_budget": 30000})])
    [entry] = store.changes(group)
    assert entry["actor"] == "user" and entry["entity"] == "category" and entry["entity_id"] == cat
    assert entry["before"]["monthly_budget"] is None and entry["after"]["monthly_budget"] == 30000
    group = store.apply("user", [Op.delete("category", cat)])
    [entry] = store.changes(group)
    assert entry["before"]["name"] == "Courses" and entry["after"] is None


def test_update_moves_updated_at_and_keeps_created_at(store):
    cat = _category(store)
    first = store.get("category", cat)
    store.apply("user", [Op.update("category", cat, {"name": "Alimentation"})])
    second = store.get("category", cat)
    assert second["created_at"] == first["created_at"] and second["updated_at"] >= first["updated_at"]
    assert second["name"] == "Alimentation"


def test_a_failing_op_rolls_back_the_whole_group(store):
    acc = _account(store)
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("hermes", [
            Op.insert("category", {"name": "Santé", "color": "#2F5FA7"}),
            Op.insert("transactions", {"account_id": acc, "date": "2026-11-03", "amount": 1.5, "label": "x",
                                       "source": "hermes"}),
        ])
    assert store.count("category") == 0 and store.count("change_log") == 1  # only the account


def test_undo_reverts_insert_update_and_delete(store):
    acc = _account(store)
    cat = _category(store)
    group = store.apply("hermes", [
        Op.insert("category", {"name": "Santé", "color": "#2F5FA7"}),
        Op.update("account", acc, {"name": "Compte joint"}),
        Op.delete("category", cat),
    ])
    new_cat = store.changes(group)[0]["entity_id"]
    store.undo(group, actor="user")
    assert store.get("category", new_cat) is None
    assert store.get("account", acc)["name"] == "Courant"
    assert store.get("category", cat)["name"] == "Courses"
    assert all(entry["undone_at"] for entry in store.changes(group))


def test_undo_goes_in_reverse_order_so_references_stay_valid(store):
    acc = _account(store)
    group = store.apply("hermes", [
        Op.insert("category", {"name": "Santé", "color": "#2F5FA7"}, ref="cat"),
        Op.insert("transactions", {"account_id": acc, "date": "2026-11-03", "amount": -900, "label": "Pharmacie",
                                   "source": "hermes", "category_id": Op.ref("cat")}),
    ])
    cat, txn = (entry["entity_id"] for entry in store.changes(group))
    assert store.get("transactions", txn)["category_id"] == cat
    store.undo(group, actor="user")
    assert store.count("transactions") == 0 and store.get("category", cat) is None


def test_the_same_group_cannot_be_undone_twice(store):
    group = store.apply("user", [Op.insert("account", {"name": "Livret A", "type": "savings"})])
    store.undo(group, actor="user")
    with pytest.raises(UndoRefused):
        store.undo(group, actor="user")


def test_unknown_group_cannot_be_undone(store):
    with pytest.raises(UndoRefused):
        store.undo("nope", actor="user")


def test_undo_is_refused_when_a_later_change_touched_the_same_row(store):
    cat = _category(store)
    group = store.apply("hermes", [Op.update("category", cat, {"name": "Alimentation"})])
    store.apply("user", [Op.update("category", cat, {"monthly_budget": 30000})])
    with pytest.raises(UndoRefused):
        store.undo(group, actor="user")
    assert store.get("category", cat)["monthly_budget"] == 30000


def test_undo_is_allowed_again_once_the_later_change_was_undone(store):
    cat = _category(store)
    group = store.apply("hermes", [Op.update("category", cat, {"name": "Alimentation"})])
    later = store.apply("user", [Op.update("category", cat, {"monthly_budget": 30000})])
    store.undo(later, actor="user")
    store.undo(group, actor="user")
    assert store.get("category", cat)["name"] == "Courses"


def test_undo_is_refused_when_other_rows_now_reference_the_inserted_row(store):
    acc = _account(store)
    group = store.apply("hermes", [Op.insert("category", {"name": "Santé", "color": "#2F5FA7"})])
    cat = store.changes(group)[0]["entity_id"]
    store.apply("hermes", [Op.insert("transactions", {
        "account_id": acc, "date": "2026-11-03", "amount": -900, "label": "Pharmacie", "source": "hermes",
        "category_id": cat})])
    with pytest.raises(UndoRefused):
        store.undo(group, actor="user")
    assert store.get("category", cat) is not None and store.changes(group)[0]["undone_at"] is None


def test_all_rows_of_a_group_share_one_timestamp(tmp_path):
    ticks = iter(datetime(2026, 9, 1, tzinfo=timezone.utc) + timedelta(seconds=i) for i in range(100))
    store = BudgetStore(str(tmp_path / "budget.db"), clock=lambda: next(ticks))
    group = store.apply("user", [Op.insert("account", {"name": "A", "type": "checking"}),
                                 Op.insert("account", {"name": "B", "type": "savings"})])
    assert len({entry["created_at"] for entry in store.changes(group)}) == 1


def test_purge_drops_change_log_older_than_90_days_only(tmp_path):
    now = [datetime(2026, 9, 1, tzinfo=timezone.utc)]
    store = BudgetStore(str(tmp_path / "budget.db"), clock=lambda: now[0])
    old = store.apply("user", [Op.insert("account", {"name": "Ancien", "type": "checking"})])
    now[0] += timedelta(days=2)
    recent = store.apply("user", [Op.insert("account", {"name": "Récent", "type": "checking"})])
    now[0] += timedelta(days=89, hours=12)  # old is 91.5 days old, recent 89.5
    assert store.purge_change_log() == 1
    assert store.changes(old) == [] and len(store.changes(recent)) == 1
    with pytest.raises(UndoRefused):
        store.undo(old, actor="user")


def test_a_budget_file_from_the_first_version_gains_the_new_pending_columns(tmp_path):
    path = str(tmp_path / "budget.db")
    old = sqlite3.connect(path)
    old.execute("""CREATE TABLE pending_confirmation (id TEXT PRIMARY KEY, tool TEXT NOT NULL,
        actor TEXT NOT NULL, arguments TEXT NOT NULL, impact TEXT NOT NULL, created_at TEXT NOT NULL,
        expires_at TEXT NOT NULL, used_at TEXT)""")
    old.execute("INSERT INTO pending_confirmation VALUES ('p1', 'budget_reclassify', 'hermes', '{}', '{\"rows\": 12}',"
                " '2026-12-01T00:00:00+00:00', '2999-01-01T00:00:00+00:00', NULL)")
    old.commit()
    old.close()
    store = BudgetStore(path)
    [pending] = store.list_pending()
    assert pending["id"] == "p1" and pending["impact"] == {"rows": 12} and pending["question"] == ""
    assert store.reject_pending("p1") and store.list_pending() == []


def test_a_budget_file_without_category_groups_gains_parent_id(tmp_path):
    path = str(tmp_path / "budget.db")
    old = sqlite3.connect(path)
    old.execute("""CREATE TABLE category (id TEXT PRIMARY KEY, name TEXT NOT NULL, color TEXT NOT NULL,
        description TEXT NOT NULL DEFAULT '', monthly_budget INTEGER, archived INTEGER NOT NULL DEFAULT 0,
        created_at TEXT NOT NULL, updated_at TEXT NOT NULL)""")
    old.execute("INSERT INTO category VALUES ('c1', 'Courses', '#0E6B68', '', NULL, 0, 'x', 'x')")
    old.commit()
    old.close()
    store = BudgetStore(path)
    assert store.get("category", "c1")["parent_id"] is None
    group = store.apply("user", [Op.insert("category", {"name": "Alimentaire", "color": "#0E6B68",
                                                        "parent_id": "c1"})])
    assert store.changes(group)[0]["after"]["parent_id"] == "c1"
