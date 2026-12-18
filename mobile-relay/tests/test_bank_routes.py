"""The bank sync's HTTP side (SPEC-bank-sync §5): link routes behind the budget token, the bank's callback, the
Enable Banking secrets read from files, and the twice-a-day schedule."""
import json
import sys
from datetime import datetime
from pathlib import Path
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import bank_service
import database
import server
from bank_enable import BankApiError, EnableBanking

ADMIN = {"Authorization": "Bearer admin-test"}
PARIS = ZoneInfo("Europe/Paris")


class FakeBank:
    fail = None

    def aspsps(self, country):
        if self.fail:
            raise self.fail
        return [{"name": "BoursoBank", "country": "FR", "max_days": 180},
                {"name": "Crédit Mutuel de Bretagne", "country": "FR", "max_days": 180}]

    def start_link(self, aspsp, country, *, redirect_url, state, days):
        self.state = state
        return f"https://bank.test/auth?state={state}"

    def open_session(self, code):
        return {"session_id": "sess-secret", "valid_until": "2027-06-16T09:00:00+00:00",
                "accounts": [{"uid": "uid-1", "name": "Compte joint", "identification_hash": "h1"}]}

    def transactions(self, uid, date_from):
        return [{"external_id": "r1", "date": "2026-12-10", "amount": -4250, "label": "CB CARREFOUR"}]

    def balance(self, uid):
        return 100000

    def close_session(self, session_id):
        self.closed = session_id


@pytest.fixture
def bank():
    return FakeBank()


@pytest.fixture
def client(tmp_path, monkeypatch, bank):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("BUDGET_DB_PATH", str(tmp_path / "budget.db"))
    monkeypatch.setenv("MOBILE_RELAY_ADMIN_TOKEN", "admin-test")
    monkeypatch.setenv("HERMES_PROFILE_TOKENS", json.dumps({"mario": "mario-test"}))
    monkeypatch.setattr(bank_service, "bank_client", lambda: bank)
    with TestClient(server.app) as client:
        yield client


@pytest.fixture
def auth(client):
    token = client.post("/api/budget/app-token", headers=ADMIN).json()["token"]
    return {"Authorization": "Bearer " + token}


def linked(client, auth, bank):
    client.post("/api/budget/bank/links", headers=auth, json={"aspsp": "BoursoBank"})
    return client.get("/api/budget/bank/callback", params={"state": bank.state, "code": "c"})


def test_bank_routes_need_the_budget_token(client):
    assert client.get("/api/budget/bank/banks").status_code == 401
    assert client.get("/api/budget/bank/links").status_code == 401
    assert client.post("/api/budget/bank/links", json={"aspsp": "BoursoBank"}).status_code == 401
    assert client.delete("/api/budget/bank/links/x").status_code == 401


def test_the_app_lists_the_french_banks(client, auth):
    banks = client.get("/api/budget/bank/banks", headers=auth).json()["banks"]
    assert [b["name"] for b in banks] == ["BoursoBank", "Crédit Mutuel de Bretagne"]


def test_linking_gives_the_bank_page_then_the_callback_links(client, auth, bank):
    started = client.post("/api/budget/bank/links", headers=auth, json={"aspsp": "BoursoBank"})
    assert started.status_code == 200
    assert started.json()["auth_url"].startswith("https://bank.test/auth")

    page = client.get("/api/budget/bank/callback", params={"state": bank.state, "code": "c"})

    assert page.status_code == 200 and "text/html" in page.headers["content-type"]
    assert "BoursoBank · Compte joint" in page.text
    links = client.get("/api/budget/bank/links", headers=auth).json()["links"]
    assert [link["aspsp"] for link in links] == ["BoursoBank"]
    assert "sess-secret" not in json.dumps(links)


def test_an_unknown_bank_is_invalid_arguments(client, auth):
    answer = client.post("/api/budget/bank/links", headers=auth, json={"aspsp": "Nope"})
    assert answer.status_code == 400 and answer.json()["error_code"] == "INVALID_ARGUMENTS"
    assert client.post("/api/budget/bank/links", headers=auth, json={}).status_code == 400


def test_a_forged_callback_links_nothing(client, auth):
    page = client.get("/api/budget/bank/callback", params={"state": "forged", "code": "c"})
    assert page.status_code == 400 and "text/html" in page.headers["content-type"]
    assert client.get("/api/budget/bank/links", headers=auth).json()["links"] == []


