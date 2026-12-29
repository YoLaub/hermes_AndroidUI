# Gaston Hermes: development specification (v0)

The family app (two parents) moves into this repo, on the same pattern as Budget and TDAH. It replaces
`gaston-family-android`, `gaston-family-api` and `gaston-internal`. The old services stay up until §10 is done.

- **Decided**: approved by Yoann on 2026-12-24.
- **Proposal**: written for this spec, to be reviewed.

## 1. Principles (Decided)

1. What **Gaston** proposes waits for a parent: confirm or reject. Nothing Gaston writes is durable before that.
2. What **a parent does themselves** applies at once and can be undone. A parent never approves their own gesture.
3. When Gaston had to **interpret** a parent's words or a receipt, the parent first sees what was understood and
   confirms it on the spot.
4. A confirmation is never queued nor replayed automatically.

## 2. Architecture (Decided)

```
Parent phone, app :gaston
  -> HTTPS, one token per parent -> mobile-relay, package gaston/, base gaston.db
       -> private network -> Hermes gateway, profile gaston, POST /v1/responses
```

- Separate APK `:gaston` in `android-app/`, applicationId `store.johnworld.famille` kept.
- **The chat goes through the relay**, unlike Budget and TDAH. Those apps hold the WebUI password; on the second
  parent's phone it could open every other Hermes profile. The Gaston app holds its relay token and nothing else.
- The rules and stores of `gaston-family-api` are ported, not rewritten. `gaston-internal` becomes plain function calls
  (`gaston/reasoning/`): the prompts, the output validation and the bounded repairs are unchanged.
- A package rather than flat `gaston_*.py` files, because there are about forty modules.
- The `gaston` profile is not added to `profile_policy.py`: no mobile control. It gets no new MCP tool in this version.
- Isolation: a missing, locked or corrupt `gaston.db`, or an unreachable Hermes, must never stop the relay (mobile
  control, Budget and TDAH share the process). Stores open on first use.
- Accepted cost: when the relay is down, Gaston is down too.

## 3. Identity (Decided)

- One token per parent, typed once in the app. It opens `/api/gaston/*` only. Only its SHA-256 is stored.
- `POST /api/gaston/parent-tokens` `{parent_id}` (relay admin only) issues a token and revokes that parent's previous
  one; the other parent is untouched. At most **two** parents hold an active token: a third is refused (409).
- `DELETE /api/gaston/parent-tokens/{parent_id}` (relay admin only) revokes it, for a lost phone, and forgets that
  parent's notification devices.
- `parent_id` is the identifier already in the data (the Google subject), so history keeps its author after §10.
- Failed attempts count toward the relay's per-source blocking, as for Budget and TDAH.

## 4. Data

