"""Enable Banking client for the bank sync (SPEC-bank-sync §3). Read access only.

Every call is signed with a short-lived RS256 JWT made from the application's private key. Nothing here logs or
returns the key, the token or the session id in an error."""
from __future__ import annotations

import hashlib
from datetime import date, datetime, timedelta
from decimal import Decimal
from typing import Callable

import httpx
import jwt

BASE_URL = "https://api.enablebanking.com"
TOKEN_SECONDS = 3600
LINK_OVER = {"EXPIRED_SESSION", "REVOKED_SESSION", "CLOSED_SESSION", "SESSION_DOES_NOT_EXIST"}
DEFAULT_LABEL = "Opération bancaire"


class BankApiError(Exception):
    """An Enable Banking refusal: its text code, and whether the bank link is over (consent ended)."""

    def __init__(self, status: int, code: str | None):
        super().__init__(f"Enable Banking answered {status} {code or ''}".strip())
        self.status = status
        self.code = code
        self.link_over = code in LINK_OVER


class EnableBanking:
    def __init__(self, app_id: str, private_key_pem: bytes, *, transport: httpx.BaseTransport | None = None,
                 now: Callable[[], datetime] | None = None):
        self._app_id = app_id
        self._key = private_key_pem
        self._now = now or (lambda: datetime.now().astimezone())
        self._http = httpx.Client(base_url=BASE_URL, transport=transport, timeout=30)

    def aspsps(self, country: str) -> list[dict]:
        reply = self._call("GET", "/aspsps", params={"country": country, "psu_type": "personal"})
        return [{"name": a["name"], "country": a["country"], "max_days": a["maximum_consent_validity"] // 86400}
                for a in reply["aspsps"]]

    def start_link(self, aspsp: str, country: str, *, redirect_url: str, state: str, days: int) -> str:
        """The bank page where the holder approves; the bank then sends them to [redirect_url] with a code."""
        until = (self._now() + timedelta(days=days)).isoformat()
        body = {"access": {"valid_until": until}, "aspsp": {"name": aspsp, "country": country}, "state": state,
                "redirect_url": redirect_url, "psu_type": "personal"}
        return self._call("POST", "/auth", json=body)["url"]

    def open_session(self, code: str) -> dict:
        reply = self._call("POST", "/sessions", json={"code": code})
        return {"session_id": reply["session_id"], "valid_until": reply["access"]["valid_until"],
                "accounts": [{"uid": a.get("uid"), "name": a.get("name"), "currency": a.get("currency"),
                              "identification_hash": a.get("identification_hash")} for a in reply["accounts"]]}

    def transactions(self, account_uid: str, date_from: date) -> list[dict]:
        """Booked transactions since [date_from] (included), as budget lines, every page followed."""
        params = {"date_from": date_from.isoformat(), "transaction_status": "BOOK"}
        lines, seen = [], {}
        while True:
            reply = self._call("GET", f"/accounts/{account_uid}/transactions", params=params)
            for raw in reply.get("transactions") or []:
                if raw.get("status", "BOOK") != "BOOK":
                    continue
                line = to_transaction(raw)
                if line["external_id"].startswith("h:"):  # identical lines without reference stay distinct
                    n = seen[line["external_id"]] = seen.get(line["external_id"], 0) + 1
                    if n > 1:
                        line["external_id"] += f"#{n}"
                lines.append(line)
            key = reply.get("continuation_key")
            if not key:
                return lines
            params = {**params, "continuation_key": key}

    def balance(self, account_uid: str) -> int:
        """The booked balance in cents (closing booked first, then the others the bank gives)."""
        balances = self._call("GET", f"/accounts/{account_uid}/balances")["balances"]
        order = ["CLBD", "ITBD", "XPCD", "CLAV", "ITAV"]
        best = min(balances, key=lambda b: order.index(b["balance_type"]) if b["balance_type"] in order else 99)
        return to_cents(best["balance_amount"]["amount"], "CRDT")

    def close_session(self, session_id: str) -> None:
        self._call("DELETE", f"/sessions/{session_id}")

    def _token(self) -> str:
        now = int(self._now().timestamp())
        claims = {"iss": "enablebanking.com", "aud": "api.enablebanking.com", "iat": now, "exp": now + TOKEN_SECONDS}
        return jwt.encode(claims, self._key, algorithm="RS256", headers={"kid": self._app_id})

    def _call(self, method: str, path: str, **kw) -> dict:
        response = self._http.request(method, path, headers={"Authorization": f"Bearer {self._token()}"}, **kw)
        if response.status_code >= 400:
            try:
                code = response.json().get("error")
            except ValueError:
                code = None
            raise BankApiError(response.status_code, code)
        return response.json()


def to_cents(amount: str, indicator: str) -> int:
    """Enable Banking gives a positive decimal string and a direction; the budget wants signed cents."""
    cents = int((abs(Decimal(amount)) * 100).to_integral_value())
    if Decimal(amount) < 0 and indicator == "CRDT":  # a signed balance stays as the bank gives it
        return -cents
    return -cents if indicator == "DBIT" else cents


def to_transaction(raw: dict) -> dict:
    amount = to_cents(raw["transaction_amount"]["amount"], raw["credit_debit_indicator"])
    day = raw.get("booking_date") or raw.get("value_date") or raw.get("transaction_date")
    party = raw.get("creditor") if amount < 0 else raw.get("debtor")
    label = " ".join(raw.get("remittance_information") or []).strip() or (party or {}).get("name") or DEFAULT_LABEL
    ref = raw.get("entry_reference")
    if not ref:
        stamp = "|".join([day or "", str(amount), label, raw.get("value_date") or ""])
        ref = "h:" + hashlib.sha256(stamp.encode()).hexdigest()[:24]
    return {"external_id": ref, "date": day, "amount": amount, "label": label}
