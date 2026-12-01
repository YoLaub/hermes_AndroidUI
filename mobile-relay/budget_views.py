"""Read views served to the Budget app (SPEC-budget-hermes §6). Amounts stay in integer cents; rounding is display.

Internal transfers (kind = internal_transfer) never count as income or spending. In the savings view: deposits are
incoming internal transfers, withdrawals are any outgoing amount, interest is any other incoming amount.
"""
import calendar
import re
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


def _by_category(store: BudgetStore, spending: list) -> list:
    categories = {c["id"]: c for c in store.rows("category")}
    totals: dict = {}
    for t in spending:
        totals[t["category_id"]] = totals.get(t["category_id"], 0) + t["amount"]
    breakdown = []
    for category_id, amount in totals.items():
        category = categories.get(category_id) or {}
        breakdown.append({"category_id": category_id, "name": category.get("name"), "color": category.get("color"),
                          "monthly_budget": category.get("monthly_budget"), "amount": amount})
    return sorted(breakdown, key=lambda c: c["amount"])


def transactions(store: BudgetStore, month: Optional[str] = None, scope: str = "all",
                 category: Optional[str] = None, status: Optional[str] = None, limit: int = 200) -> list:
    if month is not None:
        month = _month(store, month)
    ids = [a["id"] for a in _accounts(store, scope)]
    return store.find_transactions(account_ids=ids, month=month, category_id=category, status=status, limit=limit)
