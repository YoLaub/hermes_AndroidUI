"""The Enable Banking client (SPEC-bank-sync §3): signed calls, link, sessions, transactions, balances.

The network is replaced by httpx.MockTransport; the answers follow the shapes of the Enable Banking API reference."""
import json
import sys
from datetime import date, datetime, timezone
from pathlib import Path

import httpx
import jwt
import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from bank_enable import BankApiError, EnableBanking, to_cents, to_transaction

NOW = datetime(2026, 12, 18, 9, 0, tzinfo=timezone.utc)


@pytest.fixture(scope="module")
def key():
    private = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    pem = private.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                serialization.NoEncryption())
    return pem, private.public_key()


class FakeApi:
    def __init__(self):
        self.seen = []
        self.replies = []

    def __call__(self, request):
        self.seen.append(request)
        status, body = self.replies.pop(0)
        return httpx.Response(status, json=body)


@pytest.fixture
def api():
    return FakeApi()


@pytest.fixture
def bank(key, api):
    return EnableBanking("app-123", key[0], transport=httpx.MockTransport(api), now=lambda: NOW)


def test_every_call_is_signed_with_the_application_key(bank, api, key):
    api.replies.append((200, {"aspsps": []}))
    bank.aspsps("FR")
    token = api.seen[0].headers["Authorization"].removeprefix("Bearer ")
    assert jwt.get_unverified_header(token)["kid"] == "app-123"
    claims = jwt.decode(token, key[1], algorithms=["RS256"], audience="api.enablebanking.com",
                        options={"verify_exp": False, "verify_iat": False})
    assert claims["iss"] == "enablebanking.com"
    assert claims["exp"] - claims["iat"] <= 3600
    assert str(api.seen[0].url) == "https://api.enablebanking.com/aspsps?country=FR&psu_type=personal"


def test_aspsps_lists_names_and_consent_length(bank, api):
    api.replies.append((200, {"aspsps": [{"name": "BoursoBank", "country": "FR", "maximum_consent_validity": 15552000,
                                          "logo": "x", "psu_types": ["personal"], "auth_methods": [], "beta": False}]}))
    assert bank.aspsps("FR") == [{"name": "BoursoBank", "country": "FR", "max_days": 180}]


def test_start_link_asks_for_a_personal_read_access(bank, api):
    api.replies.append((200, {"url": "https://auth.enablebanking.com/ais/start?sessionid=x", "authorization_id": "a"}))
    url = bank.start_link("BoursoBank", "FR", redirect_url="https://relay.test/api/budget/bank/callback",
                          state="s1", days=180)
    body = json.loads(api.seen[0].content)
    assert url.startswith("https://auth.enablebanking.com/")
    assert api.seen[0].method == "POST" and api.seen[0].url.path == "/auth"
    assert body == {"access": {"valid_until": "2027-06-16T09:00:00+00:00"},
                    "aspsp": {"name": "BoursoBank", "country": "FR"}, "state": "s1",
                    "redirect_url": "https://relay.test/api/budget/bank/callback", "psu_type": "personal"}


def test_open_session_keeps_ids_and_accounts(bank, api):
    api.replies.append((200, {"session_id": "sess-1", "access": {"valid_until": "2027-06-16T09:00:00+00:00"},
                              "accounts": [{"uid": "acc-1", "name": "Compte joint", "currency": "EUR",
                                            "account_id": {"iban": "FR76..."}, "identification_hash": "h1",
                                            "identification_hashes": ["h1"]}]}))
    session = bank.open_session("code-1")
    assert json.loads(api.seen[0].content) == {"code": "code-1"}
    assert session == {"session_id": "sess-1", "valid_until": "2027-06-16T09:00:00+00:00",
                       "accounts": [{"uid": "acc-1", "name": "Compte joint", "currency": "EUR",
                                     "identification_hash": "h1"}]}


def tx(ref, amount, indicator, status="BOOK", **kw):
    return {"entry_reference": ref, "transaction_amount": {"currency": "EUR", "amount": amount},
            "credit_debit_indicator": indicator, "status": status, "booking_date": "2026-12-10",
            "value_date": "2026-12-09", "remittance_information": ["CB CARREFOUR 09/12"], **kw}


