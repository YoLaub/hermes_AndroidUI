"""30-day forecast of the Budget app (SPEC-budget-hermes §6, screen À venir)."""
import sys
from datetime import datetime, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from budget_store import BudgetStore, Op
from budget_views import forecast


@pytest.fixture
def store(tmp_path):
    return BudgetStore(str(tmp_path / "budget.db"), clock=lambda: datetime(2026, 11, 20, 9, tzinfo=timezone.utc))


def insert(store, entity, **values):
    return store.changes(store.apply("user", [Op.insert(entity, values)]))[0]["entity_id"]


def txn(store, account, date, amount, label="x", **kw):
    return insert(store, "transactions", account_id=account, date=date, amount=amount, label=label, source="hermes", **kw)


@pytest.fixture
def checking(store):
    return insert(store, "account", name="Courant", type="checking", opening_balance=100000)


def test_starts_from_todays_balance_and_lasts_the_asked_days(store, checking):
    txn(store, checking, "2026-11-10", -20000)
    txn(store, checking, "2026-11-25", -99999)  # future-dated: not in today's balance, counted on its day
    f = forecast(store, days=30)
    assert f["today"] == "2026-11-20" and f["series"][0] == {"date": "2026-11-20", "balance": 80000}
    daily = f["daily_variable_spend"]
    by_date = {p["date"]: p["balance"] for p in f["series"]}
    assert by_date["2026-11-25"] == 80000 - 5 * daily - 99999
    assert len(f["series"]) == 31 and f["series"][-1]["date"] == "2026-12-20"
    assert f["end_balance"] == f["series"][-1]["balance"]


def test_recurring_items_land_on_their_day_and_31_falls_on_the_last_day(store, checking):
    insert(store, "recurring", label="Salaire", amount=250000, day_of_month=28, account_id=checking)
    insert(store, "recurring", label="Assurance", amount=-3000, day_of_month=31, account_id=checking)
    insert(store, "recurring", label="Ancien", amount=-1, day_of_month=1, account_id=checking, active=0)
    f = forecast(store, days=30)
    by_date = {p["date"]: p["balance"] for p in f["series"]}
    assert by_date["2026-11-27"] == 100000 and by_date["2026-11-28"] == 350000
    assert by_date["2026-11-30"] == 347000  # the 31st of a 30-day month
    assert [(u["date"], u["label"], u["amount"]) for u in f["upcoming"]] == [
        ("2026-11-28", "Salaire", 250000), ("2026-11-30", "Assurance", -3000)]  # inactive "Ancien" never comes


def test_variable_spending_is_the_daily_average_of_non_recurring_spending(store, checking):
    insert(store, "recurring", label="Loyer", amount=-85000, day_of_month=5, account_id=checking)
    txn(store, checking, "2026-10-22", -3000, "Courses")   # 30 days of history: 2026-10-22 .. 2026-11-20
    txn(store, checking, "2026-11-05", -85000, "LOYER novembre")  # matches the recurring label: excluded
    txn(store, checking, "2026-11-15", -6000, "Courses")
    txn(store, checking, "2026-11-16", 5000, "Remboursement")  # income: not spending
    f = forecast(store, days=30)
    assert f["daily_variable_spend"] == 300  # (3000 + 6000) / 30 days
    assert f["series"][1]["balance"] == f["series"][0]["balance"] - 300


def test_low_point_and_overdraft_alert(store, checking):
    insert(store, "recurring", label="Loyer", amount=-150000, day_of_month=1, account_id=checking)
    insert(store, "recurring", label="Salaire", amount=250000, day_of_month=5, account_id=checking)
    f = forecast(store, days=30)
    assert f["low_point"] == {"date": "2026-12-01", "balance": -50000}  # first day the minimum is reached
    assert f["overdraft"] is True


def test_no_overdraft_when_the_low_point_stays_positive(store, checking):
    f = forecast(store, days=30)
    assert f["overdraft"] is False and f["low_point"]["balance"] == 100000


def test_scope_and_goals(store, checking):
    savings = insert(store, "account", name="Livret", type="savings", opening_balance=500000)
    insert(store, "goal", name="Vacances", target_amount=150000, saved_amount=30000, account_id=savings)
    assert forecast(store, days=7)["series"][0]["balance"] == 100000
    assert forecast(store, days=7, scope="all")["series"][0]["balance"] == 600000
    assert [g["name"] for g in forecast(store, days=7)["goals"]] == ["Vacances"]


def test_days_are_bounded(store):
    with pytest.raises(ValueError):
        forecast(store, days=0)
    with pytest.raises(ValueError):
        forecast(store, days=400)
