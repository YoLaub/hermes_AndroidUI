"""Bank sync (SPEC-bank-sync §3): link a bank account through Enable Banking, then fetch its lines into the budget.

[bank] is the Enable Banking client (or a fake in tests). Session ids stay in budget.db and never leave this module's
public answers; errors are reduced to the spec codes BANK_LINK_EXPIRED and BANK_UNAVAILABLE."""
from __future__ import annotations

import secrets
from datetime import date, datetime, timedelta

import httpx
from bank_enable import BankApiError
from budget_store import Op
from budget_tools import ACTOR, BudgetTools

FIRST_FETCH_DAYS = 90
OVERLAP_DAYS = 5
STATE_MINUTES = 30
MAX_CONSENT_DAYS = 180
PUBLIC_FIELDS = ("id", "aspsp", "account_id", "valid_until", "status", "last_fetch_at", "last_error", "balance_gap")


class LinkRefused(Exception):
    """Unknown bank, or a callback whose state is unknown, used or too old."""


class BankSync:
    def __init__(self, tools: BudgetTools, bank, *, redirect_url: str):
        self.tools = tools
        self.store = tools.store
        self.bank = bank
        self.redirect_url = redirect_url

    def start(self, aspsp: str, country: str) -> str:
        """The bank page where the holder approves the read access."""
        known = {a["name"]: a for a in self.bank.aspsps(country)}
        if aspsp not in known:
            raise LinkRefused(f"unknown bank: {aspsp}")
        state = secrets.token_urlsafe(32)
        self.store.add_bank_request(state, aspsp, country)
        days = min(MAX_CONSENT_DAYS, known[aspsp]["max_days"])
        return self.bank.start_link(aspsp, country, redirect_url=self.redirect_url, state=state, days=days)

    def finish(self, state: str, code: str) -> list:
        """The bank sent the holder back: opens the session, maps each bank account to a budget account, fetches."""
        request = self.store.take_bank_request(state)
        if request is None or self._age_minutes(request["created_at"]) > STATE_MINUTES:
            raise LinkRefused("unknown or expired link request")
        session = self.bank.open_session(code)
        linked = []
        for account in session["accounts"]:
            if not account.get("uid") or not account.get("identification_hash"):
                continue
            existing = self.store.bank_link_by_hash(account["identification_hash"])
            name = f"{request['aspsp']} · {account.get('name') or 'Compte'}"
            account_id = existing["account_id"] if existing else self.tools.call(
                "mario", "budget_upsert_account", {"name": name[:100], "type": "checking", "opening_balance": 0})["id"]
            link_id = self.store.save_bank_link(
                aspsp=request["aspsp"], country=request["country"], identification_hash=account["identification_hash"],
                account_uid=account["uid"], account_id=account_id, session_id=session["session_id"],
                valid_until=session["valid_until"])
            self._fetch(self._link(link_id), first=existing is None)
            linked.append({"id": link_id, "name": name})
        return linked

    def fetch_all(self) -> dict:
        """One pass over the active links; a failing link never stops the others."""
        added = failed = 0
        active = [link for link in self.store.bank_links() if link["status"] == "active"]
        for link in active:
            try:
                added += self._fetch(link)
            except (BankApiError, httpx.HTTPError) as error:
                failed += 1
                over = isinstance(error, BankApiError) and error.link_over
                self.store.update_bank_link(link["id"], last_error="BANK_LINK_EXPIRED" if over else "BANK_UNAVAILABLE",
                                            **({"status": "expired"} if over else {}))
        return {"links": len(active), "added": added, "failed": failed}

    def links(self) -> list:
        return [{field: link[field] for field in PUBLIC_FIELDS} for link in self.store.bank_links()]

    def unlink(self, link_id: str) -> None:
        link = self.store.delete_bank_link(link_id)
        if link is None:
            raise LookupError(f"bank link {link_id}")
        if not any(other["session_id"] == link["session_id"] for other in self.store.bank_links()):
            try:
                self.bank.close_session(link["session_id"])
            except (BankApiError, httpx.HTTPError):
                pass  # the consent ends on its own at valid_until

    # ── Internals ────────────────────────────────────────────────────────────

    def _fetch(self, link: dict, first: bool = False) -> int:
        account_id = link["account_id"]
        lines = self.store.rows("transactions", account_id=account_id)
        bank_dates = [t["date"] for t in lines if t.get("external_id")]
        today = date.fromisoformat(self.store.today())
        since = (date.fromisoformat(max(bank_dates)) - timedelta(days=OVERLAP_DAYS)) if bank_dates \
            else today - timedelta(days=FIRST_FETCH_DAYS)
        receipt = self.tools.import_bank_lines(account_id, link["aspsp"], self.bank.transactions(link["account_uid"],
                                                                                                 since))
        balance = self.bank.balance(link["account_uid"])
        account = self.store.rows("account", id=account_id)[0]
        total = sum(t["amount"] for t in self.store.rows("transactions", account_id=account_id))
        if first:  # a new account starts where the bank says it is
            self.store.apply(ACTOR, [Op.update("account", account_id, {"opening_balance": balance - total})])
            gap = 0
        else:
            gap = balance - (account["opening_balance"] + total)
        self.store.update_bank_link(link["id"], last_fetch_at=self.store._now(), last_error=None, balance_gap=gap)
        return receipt["rows"]

    def _link(self, link_id: str) -> dict:
        return next(link for link in self.store.bank_links() if link["id"] == link_id)

    def _age_minutes(self, created_at: str) -> float:
        return (self.store._clock() - datetime.fromisoformat(created_at)).total_seconds() / 60
