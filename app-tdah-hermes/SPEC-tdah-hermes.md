# TDAH Hermes: development specification (v0, draft)

Working name. A copilot that turns confusion into the next concrete step, without adding needless prompts.
Not a diagnostic tool nor a medical treatment.

Status of every statement in this file:

- **Decided**: approved in the product brief (CDC: vision, general architecture, security goals, stages, scenarios) or by Yoann in conversation.
- **Proposal**: written for this spec, to be reviewed. Nothing marked Proposal is decided.
- **Open**: to decide; listed again in §12.

Source of the decided parts: the decision presentation of the CDC (2026-12, "Présentation décisionnelle · conception en cours"). The full `cdc.md`, `diagramme.md`, `cdc-vision.html` and `etat-existant.html` live in the architect profile's workspace and were not read for this draft: where they say more, they win.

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
- End-to-end execution of a delegated project is tried on **one first project type**, chosen during trials, before widening (Open: which type).
- First user: Yoann, alone.

**Out of v1** (Decided): smart glasses, capture of conversations (both are leads to explore, not commitments); distribution to other people (stage 4, §11).

**Open**: notification and "presence" settings, tuned after trials.

## 3. Architecture

Same pattern as Budget (Decided on 2026-12-12: built inside `hermes-android` for now).

```
Person (text, voice, photo; mission authorisations; export / deletion)
  -> Android app :tdah  (next action, deadlines, states; read cache only)
       |-- chat ------> AgentChannel (interface, §3.1)
       |                  v1 implementation: Hermes WebUI, TDAH profile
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

### 3.1 AgentChannel: the chat behind an interface

Decided 2026-12-12: the screens never talk to the WebUI or the relay directly. They talk to one interface, so the transport can change later (a private, WebUI-less version is planned where the relay talks to Hermes) without touching the screens.

Decided 2026-12-13: it lives in `:hermes-core`, so Budget can adopt it later and the future WebUI-less repo can take it as is. Budget is not changed for now. Shape (Proposal):

```kotlin
interface AgentChannel {
    suspend fun openConversation(): ConversationId          // new or resumed session
    suspend fun attach(conversation: ConversationId, file: LocalFile): AttachmentRef
    suspend fun send(conversation: ConversationId, text: String, attachments: List<AttachmentRef>): TurnId
    fun events(turn: TurnId): Flow<AgentEvent>              // streamed until Done or Failed
    suspend fun answerClarify(turn: TurnId, requestId: String, choice: String)
    suspend fun answerApproval(turn: TurnId, requestId: String, approved: Boolean)
    suspend fun cancel(turn: TurnId)
}

