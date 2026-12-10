"""Read views served to the Budget app (SPEC-budget-hermes §6). Amounts stay in integer cents; rounding is display.

Internal transfers (kind = internal_transfer) never count as income or spending. In the savings view: deposits are
incoming internal transfers, withdrawals are any outgoing amount, interest is any other incoming amount.
"""
import calendar
import re
from datetime import date, timedelta
from typing import Optional

from budget_store import BudgetStore

SCOPES = {"all": ("checking", "savings"), "checking": ("checking",), "savings": ("savings",)}
_MONTH = re.compile(r"^(\d{4})-(0[1-9]|1[0-2])$")
LATEST = 4
CURVE_MONTHS = 6


def _month(store: BudgetStore, month: Optional[str]) -> str:
    month = month or store.today()[:7]
    if not _MONTH.match(month):
        raise ValueError("month must be YYYY-MM")
    return month


def _accounts(store: BudgetStore, scope: str) -> list:
    if scope not in SCOPES:
        raise ValueError(f"scope must be one of {', '.join(SCOPES)}")
    return [a for a in store.rows("account") if a["type"] in SCOPES[scope]]


def _month_end(month: str) -> str:
    year, number = int(month[:4]), int(month[5:])
    return f"{month}-{calendar.monthrange(year, number)[1]:02d}"


def _shift(month: str, months: int) -> str:
    index = int(month[:4]) * 12 + int(month[5:]) - 1 + months
    return f"{index // 12:04d}-{index % 12 + 1:02d}"


def _balance(store: BudgetStore, accounts: list, on: str) -> int:
    ids = [a["id"] for a in accounts]
    moves = store.find_transactions(account_ids=ids, date_to=on)
    return sum(a["opening_balance"] for a in accounts) + sum(t["amount"] for t in moves)


def accounts(store: BudgetStore) -> list:
    """Every account with its balance today (future-dated transactions excluded)."""
    today = store.today()
    return [{"id": a["id"], "name": a["name"], "type": a["type"], "balance": _balance(store, [a], today)}
            for a in store.rows("account")]


def summary(store: BudgetStore, month: Optional[str] = None, scope: str = "all") -> dict:
    month = _month(store, month)
    accounts = _accounts(store, scope)
    ids = [a["id"] for a in accounts]
    moves = store.find_transactions(account_ids=ids, month=month)
    normal = [t for t in moves if t["kind"] == "normal"]
    income = sum(t["amount"] for t in normal if t["amount"] > 0)
    expenses = sum(t["amount"] for t in normal if t["amount"] < 0)
    result = {
        "month": month, "scope": scope,
        "balance": _balance(store, accounts, _month_end(month)),
        "income": income, "expenses": expenses, "net": income + expenses,
        "internal_transfers": sum(t["amount"] for t in moves if t["kind"] == "internal_transfer"),
        "transaction_count": len(moves),
        "latest": moves[:LATEST],
    }
    if scope == "savings":
        result["deposits"] = sum(t["amount"] for t in moves if t["kind"] == "internal_transfer" and t["amount"] > 0)
        result["withdrawals"] = sum(t["amount"] for t in moves if t["amount"] < 0)
        result["interest"] = sum(t["amount"] for t in normal if t["amount"] > 0)
        result["balance_curve"] = [
            {"month": m, "balance": _balance(store, accounts, _month_end(m))}
            for m in (_shift(month, -back) for back in range(CURVE_MONTHS - 1, -1, -1))
        ]
        result["goals"] = [g for g in store.rows("goal") if g["account_id"] in ids]
    else:
        result["categories"] = _by_category(store, [t for t in normal if t["amount"] < 0])
    return result


REVIEW_FORECAST_DAYS = 15


def review_figures(store: BudgetStore, period_start: str, period_end: str) -> dict:
    """The figures of a review, computed here so Mario never copies a number: each account's balance at the end of
    the period, income and spending over it (all accounts, internal transfers excluded), the transactions still to
    review, the net of the previous review, and the checking forecast for the next 15 days."""
    moves = store.find_transactions(date_from=period_start, date_to=period_end)
    normal = [t for t in moves if t["kind"] == "normal"]
    income = sum(t["amount"] for t in normal if t["amount"] > 0)
    expenses = sum(t["amount"] for t in normal if t["amount"] < 0)
    previous = store.reviews(limit=1)
    ahead = forecast(store, days=REVIEW_FORECAST_DAYS)
    return {
        "balances": [{"id": a["id"], "name": a["name"], "type": a["type"],
                      "balance": _balance(store, [a], period_end)} for a in store.rows("account")],
        "income": income, "expenses": expenses, "net": income + expenses,
        "to_review": len(store.find_transactions(status="to_review")),
        "previous_net": previous[0]["figures"]["net"] if previous else None,
        "forecast": {"days": REVIEW_FORECAST_DAYS, "low_point": ahead["low_point"], "overdraft": ahead["overdraft"]},
    }


