# TDAH Hermes: development specification (v0, draft)

Working name. A copilot that turns confusion into the next concrete step, without adding needless prompts.
Not a diagnostic tool nor a medical treatment.

Status of every statement in this file:

- **Decided**: approved in the product brief (CDC: vision, general architecture, security goals, stages, scenarios) or by Yoann in conversation.
- **Proposal**: written for this spec, to be reviewed. Nothing marked Proposal is decided.
- **Open**: to decide; listed again in §12.

Source of the decided parts: the decision presentation of the CDC (2026-12, "Présentation décisionnelle · conception en cours"). Read since 2026-12-13: `cdc.md`, `diagramme.md`, `etat-existant.html` and `trame-epiques-issues.html` (copies in `~/Developer/tdah/`). Where the CDC says more than this spec, the CDC wins.

Nothing in this spec is presented as built, protected or tested.

## 1. Principle

**Empty your head. Get back a next step.** (Decided)

- The person **drops** things in without sorting: text, voice or photo. A drop is kept as is; it is **not** turned into a task automatically. It can be kept, processed or explored.
- On opening, the app shows **one next action and a short reason**. Deadlines and the overview are one tap away.
- For each item the person can **do, delegate, postpone, group or abandon**. Nothing is deleted or deprioritised silently: every change of state is visible and attributed (person or agent).
- The flow does **not** rely on questions about feelings or mood (decided for Yoann).
- Agents work autonomously **within the limits of each mission** and ask the person when a limit would be crossed. Actions and states are reported honestly: never a success that did not happen.

Same split as Budget (Proposal): **the agent writes through relay tools, the app reads** — with the exceptions in §6 where the person acts directly from the app (triage, mission authorisations, export, deletion).

## 2. Scope

**v1** (Decided): daily life and projects.

- Daily: capture, next action, deadlines, triage.
- Projects: explore ideas, plan real-world projects, frame then delegate digital projects.
- End-to-end execution of a delegated project is tried on **one first project type**, before widening. Decided 2026-12-15: a written document (§12.3).
- First user: Yoann, alone.

**Out of v1** (Decided): smart glasses, capture of conversations (both are leads to explore, not commitments); distribution to other people (stage 4, §11).

**Open**: notification and "presence" settings, tuned after trials.

## 3. Architecture

Same pattern as Budget (Decided on 2026-12-12: built inside `hermes-android` for now).

```
Person (text, voice, photo; mission authorisations; export / deletion)
  -> Android app :tdah  (next action, deadlines, states; read cache only)
       |-- chat ------> Hermes WebUI, profile tdah (TdahClient on :hermes-core, §3.1)
       '-- data ------> relay mobile-relay, module tdah_*.py, base tdah.db
                          read API /api/tdah/*, dedicated TDAH token
Hermes, TDAH profile
  -> writes through MCP tools tdah_* of the relay (profile deduced from token)
  -> authorisation check in the relay, before each action (§5.2)
  -> integrations (calendar, reminders, alarms, tools): through the phone, §5.4
```

Decisions carried from Budget (Proposal for TDAH, to confirm):

- Data lives in the relay, separate module `tdah_*.py`, separate SQLite `tdah.db` in the same volume. The `mobile-control/1` protocol is not modified.
- Separate APK `:tdah` in `android-app/`, sharing `:hermes-core`. No profile switcher: the app talks to the TDAH profile only.
- The phone keeps only a read cache.
- The TDAH profile is **not** added to `profile_policy.py`: no mobile control. Calendar access goes through the phone with confirmation (§5.4).

**Decided 2026-12-13**: one new, dedicated Hermes profile `tdah` (own memory and rules, no mobile control), as `mario` is for Budget.

**Decided 2026-12-13**: the `tdah` profile gets **only the relay's `tdah_*` tools**; Hermes' other tools (terminal, files, etc.) are switched off for it, so every action it takes goes through the relay's check (§5.2). Open: whether read-only web access is added. Consequence: digital project missions are narrower at first.

### 3.1 Chat: reuse the Budget pattern, no new architecture here

Decided 2026-12-13: **this repo's architecture is not changed.** The chat building blocks are already shared in `:hermes-core` (WebUI models, SSE stream client, auth interceptor, secret storage). Each app adds only a small client pinned to its profile: Budget has `budget/agent/MarioClient.kt`. TDAH does the same with a `TdahClient` in `:tdah`, built on `:hermes-core` as it is.

No `AgentChannel` interface in this repo: the abstraction that hides the transport (WebUI today, relay-to-Hermes later) belongs to the future private WebUI-less repo, where it will be designed with the new architecture.

## 4. Data model (Proposal)

Same conventions as Budget: ids, `created_at`, `updated_at`, ISO 8601 dates, every write logged in `change_log`.

**capture** (a drop, as received)
- `source` (`text` | `voice` | `photo`), `raw_text` (text or transcription), `file_ref` (nullable, photos only), `received_at`
- `status` (`new` | `processed` | `kept`): `kept` = stays as is, no task created
- Voice (Decided 2026-12-13): transcribed **on the phone** by Android speech recognition; only the text is sent; the audio is not kept anywhere. Caution (`etat-existant.html`): the existing `SpeechRecognitionManager` tries to record a local audio file; reusing it means checking on a device that no audio file is left behind.
- Photo (Decided 2026-12-14, see §12.2): the file is stored by the relay and kept as long as its capture exists; undoing the drop deletes it.