sealed interface AgentEvent {
    data class Token(val text: String)
    data class Reasoning(val text: String)
    data class ToolStarted(val name: String, val preview: String?)
    data class ToolFinished(val name: String, val ok: Boolean, val durationMs: Long?)
    data class Clarify(val requestId: String, val question: String, val choices: List<String>)
    data class Approval(val requestId: String, val summary: String)
    data class Attachment(val url: String, val mime: String)
    data object Done
    data class Failed(val reason: ChannelFailure)          // Unreachable, Unauthorized, AgentError, Cancelled
}
```

- v1 implementation `WebUiAgentChannel`: the same calls as `budget/agent/MarioClient.kt` (`/api/session/new`, `/api/upload`, `/api/chat/start`, SSE stream, `/api/clarify/respond`, `/api/approval/respond`, `/api/chat/cancel`), pinned to the TDAH profile.
- `Failed(Unreachable)` drives the degraded mode (§9). A test double `FakeAgentChannel` drives all screen-state tests.
- Mapping the existing `HermesSseEvent` onto `AgentEvent` is a pure function, tested first.

## 4. Data model (Proposal)

Same conventions as Budget: ids, `created_at`, `updated_at`, ISO 8601 dates, every write logged in `change_log`.

**capture** (a drop, as received)
- `source` (`text` | `voice` | `photo`), `raw_text` (text or transcription), `file_ref` (nullable, photos only), `received_at`
- `status` (`new` | `processed` | `kept`): `kept` = stays as is, no task created
- Voice (Decided 2026-12-13): transcribed **on the phone** by Android speech recognition; only the text is sent; the audio is not kept anywhere.
- Open: retention and deletion of photo files.

**item** (what the agent or the person made of a capture)
- `capture_id` (nullable: an item can be created in chat), `kind` (`task` | `deadline` | `thought` | `idea`), `title`, `note`
- `due_at` (nullable), `project_id` (nullable), `group_id` (nullable)
- `state` (`open` | `done` | `delegated` | `postponed` | `abandoned`), `state_reason` (text, **optional**, Decided 2026-12-13: the app offers one-tap quick reasons such as "not now" or "no longer useful"; the change is logged either way), `postponed_until` (nullable), `delegated_to` (text or mission id)
- `source` (`user` | `agent`), `review_hint` (the agent's doubt, as in Budget)
- `abandoned` is a state, never a deletion: the item stays visible in history.

**next_action** (what the home screen shows)
- `item_id`, `reason` (one short sentence), `chosen_by` (`agent` | `user`), `chosen_at`
- One current row. Changing it is a logged write.
- Decided 2026-12-13: **the agent chooses** and writes the reason; the person can pick another item in one gesture (`chosen_by = user`). The agent's choosing rules live in the `tdah` profile, not in the app (Open: the rules and their inputs).

**project**
- `title`, `kind` (`idea` | `real_world` | `digital`), `state` (`exploring` | `planned` | `delegated` | `done` | `abandoned`), `outcome` (expected result), `limits` (text)

**mission** (delegated work on a project)
- `project_id`, `goal`, `limits` (what the agent may and may not do), `authorisations` (list, §5.2), `status` (`running` | `needs_decision` | `blocked` | `done` | `failed`), `status_reason`, `result` (nullable), `result_verified` (bool, set by the person)

**authorisation**
- `mission_id`, `capability` (ex. `calendar.write`, `reminder.create`; list Open), `scope` (JSON), `granted_at`, `revoked_at`

**change_log**: same as Budget (`change_group_id`, `actor`, `entity`, `entity_id`, `before`, `after`, `created_at`, `undone_at`). Retention **90 days**, purged like Budget's (Decided 2026-12-13); past that, a change can no longer be undone, the current state stays.

## 5. Agent contract

### 5.1 Tools (Proposal)

Prefix `tdah_`, listed and usable for the TDAH profile only.

| Tool | Effect |
|---|---|
| `add_capture` | stores a drop (text, transcription, photo ref) |
| `create_item`, `update_item` | create or change an item; the agent always gives a `state_reason` when it postpones or abandons (optional only for the person) |
| `set_next_action` | sets the next action with its reason |
| `upsert_project` | creates or changes a project |
| `create_mission` | creates a mission in `needs_decision`: it starts only when the person grants its authorisations in the app |
| `report_mission_status` | `running`, `needs_decision`, `blocked`, `done` (with result) or `failed`, always with a reason |
| `list_items`, `list_projects`, `get_mission` | read |
| `undo(change_group_id)` | undo a group of changes |

No tool lets the agent grant, widen or confirm an authorisation (Decided in spirit: the control is distinct from the agent).

### 5.2 Independent authorisation check (Decided goal, mechanism Open)

Decided: a control **distinct from the agent** checks authorisations before each action; an authorisation that is absent, revoked or unverifiable **blocks** the action and **warns** the person.

Proposal for v1, reusing the Budget confirmation mechanism:

- Every `tdah_*` tool that acts for a mission carries `mission_id`. The relay, not the agent, checks the matching `authorisation` row before writing.
- No valid row: nothing is written, the tool answers `TDAH_NOT_AUTHORISED` with the missing capability, the mission goes `blocked`, and the app shows it.
- An action beyond the limits can be proposed: the relay freezes it and answers `TDAH_VALIDATION_REQUIRED` with a `confirmation_id`; **only the app** confirms (`POST /confirmations/:id`), as in Budget.
- Limit: this checks only actions that go through the relay. Decided 2026-12-13: the `tdah` profile's other Hermes tools are switched off (§3), so nothing it does bypasses the check. To verify on the real profile: that the switch-off actually holds (a test, not an assumption).

### 5.3 When the agent must ask (Decided)

Limit crossed, unplanned major decision, uncontrolled risk, missing access, or being blocked: the agent stops, sets the mission `needs_decision` or `blocked` with a reason, and asks in the chat.

### 5.4 Calendar (Decided)

`CalendarWriter` currently requires a confirmation on the phone. It stays so until the independent authorisation check is designed and verified. Calendar security and autonomy are not demonstrated.
Note: `CalendarWriter` lives in `:app` (mobile control), not in `:hermes-core`; reusing it in `:tdah` means moving it first (Open, touches the Hermes app).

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

- `GET /home`: current next action with reason, count of items to triage, nearest deadlines, missions needing a decision.
- `GET /captures?status=`, `GET /items?kind=&state=&project=`, `GET /deadlines?days=`
- `POST /items/:id/state` (`{state, reason, postponed_until?}`): direct triage by the person (`actor = user`, undoable). Exception to read-only, like classifying an operation in Budget.
- `GET /projects`, `GET /projects/:id`, `GET /missions/:id`
- `POST /missions/:id/authorisations`, `DELETE /missions/:id/authorisations/:aid`: grant and revoke (person only).
- `POST /missions/:id/verify` (`{verified: bool, note?}`): the person checks a result.
- `GET /pending`, `POST /confirmations/:id`, `POST /pending/:id/reject`, `POST /undo/:change_group_id`, `GET /changes?since=`: as Budget.
- `GET /export`, `POST /delete-all`: Open (format, what is covered, backups and providers).

Errors: body `{"error_code", "message", ...}`; 400 / 404 / 403 (`TDAH_NOT_AUTHORISED`) / 409.

## 7. Screens (no mock-ups yet)

Bottom navigation, 3 tabs: **Now**, **Overview**, **Agent** (Decided 2026-12-13). The content of each screen below is a Proposal.

1. **Now**: one next action and its reason; buttons do / delegate / postpone / group / abandon; a capture button (text, voice, photo) always reachable.
2. **Capture**: a quick sheet; text, voice or photo; sends to the agent through `AgentChannel`, shows a receipt of what was kept or made.
3. **Overview**: deadlines, items by state, projects; nothing hidden by default, abandoned items reachable.
4. **Project / mission**: goal, limits, authorisations (grant / revoke), status with reason, result and "verified" check.
5. **Agent**: chat, clarify questions with quick answers, approvals, receipts with Undo.
6. **Unavailable banner**: §9.

Design (Decided 2026-12-13): **its own identity**, designed for ADHD (calmer, less dense), not Budget's. Mock-ups come before any screen is built. Open: the design itself, dark mode, voice capture UX.

## 8. Notifications

Decided 2026-12-13: **minimum at first**: only when a mission needs a decision or is blocked, through a periodic `WorkManager` check by the app (as Budget's review notice, no push server). Deadline reminders and anything else are added after trials, if they prove useful.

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

Decided on 2026-12-13 and moved into the sections above: profile (`tdah`, one), next action chooser (agent, person overrides), tool switch-off, offline capture, 3 tabs, own design, minimal notifications, optional reasons, on-phone voice, 90-day history, `AgentChannel` in `:hermes-core`. First project type: confirmed as chosen during trials.

Still open:

1. The agent's rules for choosing the next action (inputs, priorities).
2. Read-only web access for the `tdah` profile, yes or no.
3. Capability list for authorisations.
4. Moving `CalendarWriter` to `:hermes-core`.
5. Photo retention and deletion.
6. Export format and deletion scope (copies, backups, AI providers, delays).
7. AI providers, processing location, retention (EU hosting and GDPR targeted, not demonstrated).
8. Design and mock-ups.
9. How to test scenario 5 (several users).

## 13. Development plan (Proposal)

Approved stages (Decided): examine and test the existing on an isolated trial; build daily and project flows with protections; trial with real tasks and one framed digital project; prepare distribution.

Steps for stage 2, each in TDD:

1. `AgentChannel` interface, `HermesSseEvent` -> `AgentEvent` mapping, `WebUiAgentChannel`, fake for tests.
2. Relay: `tdah.db` schema, `change_log`, undo.
3. Relay: capture and item tools, triage route, `/home`.
4. Mock-ups of the TDAH design (own identity), validated before screens are built.
5. App: Now, Capture, Agent screens on the fake channel, then the real one. Screen state logic (no UI) can be built and tested before the mock-ups.
6. Relay: projects, missions, authorisation check, confirmations.
7. App: Overview, project / mission screens.
8. Export and deletion, once their rules are decided.