`gaston.db` (`GASTON_DB_PATH`, default `/data/gaston.db`), same tables as `gaston-family.db`, plus `parent_tokens` and
`gestures` (§6). The app keeps a read cache only. The file is not
encrypted at rest, as today (Budget's is).

**The wiki is no longer written** (Decided): confirmed menus and stock used to be copied to GitHub, nobody read the
copies back, and a GitHub outage blocked confirmations. `gaston-wiki` keeps what it holds.

## 5. API

Same routes, bodies and answers as `gaston-family-api/docs/android-parent-integration.md`, with `/v1` replaced by
`/api/gaston`, except:

- `POST /menu/book-swaps` applies at once and answers a confirmation, not a pending proposal. No notification.
- The writes listed in §6 also answer a `change_id`. `DELETE /inventory/{id}` answers `200 {"change_id"}`, not `204`.
- `POST /undo/{change_id}` is new.
- An unreadable PDF receipt answers `422`, not `503`: trying again would not help.
- `POST /shopping-lists/{id}/complete` puts the checked items at home (§6) and answers what is left to buy, with
  `restocked`. The list stays active under the same id. Nothing checked: `409`.
- Shopping items carry an `aisle` from a fixed list, computed by the relay. A direct add accepts `quantity_text`.
  `GET /shopping-lists/suggestions` lists what the family already named; the app filters it, offline too.
- `POST /inventory/shortages` `{label, status}` applies at once and lists the item. It accepts an `Idempotency-Key`.
- Confirming a receipt accepts `kept_items`, the positions of the ticked lines. Gaston flags doubtful lines with
  `needs_review`. The raw text of a receipt is never returned: it can hold payment or loyalty data (Decided).
- A conversation reply carries `understood`, up to six short criteria read in the parent's own words.
- `GET /menu/weeks/{monday}` reads one week, past ones included. `GET /weekly-planning-jobs/active` shows the plan in
  progress to both parents.
- `DELETE /recipe-book/{id}` answers `200 {"change_id"}`.
- `week_meals` and recipes carry a `drawing_id` once their picture exists (§7).

Errors keep the `{"detail"}` shape of the ported API. A rejected body is logged by field path and error type only.

## 6. Gestures and undo (Decided in principle, mechanism Proposal)

| Gesture | Undo |
|---|---|
| add, edit or delete a stock item | puts the row back exactly as it was |
| add a shopping item | removes it, if still unchecked on the active list |
| close the shopping list | the items come back checked; stock rows go back unless edited since |
| report a shortage | the stock row goes back; the item leaves the list if still unchecked |
| delete a book recipe | puts it back |
| put a book recipe on a slot | the slot shows its previous meal; unchecked items it added to the list go away |

Checking a shopping item and exchanging two slots are undone by doing them again.

Undo never overwrites a later change: if what the gesture wrote has changed since, it answers `409` and touches
nothing. A gesture is undone once, by the parent who made it. The log is purged after 90 days.

**Closing the list** (Decided): each checked item is recorded where the family already keeps it, so nothing appears twice;
an unknown one goes where its aisle suggests. Free-text quantities cannot be added up: a quantity still in stock is kept,
a finished one is replaced by what was bought.

## 7. What Gaston does unasked (Decided)

- **Notes of the day**, computed when `/today` is read: frozen items that tomorrow's meals use (`tasks`) and stock to
  use soon (`alerts`). Rules only, no model call.
- **Running low**: items out or low and not listed yet become one pending proposal, ten minutes after the last change. It
  sends no push, one waits at a time, and an item is proposed again only if it is stated again.
- **A picture per dish**, for confirmed menus and the family's book. Gaston writes an SVG once per dish name; only the
  name and ingredients are sent. The model's SVG is untrusted: the relay parses it and writes it again from a short list
  of shapes and attributes (`domain/dish_drawing.py`), and refuses anything else. Three refusals and the dish keeps an
  icon.

## 8. Notifications

FCM as today: data message, a pending validation or a failed weekly plan, both parents. The subject names a meal or an
item, never a person. The service account key lives in the relay's environment only.

## 9. App

Four tabs: Aujourd'hui, Repas, Courses, Gaston. No Décisions tab: a proposal is confirmed where it was asked for, and
Aujourd'hui gathers what still waits. Cooking mode, offline cache, widget and reminders are kept. The mock-ups in
`design/Gaston-refonte-export/` are the visual reference; the texts and rules of this spec win over them.

- Offline, three gestures are queued and shown at once: add an item, report a shortage, check an item (Decided in the
  mock-ups). Each can be cancelled and expires after 24 h. Closing the list and confirming need the network.
  They leave oldest first, only while the app is on screen: at opening, then every 15 s while the relay is out of reach.
  The phone keeps the last day, list, stock and recipe book read, the menus from this week on (next week's is read without
  being opened), the dish pictures, and the queue, in the app's private storage; signing out erases them.
  Proposals are not kept: the other parent may have decided meanwhile.
- The ingredients of a cooking step are found in its text by the app; step timers are read the same way, as today.
- Cooking mode listens on the phone itself: the French speech model (Vosk, Apache 2.0) is downloaded at build time,
  checked against its SHA-256 and shipped in the APK, which weighs about 80 MB because of it. No sound leaves the phone,
  nothing is sent to the relay, and the microphone is released as soon as the page is not on screen.
- Day or night colours follow the phone until the parent uses the switch beside the settings button; that choice then
  stays on this phone, signing out included.
- Screens without a mock-up reuse its components: stock editing, shortage, writing a recipe by hand, choosing a recipe
  or a slot.

## 10. Switch-over (each production step is done by Yoann)

1. Deploy the relay with the variables of `HERMES_MOBILE_CONTROL_DEPLOYMENT.md`; the old services stay up.
2. Stop `gaston-family-api`, then copy its database with `python -m gaston.migrate`, which checks the copy.
3. Issue one token per parent, install the new APK on both phones, check a real confirmation.
4. Only then delete the two old services, their domain and the wiki's GitHub token.
