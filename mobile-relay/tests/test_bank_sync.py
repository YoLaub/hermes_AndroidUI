"""Linking a bank and fetching its lines (SPEC-bank-sync §3), with a fake Enable Banking."""
import sys
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from bank_enable import BankApiError
from bank_sync import BankSync, LinkRefused
from budget_store import BudgetStore
from budget_tools import BudgetTools

NOW = datetime(2026, 12, 18, 9, 0, tzinfo=timezone.utc)


class FakeBank:
    def __init__(self):
        self.lines = {"uid-1": [{"external_id": "r1", "date": "2026-12-01", "amount": -4250, "label": "CB CARREFOUR"},
                                {"external_id": "r2", "date": "2026-12-05", "amount": 150000, "label": "VIR SALAIRE"}]}
        self.balances = {"uid-1": 245750}
        self.asked_from = []
        self.closed = []
        self.fail = None
        self.started = []

    def aspsps(self, country):
        return [{"name": "BoursoBank", "country": "FR", "max_days": 90}]

    def start_link(self, aspsp, country, *, redirect_url, state, days):
        self.started.append({"aspsp": aspsp, "state": state, "days": days, "redirect_url": redirect_url})
        return f"https://bank.test/auth?state={state}"

    def open_session(self, code):
        assert code == "code-1"
        return {"session_id": "sess-1", "valid_until": "2027-03-18T09:00:00+00:00",
                "accounts": [{"uid": "uid-1", "name": "Compte joint", "currency": "EUR", "identification_hash": "h1"}]}

    def transactions(self, uid, date_from):
        if self.fail:
            raise self.fail
        self.asked_from.append(date_from)
        return [dict(t) for t in self.lines[uid] if t["date"] >= date_from.isoformat()]

    def balance(self, uid):
        return self.balances[uid]

    def close_session(self, session_id):
        self.closed.append(session_id)


@pytest.fixture
def clock():
    return {"now": NOW}


@pytest.fixture
def tools(tmp_path, clock):
    return BudgetTools(BudgetStore(str(tmp_path / "budget.db"), clock=lambda: clock["now"]))


@pytest.fixture
def bank():
    return FakeBank()


@pytest.fixture
def sync(tools, bank):
    return BankSync(tools, bank, redirect_url="https://relay.test/api/budget/bank/callback")


def link(sync, bank):
    sync.start("BoursoBank", "FR")
    return sync.finish(bank.started[-1]["state"], "code-1")


def test_start_asks_the_bank_page_with_a_one_time_state_and_the_bank_consent_length(sync, bank):
    url = sync.start("BoursoBank", "FR")
    assert url.startswith("https://bank.test/auth")
    assert bank.started[0]["days"] == 90
    assert len(bank.started[0]["state"]) >= 32


def test_an_unknown_bank_is_refused(sync):
    with pytest.raises(LinkRefused):
        sync.start("Banque Inconnue", "FR")


def test_finish_creates_the_account_imports_and_sets_the_opening_balance(sync, bank, tools):
    linked = link(sync, bank)

    assert [a["name"] for a in linked] == ["BoursoBank · Compte joint"]
    account = tools.store.rows("account")[0]
    lines = tools.store.rows("transactions", account_id=account["id"])
    assert {t["external_id"] for t in lines} == {"r1", "r2"}
    # opening balance + fetched lines = the bank's balance today
    assert account["opening_balance"] + sum(t["amount"] for t in lines) == 245750
    assert bank.asked_from == [date(2026, 12, 18) - timedelta(days=90)]


def test_a_state_works_once_only(sync, bank):
    link(sync, bank)
    with pytest.raises(LinkRefused):
        sync.finish(bank.started[-1]["state"], "code-1")


def test_an_unknown_or_old_state_is_refused(sync, bank, clock):
    with pytest.raises(LinkRefused):
        sync.finish("forged", "code-1")
    sync.start("BoursoBank", "FR")
    clock["now"] = NOW + timedelta(minutes=31)
    with pytest.raises(LinkRefused):
        sync.finish(bank.started[-1]["state"], "code-1")


def test_relinking_the_same_bank_account_keeps_the_budget_account(sync, bank, tools):
    link(sync, bank)
    link(sync, bank)
    assert len(tools.store.rows("account")) == 1
    assert len(sync.links()) == 1


def test_links_never_show_the_session_id(sync, bank):
    link(sync, bank)
    shown = sync.links()[0]
    assert "session_id" not in shown and "sess-1" not in str(shown)
    assert shown["aspsp"] == "BoursoBank" and shown["valid_until"].startswith("2027-03-18")
    assert shown["status"] == "active"


def test_fetch_takes_new_lines_from_a_few_days_before_the_last_one(sync, bank, tools, clock):
    link(sync, bank)
    bank.lines["uid-1"].append({"external_id": "r3", "date": "2026-12-19", "amount": -100, "label": "PRLV EDF"})
    clock["now"] = NOW + timedelta(days=1)

    result = sync.fetch_all()

    assert result == {"links": 1, "added": 1, "failed": 0}
    assert bank.asked_from[-1] == date(2026, 12, 5) - timedelta(days=5)
    assert sync.links()[0]["last_fetch_at"].startswith("2026-12-19")


def test_a_balance_gap_is_recorded(sync, bank):
    link(sync, bank)
    bank.balances["uid-1"] = 245000
    sync.fetch_all()
    assert sync.links()[0]["balance_gap"] == -750


def test_an_ended_consent_marks_the_link_expired(sync, bank):
    link(sync, bank)
    bank.fail = BankApiError(401, "EXPIRED_SESSION")
    assert sync.fetch_all()["failed"] == 1
    shown = sync.links()[0]
    assert shown["status"] == "expired"
    assert shown["last_error"] == "BANK_LINK_EXPIRED"


def test_a_bank_outage_keeps_the_link_and_records_the_error(sync, bank):
    link(sync, bank)
    bank.fail = BankApiError(408, "ASPSP_TIMEOUT")
    sync.fetch_all()
    shown = sync.links()[0]
    assert shown["status"] == "active" and shown["last_error"] == "BANK_UNAVAILABLE"


def test_expired_links_are_not_fetched(sync, bank):
    link(sync, bank)
    bank.fail = BankApiError(401, "REVOKED_SESSION")
    sync.fetch_all()
    bank.fail = None
    assert sync.fetch_all()["links"] == 0


def test_unlink_closes_the_bank_session_and_keeps_the_lines(sync, bank, tools):
    link(sync, bank)
    sync.unlink(sync.links()[0]["id"])
    assert bank.closed == ["sess-1"]
    assert sync.links() == []
    assert len(tools.store.rows("transactions")) == 2


def test_unlink_an_unknown_link(sync):
    with pytest.raises(LookupError):
        sync.unlink("nope")


def test_mario_reads_the_bank_status_without_secrets(sync, bank, tools):
    link(sync, bank)
    status = tools.call("mario", "budget_bank_status", {})
    assert [s["aspsp"] for s in status["links"]] == ["BoursoBank"]
    assert "sess-1" not in str(status) and "account_uid" not in str(status)
    assert status["links"][0]["status"] == "active"


def test_mario_cannot_pass_arguments_to_the_bank_status(tools):
    from budget_tools import BudgetError
    with pytest.raises(BudgetError) as caught:
        tools.call("mario", "budget_bank_status", {"link": "x"})
    assert caught.value.code == "INVALID_ARGUMENTS"