def _by_category(store: BudgetStore, spending: list) -> list:
    """Spending per top-level category, biggest first. A group adds up its categories, listed in `children`; its
    own direct spending appears there too, under its own name."""
    categories = {c["id"]: c for c in store.rows("category")}
    totals: dict = {}
    for t in spending:
        totals[t["category_id"]] = totals.get(t["category_id"], 0) + t["amount"]

    def entry(category_id, amount):
        category = categories.get(category_id) or {}
        return {"category_id": category_id, "name": category.get("name"), "color": category.get("color"),
                "monthly_budget": category.get("monthly_budget"), "amount": amount, "children": []}

    def top(category_id):
        parent = (categories.get(category_id) or {}).get("parent_id")
        return parent if parent in categories else category_id

    groups: dict = {}
    for category_id, amount in totals.items():
        groups.setdefault(top(category_id), {})[category_id] = amount
    breakdown = []
    for group_id, members in groups.items():
        row = entry(group_id, sum(members.values()))
        if set(members) != {group_id}:
            row["children"] = sorted((entry(c, a) for c, a in members.items()), key=lambda c: c["amount"])
        breakdown.append(row)
    return sorted(breakdown, key=lambda c: c["amount"])


def transactions(store: BudgetStore, month: Optional[str] = None, scope: str = "all",
                 category: Optional[str] = None, status: Optional[str] = None, limit: int = 200,
                 uncategorized: bool = False) -> list:
    if month is not None:
        month = _month(store, month)
    ids = [a["id"] for a in _accounts(store, scope)]
    return store.find_transactions(account_ids=ids, month=month, category_id=category,
                                   uncategorized=uncategorized, status=status, limit=limit,
                                   # Non classé is spending and income still to file: a transfer between own
                                   # accounts never gets a category.
                                   kind="normal" if uncategorized else None)


FORECAST_MAX_DAYS = 366
HISTORY_DAYS = 90


def forecast(store: BudgetStore, days: int = 30, scope: str = "checking") -> dict:
    """Day-by-day balance from today (spec §6): today's balance, plus known future-dated transactions and active
    recurring items on their day (a day_of_month past the month's end falls on its last day), minus the estimated
    variable spending each day. That estimate is the daily average of non-recurring spending over the last 90 days,
    or over the days the history really covers when it is shorter. A spending is recurring when its label contains
    the label of an active recurring item of the scope. The low point is the first day of the minimum."""
    if not 1 <= days <= FORECAST_MAX_DAYS:
        raise ValueError(f"days must be between 1 and {FORECAST_MAX_DAYS}")
    accounts = _accounts(store, scope)
    ids = [a["id"] for a in accounts]
    today = date.fromisoformat(store.today())
    recurring = [r for r in store.rows("recurring") if r["active"] and r["account_id"] in ids]
    daily = _daily_variable_spend(store, ids, recurring, today)

    future = {}
    for t in store.find_transactions(account_ids=ids, date_from=(today + timedelta(days=1)).isoformat(),
                                     date_to=(today + timedelta(days=days)).isoformat()):
        future[t["date"]] = future.get(t["date"], 0) + t["amount"]

    balance = _balance(store, accounts, today.isoformat())
    series = [{"date": today.isoformat(), "balance": balance}]
    upcoming = []
    for offset in range(1, days + 1):
        day = today + timedelta(days=offset)
        for item in recurring:
            if _falls_on(item["day_of_month"], day):
                balance += item["amount"]
                upcoming.append({"date": day.isoformat(), "label": item["label"], "amount": item["amount"],
                                 "category_id": item["category_id"], "recurring_id": item["id"]})
        balance += future.get(day.isoformat(), 0) - daily
        series.append({"date": day.isoformat(), "balance": balance})

    low = min(series, key=lambda p: p["balance"])  # min keeps the first of equal values
    return {
        "scope": scope, "today": today.isoformat(), "days": days, "series": series,
        "end_balance": series[-1]["balance"], "low_point": low, "overdraft": low["balance"] < 0,
        "daily_variable_spend": daily, "upcoming": upcoming,
        "goals": store.rows("goal"),
    }


def _falls_on(day_of_month: int, day: date) -> bool:
    last = calendar.monthrange(day.year, day.month)[1]
    return day.day == min(day_of_month, last)


def _daily_variable_spend(store: BudgetStore, ids: list, recurring: list, today: date) -> int:
    start = today - timedelta(days=HISTORY_DAYS - 1)
    history = store.find_transactions(account_ids=ids, date_from=start.isoformat(), date_to=today.isoformat())
    if not history:
        return 0
    first = min(date.fromisoformat(t["date"]) for t in history)
    covered = (today - first).days + 1
    labels = [r["label"].lower() for r in recurring if r["label"].strip()]
    spent = sum(-t["amount"] for t in history if t["kind"] == "normal" and t["amount"] < 0
                and not any(label in t["label"].lower() for label in labels))
    return round(spent / covered)
