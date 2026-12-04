"""Read views of the Budget app (SPEC-budget-hermes §6): summary per month and scope, transactions list."""
import sys
from datetime import datetime, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from budget_store import BudgetStore, Op
from budget_views import summary, transactions


@pytest.fixture
def store(tmp_path):
    return BudgetStore(str(tmp_path / "budget.db"), clock=lambda: datetime(2026, 11, 20, tzinfo=timezone.utc))


def insert(store, entity, **values):
    group = store.apply("user", [Op.insert(entity, values)])
    return store.changes(group)[0]["entity_id"]


def txn(store, account, date, amount, label="x", **kw):
    return insert(store, "transactions", account_id=account, date=date, amount=amount, label=label,
                  source="hermes", **kw)


@pytest.fixture
def books(store):
    """A checking and a savings account with one month of activity and a transfer between them."""
    checking = insert(store, "account", name="Courant", type="checking", opening_balance=100000)
    savings = insert(store, "account", name="Livret A", type="savings", opening_balance=500000)
    food = insert(store, "category", name="Courses", color="#0E6B68", monthly_budget=40000)
    home = insert(store, "category", name="Logement", color="#2F5FA7")
    txn(store, checking, "2026-10-28", -5000, "Octobre")  # previous month: balance only
    txn(store, checking, "2026-11-01", 250000, "Salaire")
    txn(store, checking, "2026-11-05", -85000, "Loyer", category_id=home)
    txn(store, checking, "2026-11-08", -4250, "Carrefour", category_id=food)
    txn(store, checking, "2026-11-12", -1999, "Pharmacie", status="to_review", review_hint="Santé ?")
    txn(store, checking, "2026-11-15", -30000, "Vers Livret", kind="internal_transfer")
    txn(store, savings, "2026-11-15", 30000, "Depuis Courant", kind="internal_transfer")
    txn(store, savings, "2026-11-30", 1250, "Intérêts")
    txn(store, savings, "2026-11-18", -10000, "Retrait")
    txn(store, checking, "2026-12-01", -1, "Décembre")  # next month: ignored
    return {"checking": checking, "savings": savings, "food": food, "home": home}


def test_all_scope_balance_income_expenses_and_net(store, books):
    s = summary(store, month="2026-11", scope="all")
    assert s["month"] == "2026-11" and s["scope"] == "all"
    assert s["balance"] == 100000 + 500000 - 5000 + 250000 - 85000 - 4250 - 1999 + 1250 - 10000
    assert s["income"] == 250000 + 1250
    assert s["expenses"] == -85000 - 4250 - 1999 - 10000
    assert s["net"] == s["income"] + s["expenses"]
    assert s["transaction_count"] == 8


def test_internal_transfers_are_excluded_and_reported_in_checking(store, books):
    s = summary(store, month="2026-11", scope="checking")
    assert s["income"] == 250000 and s["expenses"] == -85000 - 4250 - 1999
    assert s["internal_transfers"] == -30000
    assert s["balance"] == 100000 - 5000 + 250000 - 85000 - 4250 - 1999 - 30000


def test_category_breakdown_biggest_spending_first_with_unclassified(store, books):
    cats = summary(store, month="2026-11", scope="checking")["categories"]
    assert [(c["name"], c["amount"]) for c in cats] == [("Logement", -85000), ("Courses", -4250), (None, -1999)]
    assert cats[1]["color"] == "#0E6B68" and cats[1]["monthly_budget"] == 40000


def test_plain_categories_have_no_children_in_the_breakdown(store, books):
    cats = summary(store, month="2026-11", scope="checking")["categories"]
    assert all(c["children"] == [] for c in cats)


def test_a_group_sums_its_categories_and_lists_them(store, books):
    fixed = insert(store, "category", name="Charges fixes", color="#2F5FA7")
    insurance = insert(store, "category", name="Assurances", color="#7A5AA6", parent_id=fixed)
    phone = insert(store, "category", name="Téléphone", color="#5F6B78", parent_id=fixed)
    txn(store, books["checking"], "2026-11-03", -6600, "MAAF", category_id=insurance)
    txn(store, books["checking"], "2026-11-04", -6100, "Free", category_id=phone)
    txn(store, books["checking"], "2026-11-06", -500, "Frais fixes divers", category_id=fixed)
    cats = summary(store, month="2026-11", scope="checking")["categories"]
    group = next(c for c in cats if c["category_id"] == fixed)
    assert group["name"] == "Charges fixes" and group["amount"] == -6600 - 6100 - 500
    assert [(c["name"], c["amount"]) for c in group["children"]] == [
        ("Assurances", -6600), ("Téléphone", -6100), ("Charges fixes", -500)]
    assert not any(c["category_id"] in (insurance, phone) for c in cats)
    assert [c["name"] for c in cats][:2] == ["Logement", "Charges fixes"]


def test_a_group_without_spending_of_its_own_still_shows(store, books):
    fixed = insert(store, "category", name="Charges fixes", color="#2F5FA7")
    phone = insert(store, "category", name="Téléphone", color="#5F6B78", parent_id=fixed)
    txn(store, books["checking"], "2026-11-04", -6100, "Free", category_id=phone)
    group = next(c for c in summary(store, month="2026-11", scope="checking")["categories"]
                 if c["category_id"] == fixed)
    assert group["amount"] == -6100 and [c["name"] for c in group["children"]] == ["Téléphone"]


def test_latest_four_transactions_of_the_month(store, books):
    latest = summary(store, month="2026-11", scope="all")["latest"]
    assert len(latest) == 4 and latest[0]["date"] == "2026-11-30"
    assert all(t["date"].startswith("2026-11") for t in latest)


def test_savings_view_deposits_withdrawals_interest_curve_and_goals(store, books):
    insert(store, "goal", name="Vacances", target_amount=150000, saved_amount=30000, account_id=books["savings"])
    insert(store, "goal", name="Autre", target_amount=1000, account_id=books["checking"])
    s = summary(store, month="2026-11", scope="savings")
    assert s["deposits"] == 30000 and s["withdrawals"] == -10000 and s["interest"] == 1250
    assert "categories" not in s
    assert [p["month"] for p in s["balance_curve"]] == ["2026-06", "2026-07", "2026-08", "2026-09", "2026-10",
                                                        "2026-11"]
    assert s["balance_curve"][4]["balance"] == 500000 and s["balance_curve"][5]["balance"] == 521250
    assert [g["name"] for g in s["goals"]] == ["Vacances"]


def test_summary_defaults_to_the_current_month(store, books):
    assert summary(store, scope="all")["month"] == "2026-11"


def test_bad_month_or_scope_is_rejected(store):
    with pytest.raises(ValueError):
        summary(store, month="2026-13", scope="all")
    with pytest.raises(ValueError):
        summary(store, month="2026-11", scope="credit")


def test_transactions_filter_by_scope_category_status(store, books):
    assert len(transactions(store, month="2026-11", scope="savings")) == 3
    assert [t["label"] for t in transactions(store, month="2026-11", scope="all", category=books["food"])] == [
        "Carrefour"]
    assert [t["label"] for t in transactions(store, month="2026-11", scope="all", status="to_review")] == [
        "Pharmacie"]
    assert len(transactions(store, scope="all", limit=2)) == 2