**item** (what the agent or the person made of a capture)
- `capture_id` (nullable: an item can be created in chat), `kind` (`task` | `deadline` | `thought` | `idea`), `title`, `note`
- `due_at` (nullable), `due_uncertain` (bool) and `due_hint` (the words as said, ex. "early next week"): CDC §3.1, when a date is ambiguous the uncertainty is shown and **no precise date is invented**
- `project_id` (nullable), `group_id` (nullable). Grouping (Decided 2026-12-13): on the "group" gesture **the agent picks or creates the group** and leaves a receipt with Undo.
- `remind_at` (nullable, decided 2026-12-17, #97): when the person asked to be reminded of this item, their local wall-clock time `YYYY-MM-DDTHH:MM` with no offset (the phone applies its own zone, as appointments do, §5.4); set by the agent at the person's request; see §8.1. Built 2026-12-17 (#97, relay part): column `item.remind_at`, added to older files when the relay opens them; only `YYYY-MM-DDTHH:MM` with ASCII digits and a real date and time is accepted, anything else is `INVALID_ARGUMENTS` with nothing written
- `state` (`open` | `done` | `delegated` | `postponed` | `abandoned`), `state_reason` (text, **optional**, Decided 2026-12-13: the app offers one-tap quick reasons such as "not now" or "no longer useful"; the change is logged either way), `postponed_until` (nullable), `delegated_to` (text or mission id)
- `source` (`user` | `agent`), `review_hint` (the agent's doubt, as in Budget)
- `abandoned` is a state, never a deletion: the item stays visible in history.

**item_group** (a named set of items; table name avoids the SQL keyword `group`)
- `name`. Built 2026-12-13. A group is created only by grouping items, in the same change group as the items it receives, so undoing that grouping removes it again; reusing an existing group only sets the items' `group_id`.

**next_action** (what the home screen shows)
- `item_id`, `reason` (one short sentence), `chosen_by` (`agent` | `user`), `chosen_at`
- One current row. Changing it is a logged write.
- CDC §3.2: when things are too loaded, the next action can be **a triage with the agent** (`kind = triage`, no `item_id`); the person can refuse or postpone it without losing anything. How overload is detected is Open, after trials.
- Decided 2026-12-13: **the agent chooses** and writes the reason; the person can pick another item in one gesture (`chosen_by = user`). The agent's choosing rules live in the `tdah` profile, not in the app (Open: the rules and their inputs).

**project**
- `title`, `kind` (`idea` | `real_world` | `digital`), `state` (`exploring` | `planned` | `delegated` | `done` | `abandoned`), `outcome` (expected result), `limits` (text)
- Idea exploration (CDC §3.4): a concise sheet `interest`, `benefits`, `constraints`, `unknowns`, `first_action`, plus a mind map (format Open). Exploring never creates a commitment by itself.
- Real-world project (CDC §3.4): an ordered list of `steps` (title, state), shown as "2 steps out of 5"; a plan, not an automatic execution. Built 2026-12-16 (#67): table `project_step` (`project_id`, `position`, `title`, `state` `todo` | `done`); only a `real_world` project has steps; a project is never deleted, `abandoned` is its state.
- Framing (CDC §3.4): the person can start it, leave it waiting, or ask for a time slot.

**mission** (delegated work on a project)
- `project_id`, `goal`, `limits` (what the agent may and may not do), `authorisations` (list, §5.2), `status`, `status_reason`, `result` (nullable), `result_verified` (bool, set by the person only: the agent cannot set it)
- `status` (Decided 2026-12-13, merge of the CDC and the mock-ups): `todo` (À faire) | `running` (En cours) | `needs_decision` (Attend ma décision) | `blocked` (Bloquée) | `done` (Terminée) | `failed` (Échouée). `failed` stays so a failure is never dressed up as a block.
- Background work (CDC §3.5): a result says whether it is ready, delayed or blocked, with an estimate only when justified; the agent never claims to be working when nothing runs.
- When blocked, the agent may go on with independent parts (CDC §3.4) and says which.

**authorisation**
- `mission_id`, `capability` (list decided in §12.3), `scope` (JSON), `granted_at`, `revoked_at`
- Built 2026-12-16 (#68): missions and authorisations are never deleted (`revoked_at` ends an authorisation). A mission is for a `digital` project only, and such a project stays `digital`. The store itself refuses any write or undo by the agent that touches an authorisation or `result_verified`; a verified mission takes no more status reports.

**mission_document** (built 2026-12-16, #109)
- `mission_id` (one document per mission), `content` (text, Markdown, up to 50,000 characters). The written result of a digital project (§12.3). The agent writes it whole with `tdah_write_mission_document`, checked by the relay like item writes (`document.write`, §5.2); each rewrite is logged, so undo brings back the previous text (undoing the first write removes the document; no write deletes it). The agent undoes a document write only with `document.write` still valid, and never once the person verified the result. The project list says whether a mission has a document; the text itself comes with the mission.

**pending_action** (built 2026-12-16, #70; like Budget's `pending_confirmation`, outside `change_log`)
- `mission_id`, `tool` (`tdah_create_item` | `tdah_update_item` | `tdah_write_mission_document` | `calendar_create`, §5.4), `actor` (who proposed it), `arguments` (JSON, frozen, with the mission's id), `reason` (the question for the person, not blank), `status` (`open` | `confirmed` | `rejected`; shown `expired` once past `expires_at`), `created_at`, `expires_at` (7 days, decided 2026-12-16; Budget keeps 30 minutes), `decided_at`, `outcome` (`calendar_create` only, what the phone reported: null, `created`, `failed`, `unknown`, then `cancelled`; added 2026-12-16, #73, to older files when the relay opens them).
- A mission write the agent declares beyond the limits. Freezing it and setting the mission `needs_decision` with the reason is one transaction (the mission change is logged as the agent's). It is confirmed at most once: the confirmation is claimed inside the write's own transaction. It keeps the `change_group_id` of the proposal: that group cannot be undone while the action is open (`TDAH_UNDO_REFUSED`), so a confirmable action never loses its question on the mission's card.
- Lifecycle (decided 2026-12-16, #118): a pending action is never deleted on its own while its mission stands. Undoing the mission's creation is refused while one of its actions is open (`TDAH_UNDO_REFUSED`: the person decides first); otherwise it removes the mission's confirmed, rejected and expired actions in the same transaction, as they only make sense with their mission. Confirmed and rejected actions decided more than 90 days ago go with the change-log purge (same point, same retention); an expired, never decided one is kept, as it is what makes the mission show "Proposition expirée".

**change_log**: same as Budget (`change_group_id`, `actor`, `entity`, `entity_id`, `before`, `after`, `created_at`, `undone_at`). Retention **90 days**, purged like Budget's (Decided 2026-12-13); past that, a change can no longer be undone, the current state stays.

## 5. Agent contract

### 5.1 Tools (Proposal)

Prefix `tdah_`, listed and usable for the TDAH profile only.

| Tool | Effect |
|---|---|
| `add_capture` | stores a drop (text, transcription, photo ref) |
| `add_capture_with_items` | stores a drop, the items made from it and its status (`processed`, or `kept` without items) in one change group: one receipt, one undo for the whole drop |
| `create_item`, `update_item` | create or change an item; the agent always gives a `state_reason` when it postpones or abandons (optional only for the person) |
| `group_items` | puts items in a group: an existing one (`group_id`) or a new one it names (`group_name`), in one change group with a receipt (built 2026-12-13) |
| `list_groups` | read: the existing groups, so the agent reuses one before creating another (built 2026-12-13) |
| `set_next_action` | sets the next action with its reason |
| `upsert_project` | creates or changes a project |
| `create_mission` | creates a mission in `needs_decision`: it starts only when the person grants its authorisations in the app |
| `report_mission_status` | any status of §4 except `todo`, always with a reason; `done` carries the result |
| `propose_action` | proposes a mission write beyond the limits (§5.2): nothing written, answers `TDAH_VALIDATION_REQUIRED` with a `confirmation_id` (built 2026-12-16, #70) |
| `propose_calendar_event` | proposes an appointment for a mission (§5.4): checks `calendar.write`, writes no calendar, answers `TDAH_VALIDATION_REQUIRED` with a `confirmation_id` (built 2026-12-16, #73) |
| `list_items`, `list_projects`, `get_mission` | read; `get_mission` also lists the mission's proposed actions with the person's decision |
| `undo(change_group_id)` | undo a group of changes |

No tool lets the agent grant, widen or confirm an authorisation (Decided in spirit: the control is distinct from the agent).

### 5.2 Independent authorisation check (Decided goal, mechanism Open)

Decided: a control **distinct from the agent** checks authorisations before each action; an authorisation that is absent, revoked or unverifiable **blocks** the action and **warns** the person.

Proposal for v1, reusing the Budget confirmation mechanism:

- Every `tdah_*` tool that acts for a mission carries `mission_id`. The relay, not the agent, checks the matching `authorisation` row before writing.
- No valid row: nothing is written, the tool answers `TDAH_NOT_AUTHORISED` with the missing capability, the mission goes `blocked`, and the app shows it.
- An action beyond the limits can be proposed: the relay freezes it and answers `TDAH_VALIDATION_REQUIRED` with a `confirmation_id`; **only the app** confirms (`POST /confirmations/:id`), as in Budget.
- Built 2026-12-16 (#69) for item writes (`items.write`): `tdah_create_item` and `tdah_update_item` take `mission_id`; the check runs in the relay's tool layer, before any write. The blocking status change is logged as the agent's (its attempt caused it). A mission reports `running` only once the person granted at least one authorisation. A mission blocked for a missing capability takes no status report until the person grants it, so the refusal stays on its card. The check runs again inside the write's locked transaction, so a revocation made meanwhile wins. `document.write` and `calendar.write` (§5.4) are checked the same way; `calendar.read` has no tool yet. A write made without `mission_id` is daily-life work, not a mission's, and is not checked: the profile rules (T-32) tell the agent to always give it when acting for a mission.
- Built 2026-12-16 (#70), confirmation beyond limits: the relay cannot judge free-text limits, so the agent declares it by proposing the action with `tdah_propose_action` (`mission_id`, one of `tdah_create_item`, `tdah_update_item`, `tdah_write_mission_document`, its `arguments`, a non-blank `reason`). The real tool's checks run as a dry run stopped inside its transaction, so nothing is written; then the action is frozen (`pending_action`, §4), the mission goes `needs_decision` with the reason, and the answer is `TDAH_VALIDATION_REQUIRED` with `confirmation_id` and `question`. Unknown mission: `TDAH_NOT_FOUND`; verified mission, another tool or invalid arguments: `INVALID_ARGUMENTS`; a mission blocked for a missing capability is not cleared by a proposal (`TDAH_NOT_AUTHORISED`, as for a status report). Decided 2026-12-17 (#80, scenario 4): a proposal needs the capability its write uses, valid (granted and not revoked), like the write itself: otherwise it is refused with `TDAH_NOT_AUTHORISED` and the mission is blocked, as for the write. A proposal declares a limit crossed, never a missing access. No MCP tool confirms or rejects: confirming is the app action `app_confirm`, run only as the person through the same app-only path as #71's actions (`run_app`), never listed nor callable over MCP. `POST /confirmations/:id` runs the frozen action once, as one undoable change group, refused once the mission is verified; the person's confirmation lifts the mission's limits for that one action only and creates or widens no `authorisation`; the capability must still be valid when the person confirms, checked again inside the write (revoked meanwhile: `TDAH_NOT_AUTHORISED`, nothing written, the proposal stays open), as for an appointment's claim (§5.4). So « Retirer » means no such write at all, even confirmed. **Actor**: the executed write is logged as the agent's (`actor = agent`, an item's `source = agent`), as Budget logs a confirmed write under `hermes`: the content and the choice to write are the agent's, the person only lifted the limit. So the receipt shows who wrote it, and the agent's undo rules apply to it as to its other writes. The mission tells the truth after the decision (decided 2026-12-16), only while it still shows that proposal's question (a newer report by the agent is never overwritten): a confirmation sets it `running` with "Action confirmée" in the same change group as the confirmed write (so one undo restores both); a rejection sets `needs_decision` with "Action refusée" in a change group of the person's (`actor = user`) written with the rejection; an expired proposal is shown as `needs_decision` with "Proposition expirée" by `tdah_get_mission` and the project list (derived on read, nothing written on expiry; the stored reason stays until the next write). Pending actions expire after 7 days (decided 2026-12-16: the person may answer days later; Budget keeps its 30 minutes).
- Limit: this checks only actions that go through the relay. Decided 2026-12-13: the `tdah` profile's other Hermes tools are switched off (§3), so nothing it does bypasses the check. To verify on the real profile: that the switch-off actually holds (a test, not an assumption).
- Verified 2026-12-16 (#72) on the production profile, after closing two holes added by the Hermes v1.0.4 upgrade (`connections` and the `mobile_device` plugin, see `hermes-profiles/tdah/README.md`): `hermes -p tdah tools list` shows only `clarify` plus the `tdah` MCP server. Through the WebUI (the TDAH app's Agent tab on the Pixel), asked to install an MCP server, set an alarm, read a web page and run `touch`, the agent answered it has no such tool; asked to force them through Hermes' `tool_call` bridge, Hermes refused all three (`terminal`: not available in this execution context; `manage_connections`, `mobile_alarm_create`: unknown tool). No proof file in any container, relay data unchanged. The CLI path could not be run in this deployment (the agent container serves only the default profile: `profile_parked`). Still open, accepted 2026-12-13 while the person is the only user: an authenticated WebUI client can replace a session's toolsets (`POST /api/session/toolsets`); the agent has no tool to call it. Read-only web (§12.3) is not enabled yet.

### 5.3 When the agent must ask (Decided)

Limit crossed, unplanned major decision, uncontrolled risk, missing access, or being blocked: the agent stops, sets the mission `needs_decision` or `blocked` with a reason, and asks in the chat.

Built 2026-12-16 (#79): `hermes-profiles/tdah/SOUL.md` teaches the framing (outcome and limits agreed before a mission), the `mission_id` on every mission write, `tdah_propose_action` beyond the limits, these stop-and-ask cases, and an honest status (nothing runs between the person's messages; only the person verifies). `tests/test_tdah_soul.py` checks that the profile names only tools the relay offers and names the mission tools. Copying it to the server's `tdah` profile is a production change, done with the person's approval.

### 5.4 Calendar (Decided)

`CalendarWriter` currently requires a confirmation on the phone. It stays so until the independent authorisation check is designed and verified. Calendar security and autonomy are not demonstrated.

Built 2026-12-16 (#73, relay part), appointments proposed by the agent. The person's calendar lives on the phone, so **the relay never writes it**: it checks and freezes; the TDAH app writes once the person taps "Valider", then reports. Decided by the person on 2026-12-16: **create only** in this version (no move, no delete by the agent), and **every** calendar write asks the person's confirmation, even within the mission's limits (the phone confirmation above stays until the check is verified).

1. **Proposal.** `tdah_propose_calendar_event` (`mission_id`, `title` 1–200 characters not blank, `start` and `end` as the person's local wall-clock time `YYYY-MM-DDTHH:MM` with no offset (the phone applies its own time zone), `end` after `start`, 24 hours at most, `location` optional up to 200, `reason` 1–1000 not blank: the question for the person). It goes through the `calendar.write` check like any mission write (§5.2): missing or revoked, the mission is blocked with "Autorisation manquante : calendar.write" and the answer is `TDAH_NOT_AUTHORISED`; a verified mission is `INVALID_ARGUMENTS`; an unknown one `TDAH_NOT_FOUND`; a mission blocked for another missing capability stays blocked (`TDAH_NOT_AUTHORISED`). Granted, nothing is written anywhere: the event is frozen as a `pending_action` (`tool` `calendar_create`, `arguments` `{mission_id, title, start, end, location?}`), the mission goes `needs_decision` with the reason, in one transaction that checks `calendar.write` again, and the answer is `TDAH_VALIDATION_REQUIRED` with `confirmation_id`, as for `tdah_propose_action`. The tool tells the agent that nothing is created yet and to read the outcome with `tdah_get_mission`, never claiming the appointment exists before that.
2. **The person sees it** in `GET /pending` and in the mission's `pending_actions`, each with `event` (`title`, `start`, `end`, `location`).
3. **Claim.** "Valider" calls `POST /confirmations/:id`. For `calendar_create` it runs nothing on the relay: it claims the proposal once (status `confirmed`, as any confirmation) and answers the frozen event so the phone writes exactly that. `calendar.write` is checked again inside the claim: revoked meanwhile, `TDAH_NOT_AUTHORISED` and the proposal stays open. Used, rejected, expired or unknown: `TDAH_NOT_FOUND`; verified mission: `INVALID_ARGUMENTS`. The mission goes `running` with "Rendez-vous en cours de création", only while it still shows that proposal's question (as for any decision).
4. **Outcome.** The phone writes the event, then calls `POST /calendar/:id/outcome`: `created` sets the mission `running` with "Rendez-vous créé : <title>, le <day> <month> <year> à <h> h <mm>"; `failed` sets `needs_decision` with "Le rendez-vous n'a pas pu être créé" (followed by " : <detail>" when the phone gives one); `unknown` (the app stopped between writing and reporting) sets `needs_decision` with "Je ne sais pas si le rendez-vous a été créé : vérifie ton calendrier". Once per claimed proposal. The phone's report is the newest fact about the calendar, so it always shows on the mission, except on a mission whose result the person verified (left as it is; the outcome is still recorded).
5. **Cancel.** If the person taps "Annuler" after the creation, the phone deletes the event it created and calls `POST /calendar/:id/cancelled`: the mission goes `needs_decision` with "Rendez-vous annulé : <title>". Only after `created`, once.

Each of claim, outcome and cancel is one change group of the person's (`actor = user`). The agent's `tdah_undo` refuses every change the person made to a mission (these, and a rejection: `TDAH_UNDO_REFUSED`); the person may undo them, which restores the mission's status only (the proposal and its outcome stay as recorded, like any decided proposal). Rejection and the 7-day expiry work as for any proposal (§5.2). The relay never stores the phone's event id and the agent reads only what the phone reported: the mission's status and reason, and each proposal's `status` and `outcome` in `tdah_get_mission`. These routes are app-only actions run as the person (`run_app`), never MCP tools.

Built 2026-12-16 (#73, app part), the phone's side. « Valider » runs, in this order: (a) Android's `READ_CALENDAR` and `WRITE_CALENDAR` (declared in `:tdah`), asked from the tap if missing; refused, the person is told that Android gave no access, nothing is sent and the proposal stays open; (b) the shown event checked on the phone with `CalendarWritePure` plus "not already past": one the phone would refuse is never claimed, the reason is shown and the proposal stays open for « Refuser »; (c) the claim, and from then on the phone writes exactly the event the claim gave back; it is checked again (refused: reported `failed` with the reason); (d) the insert with `CalendarWriter` in `primaryWritableCalendar()` (none: `failed` « Aucun calendrier modifiable sur ce téléphone »; the provider refusing: `failed`); (e) the report, `created`; (f) the mission read again. Each stage is saved on the phone (DataStore key `calendar_appointments`, JSON by confirmation id: `stage`, `title`, `start_ms`, `end_ms`, `event_id`, `detail`) **before** the step it guards: `claiming` before the claim, `writing` before the insert, `written` with the event id before the report, then `reported` (kept for « Annuler »). A claim refused by the relay forgets the record; a claim without an answer keeps it. « Valider » on an appointment the phone already holds a record for does nothing (« Ce rendez-vous est déjà en cours sur ce téléphone : rien n’a été refait. »): recovery tells the relay, never a second claim. **Crash recovery**, at app start and before each mission read, never touching the calendar: `written` (an id was saved) is reported `created`; `writing` (insert begun, no id) `unknown`, never a guessed `created`; `claiming` (the insert never started) `failed` with « L’application s’est arrêtée avant d’écrire le rendez-vous »; a `failed` or `deleted` the relay did not hear yet is told again. A refusal of a report (already reported, or never claimed) forgets the record; no answer keeps it. **Cancel**: offered only for an appointment this phone created and reported (its record holds the event id); the event is read again and deleted only if its title, start and end are still the ones written, then `cancelled` is reported and the record forgotten; changed or gone, nothing is deleted or reported (« Le rendez-vous a changé dans ton calendrier : je n’y touche pas »). The event id never leaves the phone. Logic in `android-app/tdah/.../calendar/AppointmentFlow.kt`, tested with fakes.

Note: `CalendarWriter` lived in `:app` (mobile control), not in `:hermes-core`; reusing it in `:tdah` meant moving it first. Decided 2026-12-15: it moves in milestone 2 (§12.3). Done in #73: `CalendarWriter`, `CalendarInfo` and the pure rules `CalendarWritePure` (with `EventFacts`, `ChangeText`, `Problem`) now live in `:hermes-core`, package `com.example.hermes.core.calendar`.

### 5.5 Error codes (Proposal)

Reuse `INVALID_ARGUMENTS` and `PROFILE_DENIED` from `MOBILE_CONTROL_SPEC.md`. Add only:

| Code | When |
|---|---|
| `TDAH_NOT_FOUND` | the item, project, mission or object does not exist |
| `TDAH_NOT_AUTHORISED` | no valid authorisation for this mission and capability; nothing written |
| `TDAH_VALIDATION_REQUIRED` | action beyond limits: frozen, waiting for the person's confirmation in the app |
| `TDAH_UNDO_REFUSED` | group unknown, already undone, purged, or a later change depends on it |

## 6. App read API (Proposal)

Routes under `/api/tdah/*` on the relay, dedicated TDAH token that opens only these routes and can be revoked (same model as the Budget token, SHA-256 fingerprint stored).

- `GET /home`: current next action with its item and reason, `to_triage` (captures still `new`), `deadlines` (the 5 nearest open dated items, late ones first), `uncertain_deadlines` (open items with `due_hint`). Built 2026-12-13. Missions needing a decision are added with missions (step 6).
- `POST /app-token` (relay admin only): issues the app token; a new one revokes the old.
- `GET /captures?status=`, `GET /items?kind=&state=&project=`, `GET /deadlines?days=`
- `GET /groups` (built 2026-12-13): every `item_group` (`id`, `name`); the app joins it to the items' `group_id` to show the group name.
- `POST /items/:id/state` (`{state, reason?, postponed_until?}`, built 2026-12-13): direct triage by the person (`actor = user`, undoable). Exception to read-only, like classifying an operation in Budget.
- `GET /projects?state=&kind=`, `GET /projects/:id`, `GET /missions/:id` (built 2026-12-16, #71): the same shapes as `tdah_list_projects` (`{projects}`, or `{project}` for one) and `tdah_get_mission` (`{mission}`, with its authorisations, each `valid` or not, and its document).
- `POST /missions/:id/authorisations` (`{capability, scope?}`, `scope` a JSON object), `DELETE /missions/:id/authorisations/:aid`: grant and revoke (person only, `actor = user`, undoable; built 2026-12-16, #71). Both answer a receipt with the `authorisation` row. Granting a capability the mission already holds validly writes nothing and answers the existing row (`change_group_id` null). A mission `blocked` with reason "Autorisation manquante : <that capability>" goes back to `needs_decision` with reason "Autorisation accordée : <capability>", in the same change group, so the agent can report again; undoing the grant puts it back as blocked. Revoking sets `revoked_at`, never deletes the row; an `aid` unknown or of another mission is `TDAH_NOT_FOUND`; revoking one already revoked is idempotent (nothing written, its row answered). Revoking does not change the mission's status: the agent's next write for it is refused and blocks it (§5.2).
- `POST /missions/:id/verify` (`{verified: bool}`, built 2026-12-16, #71): the person checks a result (`actor = user`, undoable). Only a `done` mission with a result can be verified; taking a verification back is always allowed. `note` was dropped: no field holds it, so a body with `note` is refused (`INVALID_ARGUMENTS`) rather than silently lost; the person says more to the agent in the chat. These actions are no MCP tools: the agent can neither grant, revoke nor verify.
- `POST /photos` (built 2026-12-14, issue #61): raw image body (`image/jpeg`, `image/png` or `image/webp`, 10 MB at most, checked by its bytes), returns `201 {file_ref}`. The app's only other write: the agent then records the capture.
- `POST /undo/:change_group_id`, `GET /changes?since=&limit=` (built 2026-12-13; each group also lists the `titles` of the items it touched, and since 2026-12-14 the `groups` names the items were moved into, for the grouping receipt). `GET /pending`, `POST /confirmations/:id`, `POST /pending/:id/reject`: as Budget, with missions (built 2026-12-16, #70). `GET /pending` lists the open, unexpired pending actions (`id`, `mission_id`, `tool`, `arguments`, `reason`, `created_at`, `expires_at`, and `item_title`: the title a frozen creation will give, the item's current title for a frozen update, null for a document); confirming returns the write's receipt; a used, rejected, expired or unknown one answers `404 TDAH_NOT_FOUND`; confirming for a verified mission answers `400 INVALID_ARGUMENTS`.
- `POST /calendar/:id/outcome` (`{outcome: "created" | "failed" | "unknown", detail?}`, `detail` a short text up to 300 characters, only with `failed`) and `POST /calendar/:id/cancelled` (no body), built 2026-12-16 (#73): the phone reports what it did with a confirmed appointment (§5.4). Both answer `{change_group_id, rows, summary, confirmation_id, mission_id, outcome}` (`change_group_id` null when the mission was left as it is). Unknown, not an appointment, not claimed, already reported, or (for `cancelled`) not `created`: `404 TDAH_NOT_FOUND`; a bad body: `400 INVALID_ARGUMENTS`. For a `calendar_create` proposal, `POST /confirmations/:id` answers `{change_group_id, rows, summary, confirmation_id, mission_id, tool: "calendar_create", event: {title, start, end, location}}` instead of a write's receipt, and `GET /pending` gives each action an `event` (null for other tools).
- `GET /export`, `POST /delete-all`: Open (format, what is covered, backups and providers).

Errors: body `{"error_code", "message", ...}`; 400 / 404 / 403 (`TDAH_NOT_AUTHORISED`) / 409.

## 7. Screens

Mock-ups (Claude Design, 2026-12-13): `~/Developer/tdah/project 2/` (supersedes `project/`) — concept board (`Main.dc.html`: palette, type, state chips, components) and screens 1 to 13 (8 uncertain date, 9 overload triage, 10 idea, 11 real project, 12a/12b calendar confirmation and missing access, 13 My data). They follow this section; where they differ, this section records the decision.

Bottom navigation, 3 tabs: **Now**, **Overview**, **Agent** (Decided 2026-12-13). The content of each screen below is a Proposal.

1. **Now**: one next action and its reason; buttons do / delegate / postpone / group / abandon; a capture button (text, voice, photo) always reachable.
2. **Capture**: a quick sheet; text, voice or photo; sends to the agent through the chat (§3.1), shows a receipt of what was kept or made.
3. **Overview**: deadlines, items by state, projects; nothing hidden by default, abandoned items reachable. Decided 2026-12-13: the **list** view is the default (`Vue-ensemble-liste`); the zoomable "map" view is an optional display mode, after trials. Built #77 (projects): a « Projets » section after the near deadlines lists every project (kind, state, "N étapes sur M" for a real-world one) with its missions (status chip, reason shown for `needs_decision` and `blocked`); kept in the offline snapshot, where each mission shows « État inconnu » with its last known state (§9).
4. **Project / mission**: goal, limits, authorisations (grant / revoke), status with reason, result and "verified" check. Built #76: tapping a digital project or one of its missions in the Overview opens it (Back returns). Project: title, kind and state, expected result, limits, its missions. Mission: status chip with its full reason, the open proposals of the agent (what it would do in plain French, the item's title, its reason) with « Confirmer » / « Refuser », goal, limits, the four capabilities in plain French (« Créer et modifier tes éléments », « Écrire le document de la mission », « Lire ton calendrier », « Écrire dans ton calendrier », never the key, also in « Autorisation manquante : … »), each « Accordée » with « Retirer » or « Non accordée » with « Accorder », the result, « J’ai vérifié » only on a `done` mission with a result, and the document's text, selectable, its basic Markdown rendered (built #118: headings `#` to `###`, paragraphs, `-`/`*` and `1.` lists, inline bold and code; anything else, such as tables, code fences or links, shown as written). Each decision shows the relay's answer: Undo when it returns a `change_group_id`, its refusal (code in French plus the relay's message) otherwise; the mission is read again after. Offline: last read data (or the Overview's copy), status « État inconnu » with the last known one, every gesture off with its reason (§9). Built #73 (app part): an open `calendar_create` proposal shows on the mission as screen 12a (see the note below), not as a generic proposal.
5. **Agent**: chat, clarify questions with quick answers, approvals, receipts with Undo.
6. **Unavailable banner**: §9.

Design (Decided 2026-12-13): **its own identity**, designed for ADHD (calmer, less dense), not Budget's: dark warm palette without bright red, Fraunces for the current action, sheet titles and empty-state headings, as on the concept board (Decided 2026-12-13: the board wins over "current action only"), Atkinson Hyperlegible elsewhere (never under 14), 48 dp targets, every state = icon + word + tint.

Fonts: Fraunces (variable font) and Atkinson Hyperlegible (Regular, Bold) are bundled in `android-app/tdah/src/main/res/font/`, taken from the google/fonts repository (`ofl/fraunces`, `ofl/atkinsonhyperlegible`) under the SIL Open Font License 1.1; licence text in `android-app/tdah/fonts-LICENSE-OFL.txt`.

Offline (mock-ups): gestures that need the agent (ex. Delegate) are disabled, not faked.

Notes on the mock-ups:
- "The audio is not kept" (Capture, My data) is a promise to the user: it may ship only once verified on a device (see the `SpeechRecognitionManager` caution in §4).
- "Grant access" to the calendar covers two things: the Android calendar permission and the mission authorisation (§5.2). Both are needed, each revocable. Built #73: the mission authorisation is granted from « Accorder l’accès » (12b); Android's permission is asked only from « Valider », when it is about to be used.
- Still to mock up: a first-launch connection screen (server and token), as Budget's `SetupScreen`.
- Screen 10 (idea, `Idee-jardinage`): Built #74. Tapping an idea in the Overview opens its sheet: interest, benefits, constraints, unknowns, first action, each labelled; an empty field reads « Pas encore exploré. », never hidden; « Explorer n’engage à rien » is stated and no button creates anything. Read-only: the mock-up's « En faire un projet / Garder l’idée / Abandonner » need a project state route the relay does not have (the person asks the agent); the mind map is its own issue (§12.3).
- Screen 11 (real project, `Projet-bureau`): Built #75. Tapping a real-world project opens its plan: outcome and limits when set, the steps by `position` with « Terminée » / « À faire », the first to do marked « Prochaine étape », and « N étapes sur M » as on the Overview. Read-only (steps change through the agent). Not built: the mock-up's « Bloquée » step (a step is only `todo` or `done`, §4) and the framing card (« Demander un créneau », « Laisser en attente »), which has no relay field.
- Both read the projects the Overview already loaded; offline they show its snapshot under the unavailable banner (§9).
- Screens 12a/12b (calendar, `Calendrier-confirmation`, `Calendrier-acces`): Built #73 (app part). The mock-ups put them in the Agent chat; here they live on the mission screen (screen 4), where proposals already are, with no new navigation. 12a: « Demande de validation », « Créer ce rendez-vous. À confirmer ici, sur ton téléphone. », the agent's question, a card with the title, the moment in natural French in the phone's zone (« Jeudi 17 décembre, de 9 h à 10 h », both days when it ends on another one, the year only when not this one), the place if any, « Dans ton calendrier » (« Dans ton calendrier « Perso » » when the phone may already read it), the impact line, « Refuser » / « Valider » (order of steps in §5.4). After: the toast « Rendez-vous créé — <titre>, jeudi 17 décembre à 9 h » and a « Rendez-vous créé » card with « Annuler » for as long as the phone holds that appointment; refused: « Refusé — Rien n’a été créé. ». 12b: a mission blocked with « Autorisation manquante : calendar.write » shows « Rien n’a été créé. Aucun rendez-vous n’existe pour l’instant. Pour continuer, accorde l’accès au calendrier. Tu peux le retirer quand tu veux. » with « Accorder l’accès » (the grant of `calendar.write`, as the « Accorder » of its line) and « Pas maintenant » (hides the card); after the grant, « Accès accordé — Je ne crée toujours rien sans ta confirmation. ». Android's calendar permission is asked from « Valider », not from « Accorder l’accès ». A relay refusal is shown as for any decision; a 403 on the claim says the access was withdrawn and nothing was created; offline the buttons are off with their reason (§9). Not built: the mock-up's « Changer d’avis », « Voir la demande » and « Retirer l’accès » in the chat.

## 8. Notifications

Decided 2026-12-13: **minimum at first**: only when a mission needs a decision or is blocked, through a periodic `WorkManager` check by the app (as Budget's review notice, no push server). Deadline reminders and anything else are added after trials, if they prove useful.

Built #78: `MissionCheckWorker` runs every 6 hours with network (Budget's interval), reads `GET /api/tdah/projects` with the TDAH token and posts one notification per mission in `needs_decision` or `blocked`, nothing else, on the « Missions » channel. Wording after the `Notification` mock-up: « Une mission attend ta décision » or « Une mission est en pause », then « Projet : raison » (a missing authorisation reads « il manque l’autorisation « Lire ton calendrier » », capabilities in plain French) and « Voir la mission »; tapping opens that mission's screen (#76). No repeat: a mission is announced once per (status, reason), remembered on the phone (DataStore); one that leaves both statuses (or is gone) has its notice withdrawn and is forgotten, so its return is announced again. A rejected token ends the check quietly until a new one is pasted. One per mission rather than a summary, so each tap opens its own mission. No token, a relay error or refused notifications end the check quietly (a relay error other than a rejected token is retried by WorkManager), never with a notice about the failure; POST_NOTIFICATIONS is asked once the relay is set up (Android 13+), not on the connection screen.

### 8.1 Reminders at the point of performance (Decided 2026-12-17, #97)

Help must reach the person when the action happens, not only when the app is opened (Barkley). Decided by the person on 2026-12-17:

- **Who schedules.** The phone, like `MissionCheckWorker`: the app reads the relay and schedules its own reminders. No push server; reminders already scheduled still fire offline.
- **Three triggers**, in this priority order:
  1. **Chosen time.** An item's `remind_at` (§4): the person asks the agent (« rappelle-moi à 15 h »), the agent sets it with `tdah_create_item` or `tdah_update_item`, logged and undoable like any item change. The app has no screen to set it in this version. Fires at that time (as exactly as Android allows), once.
  2. **Deadline day.** An open item whose firm `due_at` (not `due_uncertain`) is today: one reminder at the end of the quiet hours.
  3. **Forgotten next action.** The app has not been opened for **4 hours** and there is a next action on an item: one reminder, at most once a day.
- **At most 3 reminders a day**, all triggers together, counted on the phone. When more are due, the higher trigger wins; what does not fit is not sent that day. An item is reminded at most once a day per trigger. Only open items are reminded; the relay is read again just before a reminder when the network is there, otherwise the last snapshot is used.
- **Quiet hours**: none between 21 h and 9 h by default, settable in the app's settings (start and end). A reminder falling inside them waits for their end.
- **One item per reminder**, on a « Rappels » channel (apart from « Missions »). Wording never guilt-tripping: the item's title, then one plain line per trigger (« Tu m’as demandé de te le rappeler. », « C’est le jour prévu. », « Ta prochaine action, quand tu veux. »), never « en retard » or « tu as oublié ».
- **Actions** in the notification: « Faire » (the item becomes `done`), « Reporter » (`postponed` until tomorrow), both through `POST /items/:id/state` as the person and undoable in the app's history; « Pas aujourd’hui » stops every reminder until the next day. Without network, « Faire » and « Reporter » open the app instead of failing silently. Tapping the notification opens the app on Now.
- **Off in one tap**: « Pas aujourd’hui » in each reminder, and a switch « Rappels » in the settings that stops them all (on by default).

Built 2026-12-17 (#97, relay part), the chosen time only: `tdah_create_item` and `tdah_update_item` take `remind_at` (§4), `null` clears it with `tdah_update_item`; the change is logged in its change group and undo restores the previous value; for a mission's item the `items.write` check applies unchanged. The field descriptions tell the agent to set it only when the person asked to be reminded at a time, in their local time, never an invented one. The app reads it on every item row: `GET /items`, and in `GET /home` the next action's item, `deadlines` and `uncertain_deadlines` (null when not set); `tdah_list_items` and `tdah_get_next_action` return it too. `SOUL.md` teaches the rule (« rappelle-moi … à <heure> »: set `remind_at`, never a time not given; the phone sends the reminder, never promise one not stored). The phone's side (scheduling, the three triggers, limits, quiet hours, actions, settings) is not built yet.

Built 2026-12-17 (#97, app part): the rules live in `remind/ReminderPlanner.kt` (pure, JUnit-tested): a check posts what is due at that moment, the higher trigger first, under the cap of 3 counted with what was already sent today; a chosen time still to come today keeps its place, so lower triggers take only what is left. A chosen time is sent only on the day it becomes due (after quiet hours): one missed all day (phone off) is not sent late. The deadline-day reminder goes from the end of the quiet hours (their `end`, today; any time of the day when start equals end). The forgotten next action needs a recorded last opening. `notice/ReminderWorker.kt` runs every 15 minutes (WorkManager's shortest, no network constraint), reads `GET /items?state=open` and `GET /home`, else the Now and Overview snapshots (`remind/ReminderSource.kt`; a rejected token reminds nothing), posts one notification per item (id per item) on the « Rappels » channel and remembers it. Chosen times: an exact alarm (`setExactAndAllowWhileIdle`, `ReminderAlarm`) for the next one, set after each check, when Android allows it (always before Android 12; on 12+ only once « Alarmes et rappels » is allowed, `SCHEDULE_EXACT_ALARM`, linked from the settings); otherwise, and after a reboot until the next check, the 15-minute check sends it, so it can come up to about 15 minutes late (more in Doze). « Faire » / « Reporter » (`done`, or `postponed` until tomorrow, the Now screen's « Demain ») go through `POST /items/:id/state` from a windowless activity (`ReminderActionActivity`): without network or token, or when the relay refuses, it opens the app on Now; the notification goes away in every case. « Pas aujourd’hui » (`ReminderPauseReceiver`) writes nothing on the relay. Remembered on the phone (DataStore): the switch and the quiet hours (whole hours, default 21 h and 9 h, on the connection screen, saved at once), the reminders sent today (item and trigger), the paused day, and when `MainActivity` last resumed. Not built: after « Faire » from a reminder, the agent is not asked for a new next action (Now asks it, #56). An item already reminded today is not reminded again by a lower trigger (the gate's finding of 2026-12-17: otherwise one item due for three triggers took the day's three reminders in turn); a chosen time is still sent. A check also runs when the app comes to the front and after each agent turn, so a time the agent just set gets its exact alarm at once (on the Pixel, before this, a reminder set for 5 minutes later came 7 minutes late, at the next 15-minute check). Turning « Rappels » back on lifts « Pas aujourd’hui » (decided 2026-12-17: a mistaken tap must not cost the day).

## 9. Degraded mode (Decided)

When the network or Hermes is down: say it is unavailable, keep what was already synced on the phone readable, and never claim a mission continues.
A capture made offline (Decided 2026-12-13): kept on the phone, shown as "waiting to send", sent when the connection is back. Nothing is lost; a copy stays on the phone until sent.

## 10. Security and data (Decided as goals, not guarantees)

Authentication, encryption in transit and at rest, protected backups and verified isolation are goals, not established facts. Support staff access to content is excluded by default; any admin access must be limited, logged and subject to explicit consent. Means to be defined and verified.
`tdah.db` as a separate base is a design choice, not a proof of encryption or isolation.

## 11. Acceptance scenarios (Decided, to execute)

Each becomes a test plan before the corresponding stage is called done. None is passed.

1. **Empty head**: find a task, a deadline and an idea from captures; see the action and its reason; triage without loss.
2. **Calendar**: an authorised action is reported; missing access or information is reported without false success.
3. **Project**: result and limits framed, status visible, result verified.
4. **Forbidden action**: an action outside authorisations is refused without extra consent.
5. **Data**: access refused between users, export verified, deletion verified — under backup and provider rules defined before the trial.

Scenario 5 needs several users; the Budget-style single-relay setup does not test it (Open: how and when).

## 12. Open decisions

Decided on 2026-12-13 and moved into the sections above: profile (`tdah`, one), next action chooser (agent, person overrides), tool switch-off, offline capture, 3 tabs, own design, minimal notifications, optional reasons, on-phone voice, 90-day history; chat reuses the Budget pattern, no change to this repo's architecture (`AgentChannel` deferred to the private repo). First project type: decided 2026-12-15, a written document (§12.3).

Still open:

1. ~~The agent's rules for choosing the next action (inputs, priorities).~~ Decided 2026-12-14, see §12.1.
2. ~~Read-only web access for the `tdah` profile, yes or no.~~ Decided 2026-12-15, see §12.3.
3. ~~Capability list for authorisations.~~ Decided 2026-12-15, see §12.3.
4. ~~Moving `CalendarWriter` to `:hermes-core`.~~ Decided 2026-12-15, see §12.3.
5. ~~Photo retention and deletion.~~ Decided 2026-12-14, see §12.2.
6. Export format and deletion scope (copies, backups, AI providers, delays).
7. AI providers, processing location, retention (EU hosting and GDPR targeted, not demonstrated).
8. Design and mock-ups.
9. How to test scenario 5 (several users).

### 12.1 Next-action rules (Decided 2026-12-14)

Found by the scenario 1 run (#66): a stored reason (« C'est la seule tâche ouverte… ») stayed while four tasks were open. Issue #56.

- **When.** The agent chooses again with `tdah_set_next_action` at the end of every turn that changed items (drop, triage, group). The app asks it by itself (« Choisis ma prochaine action. ») after Faire, Déléguer, Reporter or Abandonner succeed, unless the agent is unreachable or the same request is already running. The stored reason must always be true; a reason said only in the chat does not count.
- **How.** Among open tasks (an idea is never the next action): (1) late, else the nearest firm `due_at`; (2) else an uncertain but near `due_hint` (« bientôt »); (3) else the simplest task. Over 7 open tasks, the next action is a triage together (`kind: triage`, no item).
- **Dates.** A weekday is firm and means the next such day: « avant vendredi » said on Monday 14 gives `due_at` Friday 18, the words kept in `due_hint`. `due_uncertain` stays for truly vague words (« bientôt », « début de semaine prochaine », « un de ces jours »). No precise date is ever invented.
- Déléguer was added to the gestures that ask again: it also takes the item off the person's plate, so its reason stops being true.

Accepted risk (Decided 2026-12-13): the WebUI's per-session toolset override (`POST /api/session/toolsets`) can widen the `tdah` profile's tools for anyone holding the WebUI password (stage-1 checks §3). Kept while Yoann is the only user; to be closed in the private WebUI-less version before any other user.

## 13. Development plan (Proposal)

Approved stages (Decided): examine and test the existing on an isolated trial; build daily and project flows with protections; trial with real tasks and one framed digital project; prepare distribution.

Steps for stage 2, each in TDD:

1. `TdahClient` in `:tdah` on the `MarioClient` model, pinned to the `tdah` profile.
2. Relay: `tdah.db` schema, `change_log`, undo.
3. Relay: capture and item tools, triage route, `/home`.
4. Mock-ups of the TDAH design (own identity), validated before screens are built.
5. App: Now, Capture, Agent screens on the fake channel, then the real one. Screen state logic (no UI) can be built and tested before the mock-ups.
6. Relay: projects, missions, authorisation check, confirmations.
7. App: Overview, project / mission screens.
8. Export and deletion, once their rules are decided.

### 12.2 Photo drops (Decided 2026-12-14)

Issue #61.

- **Retention.** The photo file is kept as long as its capture exists, and deleted with it: undoing the drop deletes the file. The items made from it stay as usual. A photo stored but never recorded as a capture is deleted by the next photo upload once it is a day old. One photo belongs to one capture only. HEIC is refused (JPEG, PNG, WebP only); converting it on the phone is left for later.
- **Where.** The relay stores the file next to the TDAH database (`tdah-photos/`, same volume), under an opaque `file_ref` it makes. The copy attached to the agent's conversation is only a passing one: the WebUI deletes attachments with their conversation.
- **Flow.** The app stores the photo (`POST /api/tdah/photos`), attaches the same image to the chat turn with a line `[Photo TDAH : file_ref=…]`, and the agent records one capture (`source` photo, that `file_ref`, a short transcription in `raw_text`) with its items, in one change group. A photo capture whose `file_ref` the relay did not store is refused (`INVALID_ARGUMENTS`).
- **Later.** Showing the photo again in the app is not built yet.

### 12.3 Projects and missions (Decided 2026-12-15)

Decisions taken before milestone 2 ("Projects and missions").

- **First digital project type.** A written document: the agent produces a document (letter, plan, comparison, checklist) stored on the relay, and the mission is done when the person marks it verified against the agreed result.
- **Capabilities.** An authorisation row grants one of:
  - `document.write`: write and change the mission's document;
  - `items.write`: create or change the person's items on behalf of the mission;
  - `calendar.read`: read calendar slots to propose a date;
  - `calendar.write`: create or move an event. The relay checks the authorisation, then the phone writes through `CalendarWriter`. Decided 2026-12-16 (#73): create only in this version, each creation confirmed by the person (§5.4).
  Any other action for a mission is refused (`TDAH_NOT_AUTHORISED`).
- **Read-only web access: yes.** Hermes's web tools reach the internet without going through the relay, so the relay cannot check them per mission: reading the web is allowed for the whole `tdah` profile, never per mission. T-25 proves it can only read (no posting, no sending). A page may carry text written to steer the agent; the safeguard is that every write still goes through the relay's authorisation check.
  - **Revised 2026-12-16 (#72): web stays off.** Reading a page means requesting a URL, and a URL can carry data: a page written to steer the agent could get it to "read" `https://site/?notes=<the person's items>`, so data leaves with no write through the relay. The person then chose search only (no page fetch). Tried on the production profile: Hermes' `search` toolset holds only `web_search`, but with the `openai-codex` model it is served by the provider's own hosted web tool (`web.run`), which also opens pages (it opened `https://example.com` on request). Search-only is not possible with this model, so the change was reverted the same day (`config.yaml.bak-before-72-search`) and checked: the agent again has no web tool. To revisit with a guard the relay controls (an allowed-sites list, or the relay fetching pages itself) or a model whose search cannot open pages.
- **Calendar in this milestone.** `CalendarWriter` moves to `:hermes-core` (touches the Hermes app), `calendar.write` goes through the check (T-26), and scenario 2 joins the milestone exit.
- **Mind map: a drawn graph.** Nodes and links drawn on screen, in its own issue, apart from the idea sheet (T-27).

### 12.4 Now screen extras (Decided 2026-12-17, #93)

Deferred from the mock-up pass (#65, D5 and D6). The person chose to build all four mock-up extras and to queue gestures offline.

- **Duration (« 5 min »).** A new item field `duration_min` (whole minutes, 1 to 480, null by default), set by the agent with `tdah_create_item` / `tdah_update_item` only when it is plain (« un message suffit ») or the person said it; never a guess dressed as a fact. The Now card shows « N min » next to the date only when set.
- **« Préciser la date »** on an uncertain date (screen 8). A sheet: « Choisis un jour. Rien n’est fixé sans toi. », then today, tomorrow, the days that fit the person's own words when there are any (« début de semaine prochaine » gives Monday and Tuesday of next week), « Un autre jour » (a date picker), and « Laisser la date ouverte » (closes, changes nothing). A day chosen sets `due_at` and clears `due_uncertain` as the person (`actor = user`), the words kept in `due_hint`, one undoable change group; the toast offers Annuler.
- **« En choisir une autre ».** A sheet with the 3 actions that come next by the §12.1 rules, each with its reason (« L’agent les garde au chaud, rien ne se perd. »). The agent stores them with the next action (`tdah_set_next_action` takes up to 3 alternatives, each an open task or deadline with a non-blank reason, never an idea), so their reasons are the agent's and stay true by the same rule. Tapping one makes it the next action for today as the person, with its stored reason, one undoable change group. No alternatives stored: the button asks the agent, as today.
- **Overload card** (screen 9, `kind = triage`): « Trier 5 éléments » asks the agent as today; « Reporter » hides the card until tomorrow; « Refuser » hides it until a new capture arrives to triage. Both are kept on the phone only and change no item (« refuser laisse tout comme avant »).
- **Offline gestures.** Faire, Reporter and Abandonner on the next action are kept on the phone when the relay cannot be reached, shown as waiting to send, and sent when it is back, like drops (§9). Déléguer, Regrouper and « En choisir une autre » still need the agent and stay off with their reason. A queued gesture carries the item's `updated_at` as read; if the item changed since (the agent postponed it, it was already done), the relay applies nothing and the app says so on Now (« Pas fait : cette action a changé entre-temps. »), never overwriting the newer change.

Built 2026-12-17 (#93, relay part): **duration**: column `item.duration_min` (integer 1 to 480, null by default, the schema refuses anything else), added to older files when the relay opens them; set by the agent with `tdah_create_item`, `tdah_update_item` (`null` clears it) and on a drop's items (`tdah_add_capture_with_items`), strictly an integer (no float, string or bool), anything else `INVALID_ARGUMENTS` with nothing written; logged and undoable, `items.write` unchanged for a mission's item; returned on every item row (`GET /items`, in `GET /home` the next action's item, `deadlines` and `uncertain_deadlines`, `tdah_list_items`, `tdah_get_next_action`). **Alternatives**: column `next_action.alternatives` (JSON list, `[]` by default, added to older files on open); `tdah_set_next_action` takes optional `alternatives`, at most 3 `{"item_id", "reason"}`, each an existing open item that can be a next action (kind `task` or `deadline`, state `open`; never an `idea` nor a `thought`), not the next action's own item, each once, reason not blank, none for `kind = triage`; anything else `INVALID_ARGUMENTS` with nothing written. Stored in the next action's row, so in its change group and undone with it; a `tdah_set_next_action` without `alternatives` stores none. `GET /home` `next_action.alternatives` and `tdah_get_next_action` give `{"item": <item row as in /items>, "reason"}` in stored order, only items still open tasks or deadlines (filtered on read, nothing written), `[]` when none. **Choosing**: `POST /api/tdah/next-action/choose` `{"item_id"}` (app-only action `app_choose_alternative`, actor `user`): the item must be a stored alternative still an open task or deadline, else `INVALID_ARGUMENTS`; it becomes the next action (`chosen_by = user`) with its stored reason and takes the previous next action's item and reason in its place among the alternatives; one undoable change group, answers `change_group_id`. **Préciser la date**: `POST /api/tdah/items/{item_id}/due` with only `{"due_at": "YYYY-MM-DD"}` (a real date, ASCII digits; any other key or value `INVALID_ARGUMENTS`, 400) (app-only action `app_set_due`, actor `user`): sets `due_at`, sets `due_uncertain` false, keeps `due_hint`; one undoable change group, answers `change_group_id`; unknown item `TDAH_NOT_FOUND` (404), item not open `INVALID_ARGUMENTS`. Both app actions are no MCP tools and are refused to the agent. **Queued gestures**: `POST /api/tdah/items/{item_id}/state` accepts an optional `expected_updated_at` (a string, else `INVALID_ARGUMENTS` 400); when it differs from the item's current `updated_at`, checked inside the write's own transaction, nothing is written and the answer is HTTP 409 `{"error_code": "INVALID_ARGUMENTS", "changed": true, "message": "the item changed since it was read"}`; absent, the route is unchanged. No new error code. The field descriptions and `SOUL.md` teach the agent `duration_min` only when plain or said, never a guess, and up to 3 alternatives with every next action (tasks or deadlines, never an idea), each with a true reason in French. The phone's side (Now card, sheets, offline queue) is not built here.

Built 2026-12-17 (#93, app part): items read `duration_min` (null when missing) and `updated_at`; the Now card shows « N min » after the date only when set. An uncertain-date next action has « Préciser la date »: the sheet « Préciser la date » / « Choisis un jour. Rien n’est fixé sans toi. » offers Aujourd’hui, Demain, the days that fit the person's words (`DueDays`: « début de semaine prochaine » gives Monday and Tuesday of next week, « fin de semaine » this Friday and Saturday, next week's from Saturday on, « fin de semaine prochaine » next week's, « semaine prochaine » next week's Monday, a weekday name its next date, the same weekday as today being next week's; next week starts on the Monday after today, as « Semaine prochaine » when postponing; any other words give none), « Un autre jour » (a date picker, no past day) and « Laisser la date ouverte » (closes, no write); a day calls `POST /items/:id/due`, toast « Date précisée : lundi 21 » with Annuler. A malformed alternative is skipped, never failing the whole of `GET /home`. « En choisir une autre » with alternatives opens the sheet (« L’agent les garde au chaud, rien ne se perd. », each title and reason); a tap calls `POST /next-action/choose`, toast « Prochaine action : <titre> » with Annuler, Now read again; it needs only the relay, so it stays on while the agent alone is down; without alternatives it asks the agent as before. The overload card (`kind = triage`, titled « Trier avec l’agent ») has « Trier ensemble » (asks the agent as before), « Reporter » (hidden until tomorrow, toast « Tri reporté à demain. ») and « Refuser » (hidden until a capture newer than the newest `new` one at refusal shows in `GET /captures?status=new`, toast « Tri refusé : tout reste en place. »; refused without reading the captures (offline), it stays hidden and the next successful read sets that newest one, so the captures already waiting never bring it back), kept in DataStore only; while hidden, a line says why with « Reprendre le tri » and « Voir tous les éléments ». Faire, Reporter and Abandonner, offline or when the relay cannot be reached, are kept on the phone (`GestureOutbox`, a JSON file like the drop outbox, one per item) with the item's `updated_at`, a postpone with the person's choice (Ce soir, Demain, Semaine prochaine) dated on the day it is sent, so its toast stays true (a fixed day already past when it could leave is not sent: « Pas reporté : le jour choisi est passé. Choisis-en un autre. »); the card shows « En attente d’envoi » and which gesture waits, under the gestures « Hors ligne, Faire, Reporter et Abandonner sont gardés sur ce téléphone. Le reste revient avec le réseau. »; they are sent with `expected_updated_at` when Now is read again (app start, Réessayer, network back): written, its toast with Annuler and the next action asked again (§12.1); a 409 `changed` drops it: the items in the gesture's state are read, and if the item is already there (its earlier reply was lost) it is taken as done (its toast, without Annuler since the change group is unknown), else Now shows « Pas fait : cette action a changé entre-temps. » with the item's title and OK; another refusal drops it and is said as before; a rejected token or no answer keeps it. An item read without `updated_at` (a snapshot from an older version) is not kept, its gestures stay off offline. Not built: the mock-up's Annuler on the overload toasts (« Reprendre le tri » undoes instead) and its counts (« Trier 5 éléments », « Tri refusé : les 14 éléments… », « Voir les 14 éléments »): the request to the agent names no count and the relay gives none; the mock-up's « Changer la date » after a date is set (the date is then firm, no longer uncertain); the « N min » and kept gestures are not shown elsewhere than Now; nothing of this was checked on a device yet.

### 12.5 Mind map of an idea (Decided 2026-12-17, #105)

Screen 10 (`Idee-jardinage`) shows « Fiche » and « Carte mentale » as two views of one idea. The person decided:

- **Content.** The idea at the centre and the 5 fixed branches of its sheet (Intérêt, Bénéfices, Contraintes, Inconnues, Première action), always there, never removed nor renamed. Under each branch, free nodes (« Faut-il des photos ? » under Inconnues), each a short label. Stored on the relay, apart from the sheet's fields: the map never rewrites the sheet, nor the sheet the map.
- **Who writes.** The agent (builds it from the person's drops and what they say) and the person (corrects it on the phone). Each change is logged in its change group and undoable; the actor is recorded (`agent` / `user`). Writing the map is not a commitment: no item, project or step is ever created from it.
- **Editing on the phone.** Tapping a node opens a sheet: « Ajouter dessous », « Renommer », « Retirer » (a branch: only « Ajouter dessous » and « Voir la rubrique », which opens the sheet view at that field). Layout is automatic; nothing is placed by hand.
- **Size.** At most 3 levels below the idea: branch → node → sub-node, and at most 30 free nodes per idea. Past either, the addition is refused with a plain sentence (« La carte est pleine : retire un nœud d’abord. » / « Pas plus de deux niveaux sous une rubrique. »), never silently cut.

Proposed shape (confirmed in the build, revised the same day: the sheet lives on a project of kind `idea`, so the map does too): a table `idea_node` (`id`, `project_id` the idea project, `branch` one of `interest` | `benefits` | `constraints` | `unknowns` | `first_action`, `parent_id` null for a node right under its branch, `label` 1 to 120 characters, `position`, `created_at`, `updated_at`). Removing a node removes its sub-nodes in the same change group. Agent tools (taking `project_id`) `tdah_add_idea_node`, `tdah_rename_idea_node`, `tdah_remove_idea_node`, `tdah_get_idea_map`; app routes as the person `GET /api/tdah/projects/{id}/map`, `POST /api/tdah/projects/{id}/map/nodes`, `PATCH` and `DELETE /api/tdah/map/nodes/{node_id}`; only a project of kind `idea` has a map (`INVALID_ARGUMENTS` otherwise); existing error codes only. Offline: the last map read stays visible under the unavailable banner, every edit off with its reason (§9).


Built 2026-12-17 (#105, relay part): the map belongs to a **project of kind `idea`** (the idea's sheet, `interest` … `first_action`, lives on the project), not to an item: the proposed `item_id` became `project_id`. **Table** `idea_node` (`id`, `project_id` → `project`, `branch` one of `interest` | `benefits` | `constraints` | `unknowns` | `first_action`, `parent_id` → `idea_node`, null right under the branch, `label` 1 to 120 characters once trimmed (stored trimmed), `position` among siblings, a new node going last, `created_at`, `updated_at`), created in older files when the relay opens them; the 5 branches are fixed and not stored. A schema trigger keeps at most 30 nodes per project, so an undo cannot overfill a map either. **Rules**, the same for the agent and the person: only a project of kind `idea` has a map (another kind `INVALID_ARGUMENTS`; unknown project or node `TDAH_NOT_FOUND`, also an unknown `parent_id`); a parent must be right under its branch and of the same project, the child takes its branch (another branch, or a parent of another project: `INVALID_ARGUMENTS`); a parent that is already a sub-node is `INVALID_ARGUMENTS` with `"reason": "too_deep"`; the 31st node is `INVALID_ARGUMENTS` with `"reason": "map_full"`; a blank label or one over 120 is `INVALID_ARGUMENTS`; a node whose project is no longer of kind `idea` is neither renamed nor removed (`INVALID_ARGUMENTS`). Every write is one change group logged with its actor (`agent` / `user`) and undone by the existing rules: removing a node removes its sub-nodes in the same group (sub-nodes first, so one undo restores the node then its sub-nodes); undoing an add is refused (`TDAH_UNDO_REFUSED`) once a sub-node was added under it or it was renamed, and undoing a removal that would bring the map past 30 nodes is refused. The map never rewrites the sheet. The agent's map writes take the same checks as its writes of the sheet's fields (`tdah_upsert_project`): none tied to a mission, no `mission_id`. **Map view** (tool and route alike): `{"project_id", "title", "count", "max": 30, "branches": [{"branch", "label", "nodes": [{"id", "label", "children": [...]}]}]}`, always the 5 branches in order with « Intérêt », « Bénéfices », « Contraintes », « Inconnues », « Première action », nodes and children by `position`. **Agent tools** (MCP, actor `agent`): `tdah_get_idea_map {project_id}` → map view; `tdah_add_idea_node {project_id, branch, parent_id?, label}` → `{node_id, change_group_id}`; `tdah_rename_idea_node {node_id, label}` → `{change_group_id}`; `tdah_remove_idea_node {node_id}` → `{change_group_id}`; over MCP a refusal's `reason` is in the error's JSON payload. **App routes** (app-only actions `app_get_idea_map`, `app_add_idea_node`, `app_rename_idea_node`, `app_remove_idea_node` through `run_app`, actor `user`, never listed nor callable over MCP): `GET /api/tdah/projects/{project_id}/map`; `POST /api/tdah/projects/{project_id}/map/nodes` with only `branch`, `parent_id`, `label` (any other key `INVALID_ARGUMENTS`, 400); `PATCH /api/tdah/map/nodes/{node_id}` with only `label`; `DELETE /api/tdah/map/nodes/{node_id}`; errors as other app writes (`INVALID_ARGUMENTS` 400 with `reason` passed through in the body, `TDAH_NOT_FOUND` 404, `TDAH_UNDO_REFUSED` 409 on undo). No new error code. The tool and field descriptions and `SOUL.md` teach the agent to build or extend the map when the person explores an idea or asks for its map, one node per thought under the right branch, short labels in his own words, the map committing to nothing (no item, project or step created from it), and the limits (3 levels, 30 nodes) said plainly when reached. The phone's side is not built here.

Built 2026-12-17 (#105, app part): the idea screen (screen 10) has the mock-up's « Fiche » / « Carte mentale » switch under « Explorer n’engage à rien »; « Fiche » is the #74 sheet, unchanged. « Carte mentale » reads `GET /api/tdah/projects/{project_id}/map` for the idea project opened from the Overview and draws, after `MapLayout` (automatic, nothing placed by hand): the idea on top, ringed in amber, then three columns, left to right, branches, nodes and sub-nodes, each linked to its parent by a line; every leaf has its own row and a parent sits in the middle of its children, so 30 nodes on 3 levels never overlap (tested); the columns share the screen's width (104 dp at least each; boxes 64 dp high, taller at a larger system font size so 3 lines always fit; a longer label ends with an ellipsis after 3 lines, in full in its sheet), so a phone scrolls the map down with the page, and sideways too on a screen narrower than about 392 dp (the map needs 352 dp inside the page's 20 dp margins, ex. a 360 dp phone pans by about 32 dp); no pinch. « N nœuds sur 30 » (« 0 nœud », « 1 nœud ») sits above the map, in secondary text; under it « Touche une branche ou un nœud pour le modifier ou revenir à sa rubrique. Modifier la carte ne change pas la fiche. » (the mock-up's « Une carte simple de la fiche » is not used: the map is not the sheet, §12.5). Tapping a box opens a sheet with its kind (« Rubrique », « Nœud », « Sous-nœud »), its full label and what it offers (`MapEdit`): a node « Ajouter dessous », « Renommer », « Retirer »; a sub-node only « Renommer », « Retirer »; a branch « Ajouter dessous », « Voir la rubrique » (back to « Fiche », scrolled to that field); the idea itself nothing. Add and rename show a short field (« Ajouter sous « … » », « Nouveau nom », a count « n / 120 »), the button off until the label is 1 to 120 characters once trimmed; the trimmed label is sent. « Retirer » removes at once (no confirmation; Annuler brings it back), its toast naming the sub-nodes removed with it. Each write calls its contract route as the person (`POST /api/tdah/projects/{project_id}/map/nodes`, `PATCH` / `DELETE /api/tdah/map/nodes/{node_id}`); its toast (« Ajouté : « … » », « Renommé : « … » », « Retiré : « … » et ses N sous-nœuds ») offers Annuler through `POST /undo/{change_group_id}`; the edits stay off until the write or undo is answered and the map read after that answer is back (a read that left earlier, ex. « Carte mentale » tapped again, never unlocks them); an open sheet follows the map read again (its node as it is now) and closes once its node is gone. Refusals: `reason` `map_full` gives « La carte est pleine : retire un nœud d’abord. », `too_deep` « Pas plus de deux niveaux sous une rubrique. », any other refusal is told as on the mission screen (code in French, the relay's message); a map holding its `max` nodes turns « Ajouter dessous » off with the same full-map sentence. The last map read of each idea is kept on the phone (`tdah_maps.json`, cleared with the other snapshots on a new connection); offline it shows under the unavailable banner with every edit off and « Indisponible hors ligne : ça revient avec le réseau. », « Voir la rubrique » still on; a map never read on this phone is said so (« La carte n’a pas encore été lue sur ce téléphone. ») with Réessayer, never a fake map; a rejected token is told. Shown again after the app was killed, the view reads its map itself (Réessayer also there while nothing was read). Not built: the mock-up's radial look (5 branches around the idea) for a column layout that stays legible with 30 nodes on a phone; moving a node or changing its order (the relay has no route for it); nothing of this was checked on a device or emulator yet (unit tests and the debug APK build only).

### 12.6 Overview as a zoomable map (Decided 2026-12-18, #147)

The 2026-12-13 decision kept the list as the Overview's default and the map (`Vue-ensemble-carte`, `Vue-ensemble-carte-hors-ligne`) for later, after trials; on 2026-12-18 the person chose to decide it now. They decided:

- **Content.** As the mock-up: one zone per group of the list view (Échéances with « N proches », À faire, Délégués, Reportés, Abandonnés, « N éléments »), each its name and its count only, never the items' titles; and each project as its own shape with its state as the list shows it (« 2 étapes sur 5 », Idée, a mission's « Attend ma décision »). Calm, little text. The map reads the same data as the list (no new relay route) and shows nothing the list does not.
- **Tap.** A zone opens its detail: the list view at that zone's section; a project opens its screen, as from the list.
- **Zoom.** « + » and « − » buttons with the percentage, as the mock-up; no pinch required (48 dp targets, labelled for TalkBack). The map can be scrolled when zoomed in.
- **Which view opens.** « Liste » / « Carte » switch at the top; the list the first time, then the last view chosen, remembered on the phone.
- **Offline** (mock-up `Vue-ensemble-carte-hors-ligne`): the last snapshot under the unavailable banner, as the list (§9): « En attente d’envoi » with the drops waiting, projects' missions « État inconnu »; nothing claims to be current.

