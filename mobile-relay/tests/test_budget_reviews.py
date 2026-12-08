"""Mario's fortnightly review (SPEC-budget-hermes §5): he publishes his comments, the relay computes the figures.

A review is kept as published (no undo, no change_log): it is a report about the budget, not budget data."""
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


def error_of(tools, tool, /, **args):
    with pytest.raises(BudgetError) as caught:
        tools.call("mario", tool, args)
    return caught.value


@pytest.fixture
def acc(tools):
    return call(tools, "budget_upsert_account", name="Courant", type="checking", opening_balance=100000)["id"]


def add(tools, acc, date, amount, **kw):
    return call(tools, "budget_add_transaction", account_id=acc, date=date, amount=amount, label="Ligne", **kw)


def review(**kw):
    return {"period_start": "2026-11-01", "period_end": "2026-11-14", "status": "complete",
            "headline": "Quinzaine calme, rien d'urgent.", **kw}


def test_the_tool_is_exposed_to_mario():
    assert "budget_publish_review" in {tool["name"] for tool in TOOLS}


def test_the_relay_computes_the_figures_of_the_period(tools, acc):
    add(tools, acc, "2026-10-31", -5000)  # before the period
    add(tools, acc, "2026-11-02", 250000)
    add(tools, acc, "2026-11-05", -4250, status="to_review")
    add(tools, acc, "2026-11-14", -750)
    add(tools, acc, "2026-11-10", -20000, kind="internal_transfer")
    add(tools, acc, "2026-11-20", -1000)  # after the period

    published = call(tools, "budget_publish_review", **review())

    figures = tools.store.review(published["id"])["figures"]
    assert figures["income"] == 250000
    assert figures["expenses"] == -5000
    assert figures["net"] == 245000
    assert figures["balances"] == [{"id": acc, "name": "Courant", "type": "checking",
                                    "balance": 100000 - 5000 + 250000 - 4250 - 750 - 20000}]
    assert figures["to_review"] == 1
    assert figures["previous_net"] is None
    assert set(figures["forecast"]) == {"days", "low_point", "overdraft"}


def test_previous_net_comes_from_the_review_before(tools, acc):
    add(tools, acc, "2026-11-03", -3000)
    call(tools, "budget_publish_review", **review())
    add(tools, acc, "2026-11-20", -1000)

    second = call(tools, "budget_publish_review", **review(period_start="2026-11-15", period_end="2026-11-28"))

    assert tools.store.review(second["id"])["figures"]["previous_net"] == -3000


def test_mario_writes_only_the_comments(tools, acc):
    items = {"watch": [{"text": "Assurance auto : 32,03 → 33,34 €", "amount": -3334}],
             "todo": [{"text": "Envoyer le relevé du livret"}],
             "upcoming": [{"text": "Taxe foncière", "amount": -42000, "date": "2026-12-15"}],
             "pending": [{"text": "Chèque de 100 € du 09/10 sans objet"}]}

    published = call(tools, "budget_publish_review", **review(status="provisional", **items))

    stored = tools.store.review(published["id"])
    assert stored["status"] == "provisional"
    assert stored["headline"] == "Quinzaine calme, rien d'urgent."
    assert stored["watch"] == [{"text": "Assurance auto : 32,03 → 33,34 €", "amount": -3334, "date": None}]
    assert stored["upcoming"][0]["date"] == "2026-12-15"
    assert stored["todo"][0]["amount"] is None
    assert stored["pending"][0]["text"].startswith("Chèque")
    assert "created_at" in stored


def test_figures_cannot_be_given_by_mario(tools, acc):
    assert error_of(tools, "budget_publish_review", **review(figures={"net": 1})).code == "INVALID_ARGUMENTS"


@pytest.mark.parametrize("bad", [
    {"period_start": "2026-11-15", "period_end": "2026-11-14"},
    {"period_end": "2999-01-01"},
    {"status": "done"},
    {"headline": ""},
    {"watch": [{"text": "x"}] * 11},
    {"todo": [{"text": "x", "link": "y"}]},
])
def test_bad_reviews_are_refused(tools, acc, bad):
    assert error_of(tools, "budget_publish_review", **review(**bad)).code == "INVALID_ARGUMENTS"


def test_reviews_are_listed_newest_first_and_not_undoable(tools, acc):
    first = call(tools, "budget_publish_review", **review())
    second = call(tools, "budget_publish_review", **review(period_start="2026-11-15", period_end="2026-11-28"))

    assert [r["id"] for r in tools.store.reviews()] == [second["id"], first["id"]]
    assert [r["id"] for r in tools.store.reviews(limit=1)] == [second["id"]]
    assert "change_group_id" not in second
    assert tools.store.review("nope") is None
