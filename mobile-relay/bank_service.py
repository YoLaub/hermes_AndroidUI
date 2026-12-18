"""Wiring of the bank sync on the relay (SPEC-bank-sync §3-5): Enable Banking secrets read from files, the BankSync
on the relay's budget, and the twice-a-day schedule (07:00 and 19:00 Europe/Paris)."""
from __future__ import annotations

import os
from datetime import datetime, time, timedelta
from typing import Optional
from zoneinfo import ZoneInfo

import budget_tools
from bank_enable import EnableBanking
from bank_sync import BankSync
from budget_crypto import read_owner_only

PARIS = ZoneInfo("Europe/Paris")
FETCH_TIMES = (time(7, 0), time(19, 0))
DEFAULT_REDIRECT = "https://mobile-relay-hermes.john-world.men/api/budget/bank/callback"


def load_client() -> Optional[EnableBanking]:
    """The Enable Banking client from BANK_SECRETS_DIR (enablebanking.app_id, enablebanking.pem), or None when the
    files are not there. Only the folder's path goes through the environment, never the key."""
    folder = os.environ.get("BANK_SECRETS_DIR", "/data/secrets")
    app_id = read_owner_only(os.path.join(folder, "enablebanking.app_id"))
    key = read_owner_only(os.path.join(folder, "enablebanking.pem"))
    if not app_id or not key:
        return None
    return EnableBanking(app_id, key.encode())


def bank_client():
    """The client used by the routes and the schedule (replaced in tests)."""
    return load_client()


def bank_sync() -> Optional[BankSync]:
    client = bank_client()
    if client is None:
        return None
    redirect = os.environ.get("BANK_REDIRECT_URL", DEFAULT_REDIRECT)
    return BankSync(budget_tools.tools_for(budget_tools.ACTOR), client, redirect_url=redirect)


def next_fetch(now: datetime) -> datetime:
    """The next fetch time strictly after [now], in Paris time."""
    local = now.astimezone(PARIS)
    for day in (local.date(), local.date() + timedelta(days=1)):
        for at in FETCH_TIMES:
            candidate = datetime.combine(day, at, tzinfo=PARIS)
            if candidate > local:
                return candidate
    raise AssertionError("unreachable")