def test_transactions_follow_the_pages_and_keep_booked_ones_only(bank, api):
    api.replies.append((200, {"transactions": [tx("r1", "42.50", "DBIT"), tx("r2", "3.00", "DBIT", "PDNG")],
                              "continuation_key": "next"}))
    api.replies.append((200, {"transactions": [tx("r3", "1500", "CRDT")], "continuation_key": None}))
    got = bank.transactions("acc-1", date(2026, 12, 1))
    assert [t["external_id"] for t in got] == ["r1", "r3"]
    assert api.seen[0].url.params["date_from"] == "2026-12-01"
    assert api.seen[0].url.params["transaction_status"] == "BOOK"
    assert api.seen[1].url.params["continuation_key"] == "next"


def test_balances_prefer_the_booked_closing_balance(bank, api):
    api.replies.append((200, {"balances": [
        {"name": "Dispo", "balance_type": "CLAV", "balance_amount": {"currency": "EUR", "amount": "900.00"}},
        {"name": "Comptable", "balance_type": "CLBD", "balance_amount": {"currency": "EUR", "amount": "-12.34"}}]}))
    assert bank.balance("acc-1") == -1234


def test_close_session(bank, api):
    api.replies.append((200, {"message": "OK"}))
    bank.close_session("sess-1")
    assert api.seen[0].method == "DELETE" and api.seen[0].url.path == "/sessions/sess-1"


@pytest.mark.parametrize("code, expired", [("EXPIRED_SESSION", True), ("REVOKED_SESSION", True),
                                           ("CLOSED_SESSION", True), ("SESSION_DOES_NOT_EXIST", True),
                                           ("ASPSP_TIMEOUT", False)])
def test_errors_say_whether_the_link_is_over(bank, api, code, expired):
    api.replies.append((401 if expired else 408, {"message": "x", "error": code}))
    with pytest.raises(BankApiError) as caught:
        bank.balance("acc-1")
    assert caught.value.code == code
    assert caught.value.link_over is expired


def test_errors_never_carry_the_token(bank, api):
    api.replies.append((500, {"message": "boom"}))
    with pytest.raises(BankApiError) as caught:
        bank.balance("acc-1")
    assert "Bearer" not in str(caught.value) and "eyJ" not in str(caught.value)


@pytest.mark.parametrize("amount, indicator, cents", [("42.50", "DBIT", -4250), ("1500", "CRDT", 150000),
                                                      ("0.1", "DBIT", -10), ("-7.00", "DBIT", -700)])
def test_amounts_become_signed_cents(amount, indicator, cents):
    assert to_cents(amount, indicator) == cents


def test_a_transaction_becomes_a_budget_line():
    line = to_transaction(tx("r1", "42.50", "DBIT", creditor={"name": "CARREFOUR"}))
    assert line == {"external_id": "r1", "date": "2026-12-10", "amount": -4250, "label": "CB CARREFOUR 09/12"}


def test_without_bank_reference_a_stable_hash_stands_in():
    a = tx(None, "42.50", "DBIT")
    assert to_transaction(a)["external_id"] == to_transaction(dict(a))["external_id"]
    assert to_transaction(a)["external_id"].startswith("h:")
    assert to_transaction(a)["external_id"] != to_transaction(tx(None, "42.51", "DBIT"))["external_id"]


def test_label_falls_back_to_the_other_party_then_a_default():
    assert to_transaction(tx("r", "1", "DBIT", remittance_information=[], creditor={"name": "EDF"}))["label"] == "EDF"
    assert to_transaction(tx("r", "1", "CRDT", remittance_information=None, debtor={"name": "CAF"}))["label"] == "CAF"
    assert to_transaction(tx("r", "1", "DBIT", remittance_information=None))["label"] == "Opération bancaire"


def test_two_identical_lines_without_reference_both_stay(bank, api):
    same = tx(None, "2.00", "DBIT")
    api.replies.append((200, {"transactions": [same, dict(same)], "continuation_key": None}))
    ids = [t["external_id"] for t in bank.transactions("acc-1", date(2026, 12, 1))]
    assert len(set(ids)) == 2
