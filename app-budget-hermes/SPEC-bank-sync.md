# Bank sync — framing (draft, 2026-12-18)

Status: **framing**; provider and banks agreed 2026-12-18, relay surface and error codes not yet. Once agreed, the relay routes and error codes move into
`SPEC-budget-hermes.md` (§5, §6) and this file keeps only the rationale.

## 1. Goal

The relay fetches the household's bank transactions by itself, twice a day, instead of Mario reading PDF
statements. Statements stay accepted as a fallback (bank not covered, link expired).

## 2. Decisions taken (2026-12-18)

| Topic | Decision |
|---|---|
| Provider | Enable Banking (chosen 2026-12-18 over Bridge, whose production access is a sales contract aimed at businesses), "restricted production" mode: free for a private individual reading accounts they linked themselves, no commercial use ([terms](https://enablebanking.com/terms)). GoCardless Bank Account Data is closed to new signups since July 2025; Powens and Bridge are B2B contracts. |
| Banks, first | Crédit Mutuel de Bretagne and BoursoBank, both listed by Enable Banking (BoursoBank checked by the owner, 2026-12-18). |
| Account | Joint account: one of the two holders gives the consent at the bank. Both own it, so it stays within "own accounts". |
| What arrives | Every fetched transaction enters the budget with status `to_review`. Mario proposes categories, the household validates. Mario prepares, never executes. |
| Frequency | Twice a day (07:00 and 19:00 Europe/Paris), under the PSD2 limit of about 4 unattended reads per day per account. |

## 3. How it works

1. **Link.** In the app, Settings → "Relier une banque" → pick the bank. The relay asks Enable Banking for an
   authorisation URL (`POST /auth`, `valid_until` = today + 180 days, redirect to the relay), the app opens it in
   the browser, the holder approves in the bank's app, the bank redirects to the relay callback, the relay opens
   the session (`POST /sessions`) and keeps the session id and account uids. The app shows "Relié jusqu'au …".
2. **Fetch.** A relay job, twice a day, per linked account: `GET /accounts/{uid}/transactions?date_from=<last
   booked date − 5 days>`, following `continuation_key`. Only booked transactions (`BOOK`) are kept; pending ones
   are skipped until booked.
3. **No duplicates.** Each transaction keeps the bank's reference (`entry_reference`, else `transaction_id`) in a
   new `external_id` column, unique per account. Without a reference, a hash of (date, amount, label) stands in.
   The 5-day overlap in step 2 is safe because of this.
4. **Balance check.** At link time the bank balance becomes the account's opening balance (if the account is
   new). At each fetch the relay compares the bank balance with the computed one; a gap shows in the review
   figures (`balance_gap`), Mario explains it.
5. **Expiry.** The consent ends after 180 days. The app's background check (the review worker) also reads the
   link's `valid_until` and notifies 14 days before, then on expiry. Re-linking is step 1 again.
6. **Unlink.** Settings → "Délier": the relay closes the session (`DELETE /sessions/{id}`) and forgets it. Past
   transactions stay.

## 4. Security

- **The application's private key** (Enable Banking signs every API call with a JWT made from it) lives in one
  file on the relay data volume, `/data/secrets/enablebanking.pem`, mode 600, readable by the relay only. Never
  in the Coolify stack variables (they are read by every container), never in git, never logged. Its presence is
  checked without printing it. Installing it on the VPS is a manual step with the owner's OK.
- **Session ids** are bearer secrets for reading the accounts: stored in `budget.db`, never logged, never sent to
  the app or to Mario (the app sees bank name, account label, `valid_until`, last fetch).
- **Read only.** Account information only; payment initiation is out of scope.
- **budget.db is encrypted at rest** (SQLCipher, decided 2026-12-18): the 64-hex key lives in
  `/data/secrets/budget.key`, mode 600, next to the Enable Banking key. Chosen by the owner over OpenBao: simpler, but
  the key sits on the same disk, so it protects a copy of `budget.db` taken alone (backup, stray file), not a reader of
  the whole volume. The WebUI attachments (PDF statements) stay clear text.

## 5. Relay surface (built 2026-12-18)

- Tables `bank_link (id, aspsp, country, identification_hash UNIQUE, account_uid, account_id → account, session_id,
  valid_until, status active|expired, last_fetch_at, last_error, balance_gap)` and `bank_link_request (state, aspsp,
  country, created_at)`, outside change_log; column `transactions.external_id`, unique per account when set.
- Secrets: `BANK_SECRETS_DIR` (default `/data/secrets`) holds `enablebanking.app_id` and `enablebanking.pem`,
  owner-only; `BANK_REDIRECT_URL` defaults to the public callback. Without the files the bank routes answer 503.
- Routes, budget token: `GET /api/budget/bank/banks` → `{banks: [{name, max_days}]}` (France);
  `POST /api/budget/bank/links` `{aspsp}` → `{auth_url}`; `GET /api/budget/bank/links` → `{links: [{id, aspsp,
  account_id, valid_until, status, last_fetch_at, last_error, balance_gap}]}`; `DELETE /api/budget/bank/links/{id}`.
- `GET /api/budget/bank/callback?state&code|error` (no token; the 32-byte state is single-use, 30 min) answers a small
  HTML page and links each bank account: a known `identification_hash` keeps its budget account, a new one creates
  "<bank> · <account name>" and takes the bank balance as its opening point after the first 90 days are imported.
- Fetch: 07:00 and 19:00 Europe/Paris, from 5 days before the last bank line. Errors: `BANK_LINK_EXPIRED` 409 (link
  marked `expired`, no more fetches until relinked), `BANK_UNAVAILABLE` 502 (503 when not configured),
  `INVALID_ARGUMENTS` 400 (unknown bank, bad body), `BUDGET_NOT_FOUND` 404 (unknown link).
- Mario: read-only tool `budget_bank_status` (no argument) → the same `links` as the app sees. He cannot link,
  unlink or fetch.

## 6. Open points

1. Who links: the account is joint; the holder who links is the one who must re-approve every 180 days.

## 7. Order of work

1. Create the Enable Banking application (owner, in their control panel), download the key, install it on the VPS
   (with OK), read the exact ASPSP names of CMB and BoursoBank from `GET /aspsps?country=FR`.
2. Relay: Enable Banking client (JWT signing, auth, sessions, transactions) tested against recorded answers.
3. Relay: `external_id` + dedup import, then the fetch job, then the link routes and callback.
4. App: Settings → link / unlink / status; expiry notice in the background check.
5. Mario: `budget_bank_status`, skill update (statements become the fallback).
