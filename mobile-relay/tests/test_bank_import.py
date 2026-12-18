"""Bank lines enter the budget once each, as `to_review` (SPEC-bank-sync §2, §3.3)."""
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from budget_store import BudgetStore, IntegrityError, Op
from budget_tools import BudgetTools


@pytest.fixture
def tools(tmp_path):
    return BudgetTools(BudgetStore(str(tmp_path / "budget.db")))


@pytest.fixture
def acc(tools):
    return tools.call("mario", "budget_upsert_account", {"name": "Joint", "type": "checking",
                                                         "opening_balance": 0})["id"]


def line(ref, amount=-4250, label="CB CARREFOUR 09/12", day="2026-12-10"):
    return {"external_id": ref, "date": day, "amount": amount, "label": label}


def test_bank_lines_arrive_to_review_with_their_reference(tools, acc):
    receipt = tools.import_bank_lines(acc, "BoursoBank", [line("r1"), line("r2", 150000, "VIR SALAIRE")])

    assert receipt["rows"] == 2 and receipt["skipped"] == 0
    stored = sorted(tools.store.rows("transactions", account_id=acc), key=lambda t: t["external_id"])
    assert [t["external_id"] for t in stored] == ["r1", "r2"]
    assert {t["status"] for t in stored} == {"to_review"}
    assert {t["source"] for t in stored} == {"import"}
    assert {t["source_ref"] for t in stored} == {"bank:BoursoBank"}


def test_a_line_already_fetched_is_skipped(tools, acc):
    tools.import_bank_lines(acc, "BoursoBank", [line("r1")])

    receipt = tools.import_bank_lines(acc, "BoursoBank", [line("r1"), line("r3", -100, "PRLV EDF")])

    assert receipt["rows"] == 1 and receipt["skipped"] == 1
    assert len(tools.store.rows("transactions", account_id=acc)) == 2


def test_a_line_already_entered_from_a_statement_is_skipped(tools, acc):
    tools.call("mario", "budget_add_transaction", {"account_id": acc, "date": "2026-12-10", "amount": -4250,
                                                   "label": "cb  carrefour 09/12"})

    receipt = tools.import_bank_lines(acc, "BoursoBank", [line("r1")])

    assert receipt["rows"] == 0 and receipt["skipped"] == 1


def test_nothing_new_writes_nothing(tools, acc):
    assert tools.import_bank_lines(acc, "BoursoBank", [])["change_group_id"] is None


def test_the_import_can_be_undone_as_one_group(tools, acc):
    receipt = tools.import_bank_lines(acc, "BoursoBank", [line("r1"), line("r2")])
    tools.store.undo(receipt["change_group_id"], actor="user")
    assert tools.store.rows("transactions", account_id=acc) == []


def test_the_same_reference_cannot_be_stored_twice_on_one_account(tools, acc):
    row = {"account_id": acc, "date": "2026-12-10", "amount": -1, "label": "x", "source": "import",
           "external_id": "dup"}
    tools.store.apply("hermes", [Op.insert("transactions", row)])
    with pytest.raises(IntegrityError):
        tools.store.apply("hermes", [Op.insert("transactions", {**row, "label": "y"})])


def test_an_old_file_gains_the_reference_column(tmp_path):
    import sqlcipher3
    path = str(tmp_path / "budget.db")
    BudgetStore(path)
    conn = sqlcipher3.connect(path)
    conn.execute("DROP INDEX IF EXISTS idx_transactions_external")
    conn.execute("ALTER TABLE transactions DROP COLUMN external_id")
    conn.commit()
    conn.close()

    store = BudgetStore(path)

    assert "external_id" in store._columns["transactions"]


def test_a_long_bank_label_is_cut_to_the_budget_limit(tools, acc):
    tools.import_bank_lines(acc, "BoursoBank", [line("r1", label="X" * 800)])
    assert len(tools.store.rows("transactions", account_id=acc)[0]["label"]) == 500