def test_a_refusal_at_the_bank_is_shown_without_linking(client, auth, bank):
    client.post("/api/budget/bank/links", headers=auth, json={"aspsp": "BoursoBank"})
    page = client.get("/api/budget/bank/callback", params={"state": bank.state, "error": "access_denied",
                                                           "error_description": "<script>x</script>"})
    assert page.status_code == 400 and "<script>" not in page.text
    assert client.get("/api/budget/bank/links", headers=auth).json()["links"] == []


def test_unlink(client, auth, bank):
    linked(client, auth, bank)
    link_id = client.get("/api/budget/bank/links", headers=auth).json()["links"][0]["id"]
    assert client.delete(f"/api/budget/bank/links/{link_id}", headers=auth).status_code == 200
    assert bank.closed == "sess-secret"
    missing = client.delete("/api/budget/bank/links/nope", headers=auth)
    assert missing.status_code == 404 and missing.json()["error_code"] == "BUDGET_NOT_FOUND"


@pytest.mark.parametrize("error, code, status", [(BankApiError(401, "EXPIRED_SESSION"), "BANK_LINK_EXPIRED", 409),
                                                 (BankApiError(429, "ASPSP_RATE_LIMIT_EXCEEDED"), "BANK_UNAVAILABLE",
                                                  502)])
def test_bank_errors_use_the_spec_codes(client, auth, bank, error, code, status):
    bank.fail = error
    answer = client.get("/api/budget/bank/banks", headers=auth)
    assert answer.status_code == status and answer.json()["error_code"] == code


def test_without_secrets_the_bank_is_unavailable(client, auth, monkeypatch):
    monkeypatch.setattr(bank_service, "bank_client", lambda: None)
    answer = client.get("/api/budget/bank/banks", headers=auth)
    assert answer.status_code == 503 and answer.json()["error_code"] == "BANK_UNAVAILABLE"


# ── Secrets ──────────────────────────────────────────────────────────────────

def secrets_dir(tmp_path, pem_mode=0o600):
    folder = tmp_path / "secrets"
    folder.mkdir()
    (folder / "enablebanking.app_id").write_text("app-123\n")
    (folder / "enablebanking.pem").write_text("-----BEGIN PRIVATE KEY-----\nx\n-----END PRIVATE KEY-----\n")
    for f in folder.iterdir():
        f.chmod(0o600)
    (folder / "enablebanking.pem").chmod(pem_mode)
    return str(folder)


def test_the_client_is_built_from_the_secret_files(tmp_path, monkeypatch):
    monkeypatch.setenv("BANK_SECRETS_DIR", secrets_dir(tmp_path))
    client = bank_service.load_client()
    assert isinstance(client, EnableBanking)
    assert client._app_id == "app-123"


def test_no_secret_files_means_no_bank(tmp_path, monkeypatch):
    monkeypatch.setenv("BANK_SECRETS_DIR", str(tmp_path / "none"))
    assert bank_service.load_client() is None


def test_a_key_others_can_read_is_refused(tmp_path, monkeypatch):
    monkeypatch.setenv("BANK_SECRETS_DIR", secrets_dir(tmp_path, pem_mode=0o644))
    with pytest.raises(ValueError):
        bank_service.load_client()


# ── Schedule ─────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("now, expected", [
    (datetime(2026, 12, 18, 6, 0, tzinfo=PARIS), datetime(2026, 12, 18, 7, 0, tzinfo=PARIS)),
    (datetime(2026, 12, 18, 7, 0, tzinfo=PARIS), datetime(2026, 12, 18, 19, 0, tzinfo=PARIS)),
    (datetime(2026, 12, 18, 20, 0, tzinfo=PARIS), datetime(2026, 12, 19, 7, 0, tzinfo=PARIS)),
    (datetime(2027, 3, 28, 5, 0, tzinfo=PARIS), datetime(2027, 3, 28, 7, 0, tzinfo=PARIS)),  # summer time day
])
def test_fetches_run_at_seven_and_nineteen_paris_time(now, expected):
    assert bank_service.next_fetch(now) == expected


def test_the_scheduled_fetch_runs_every_active_link(client, auth, bank):
    linked(client, auth, bank)
    assert server._bank_fetch_once() == {"links": 1, "added": 0, "failed": 0}


def test_the_scheduled_fetch_does_nothing_without_secrets(client, monkeypatch):
    monkeypatch.setattr(bank_service, "bank_client", lambda: None)
    assert server._bank_fetch_once() is None
