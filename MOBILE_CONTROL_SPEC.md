# Spécification Protocole & Architecture — Contrôle Mobile Hermes

**Version du protocole :** `mobile-control/1`  
**Date :** 1er octobre 2026  
**Statut :** Spécification d'implémentation

---

## 1. Topologie & Flux Réseau

```mermaid
sequenceDiagram
    autonumber
    actor User as Utilisateur Android
    participant App as Hermes App (Android)
    participant Relay as VPS Mobile Relay (/ws/device & /mcp)
    participant Hermes as Profil Hermes (Mario/Gaston/John)
    participant TargetApp as Application Cible (ex: LinkedIn)

    Note over User,App: Étape 1 : Appairage & Configuration
    User->>App: Active Service d'Accessibilité
    User->>Relay: Génère code d'appairage à usage unique (5 min)
    App->>Relay: Appairage avec device_token révocable
    
    Note over User,App: Étape 2 : Démarrage de Session Locale
    User->>App: Démarre Session (Cible: LinkedIn, Profil: Mario, Mode: Interaction, 15 min)
    App->>Relay: WSS session_start (session_id, package, profile, mode, duration)
    Relay-->>App: session_started_ack

    Note over Hermes,Relay: Étape 3 : Exécution MCP
    Hermes->>Relay: MCP mobile_observe()
    Relay->>App: WSS command (observe, target_package, screen_revision)
    App->>App: Barrières de sécurité (Foreground check, timeout, package)
    App->>TargetApp: AccessibilityService.getRootInActiveWindow()
    App-->>Relay: WSS result (status: success, elements, screen_revision: "rev-1")
    Relay-->>Hermes: MCP result (Arbre textuel accessible filtré)

    Hermes->>Relay: MCP mobile_click_element(element_ref: "el-42", screen_revision: "rev-1")
    Relay->>App: WSS command (click_element, ref: "el-42", rev: "rev-1")
    App->>App: Validation locale (rev == "rev-1", foreground, mode == interaction)
    App->>TargetApp: node.performAction(ACTION_CLICK)
    App-->>Relay: WSS result (status: success, executed_at)
    Relay-->>Hermes: MCP result (Action exécutée)
```

---

## 2. Enveloppes des Messages (`mobile-control/1`)

### 2.1 Authentification du Téléphone (WSS)
```json
{
  "protocol": "mobile-control/1",
  "type": "auth",
  "device_id": "dev_a1b2c3d4",
  "device_token": "secret_token_from_pairing"
}
```

### 2.2 Démarrage de Session (Téléphone -> Relais)
```json
{
  "protocol": "mobile-control/1",
  "type": "session_start",
  "session_id": "ses_998877",
  "target_package": "com.linkedin.android",
  "allowed_profile": "mario",
  "mode": "interaction",
  "duration_seconds": 900
}
```

### 2.3 Arrêt de Session (Téléphone -> Relais ou Relais -> Téléphone)
```json
{
  "protocol": "mobile-control/1",
  "type": "session_end",
  "session_id": "ses_998877",
  "reason": "user_cancelled"
}
```

### 2.4 Commande d'action (Relais -> Téléphone)
```json
{
  "protocol": "mobile-control/1",
  "type": "command",
  "command_id": "cmd_550e8400-e29b-41d4-a716-446655440000",
  "session_id": "ses_998877",
  "device_id": "dev_a1b2c3d4",
  "operation": "click_element",
  "target_package": "com.linkedin.android",
  "screen_revision": "rev_1727798400",
  "expires_at": 1727798430000,
  "arguments": {
    "element_ref": "ref_btn_comment",
    "text": null,
    "direction": null
  }
}
```

### 2.5 Résultat d'action (Téléphone -> Relais)
```json
{
  "protocol": "mobile-control/1",
  "type": "result",
  "command_id": "cmd_550e8400-e29b-41d4-a716-446655440000",
  "status": "success",
  "error_code": null,
  "executed_at": 1727798405120,
  "message": "Action exécutée avec succès.",
  "data": {
    "screen_revision": "rev_1727798405",
    "package_name": "com.linkedin.android",
    "elements": [
      {
        "element_ref": "ref_btn_comment",
        "class_name": "android.widget.Button",
        "text": "Commenter",
        "content_desc": "Ajouter un commentaire",
        "clickable": true,
        "editable": false,
        "bounds": "[120, 850][350, 920]"
      }
    ]
  }
}
```

---

### 2.6 Session confirmation and state sync (relay → phone)

A session is **active only after the relay confirms it**. The phone shows it as pending
until `session_started_ack` arrives and never as active on `session_error` or timeout.

| Message | When | Key fields |
|---|---|---|
| `auth_ok` | device authenticated | — |
| `auth_error` | unknown device or bad credentials (socket then closed) | `error_code: DEVICE_AUTH_FAILED` |
| `session_state` | right after `auth_ok` (reconnection sync) | `active`, and if active: `session_id`, `profile`, `device_id`, `target_package`, `mode`, `expires_in_seconds` |
| `session_started_ack` | session registered | `session_id`, `profile`, `device_id`, `expires_in_seconds` |
| `session_error` | session refused | `session_id`, `error_code` (`DEVICE_NOT_AUTHENTICATED`, `PROFILE_NOT_ALLOWED`, `SESSION_REJECTED`), `message` |

The relay is the source of truth. On `session_state` the phone ends a local session the relay
no longer holds, and adopts one it holds but the phone does not know (the agent could act on it,
so the user must see and be able to stop it). The relay drops a device's session when its socket closes.

### 2.7 Correlating logs (no secrets)

Both sides log `event=... key=value` lines with ids only, never tokens:
relay: `device_authenticated`, `device_auth_failed`, `connection_closed` (code, reason),
`session_start_received` (`profile_requested`), `session_registered` / `session_refused`,
`session_ack_sent`, `status_lookup` (`profile` searched, `session_profiles` held, `match`),
`mcp_tool_call` (profile, session, device, mode, `device_connected`), `mcp_tool_result` (status, `error_code`),
`mcp_tool_refused` (reason), `session_desync` (phone code), `device_send_failed`.
Android (logcat tag `MobileControlWS` / `MobileControlManager`): `ws_open`, `auth_ok`, `auth_error`,
`session_start_sent`, `session_ack`, `session_error`, `session_state`, `ws_closed`,
and in `MobileControlManager`: `command_received` (command session vs local session vs pending, `ws_authenticated`),
`command_rejected` (code). Reading one `mobile_observe` across both logs: the relay's `mcp_tool_call` and the
phone's `command_received` share the `command_id`; a `command_rejected code=SESSION_NOT_ON_PHONE` means the
session is absent locally, a `mcp_tool_refused reason=SESSION_REQUIRED` means it is absent on the relay.
`/health` and `mobile_control_status` both expose the relay `instance_id`: if they differ, the phone
and the agent are talking to different relay instances.

---

### 2.7b Consents (screenshots, calendar, later others)

Every optional capability has a **named per-session consent**, off by default. `session_start` carries them as
`allow`, a list of names (`"screenshots"`, `"calendar"`, `"sms_read"`, `"call_log_read"`, `"sms_send"`, `"call_place"`, `"calendar_write"`); `session_started_ack` and `session_state` echo the
list the relay holds. Unknown names, non-string items and a non-list value are ignored. The legacy booleans
`allow_screenshots` and `allow_calendar` are still read (only a literal `true`) and echoed, for phones and
relays that predate the list; the list wins when both are present. The effective consent is the **intersection**
of the phone's choice and the relay's echo, and a session adopted from the relay never has any. Adding a consent
means one name here and one entry in the phone's `Consent` and the relay's `OPERATION_CONSENT` tables.

### 2.8 Screenshots and tap by coordinates (visual fallback)

For interfaces whose accessibility tree is unusable. Consent is **per session, off by default**, given by
the user on the phone and enforced on **both** sides.

- `session_start` carries `allow_screenshots` (boolean, default `false`; only a literal JSON `true` enables it).
  `session_started_ack` and `session_state` echo it. `mobile_control_status` reports it.
- MCP tools: `mobile_screenshot` (no arguments) and `mobile_tap_xy` (`x`, `y` integers in pixels of the last
  screenshot, `screen_revision` returned with it). Both need the consent (`SCREENSHOTS_NOT_ALLOWED` otherwise,
  refused by the relay before anything reaches the phone). `mobile_tap_xy` is also interaction-only
  (`MODE_DENIED` in observation mode); `mobile_screenshot` is allowed in observation mode once consented.
- Phone command `screenshot` answers with the usual observation plus `data.screenshot`:
  `{"mime_type": "image/jpeg", "width", "height", "data": "<base64>"}`. The relay accepts JPEG only, valid base64,
  at most 1,000,000 decoded bytes, and forwards it to the agent as an MCP `image` block next to a text block.
  An image sent for any other operation is dropped.
- Phone command `tap_xy` carries `arguments.x`, `arguments.y` and `screen_revision`. The coordinates are pixels of
  the last screenshot; the tap is refused unless it is for that capture's revision, no older than 15 s, and the
  screen did not change since (a new window or a scroll drops the capture's context); every attempt spends it.
- **What is captured.** Only the **window of the target app** (never the whole display), and only while that
  app is still in the foreground before and after the frame. Password fields that are hidden are blacked out
  before encoding; a password shown in clear cannot be detected. Protected (`FLAG_SECURE`) windows are refused
  by Android. The consent is the **intersection** of the user's choice on the phone and the relay's echo: the
  relay can remove it but never grant it, and a session adopted from the relay never has screenshots.
- **Never stored, never logged.** The relay keeps the image in memory for the response only. The audit log
  records `SCREENSHOT` with byte count and dimensions, and logs `screenshot_forwarded` / `screenshot_rejected` /
  `screenshot_dropped` without content.

- **WebUI side.** The worker turns MCP `image` blocks into Hermes's multimodal envelope. The dispatcher then applies
  Hermes's vision rule for the profile: a model that reads images gets the image; otherwise the auxiliary vision
  model describes it and the agent gets **text only**. The auxiliary path writes the image to a private temporary
  directory (0600 files) on the WebUI host, deleted right after the call. The image therefore leaves toward the
  profile's model provider, or its auxiliary vision provider: this is what the phone's consent dialog says.

### 2.9 Calendar read (native bridge, first slice)

Read-only, **per-session consent, off by default**, separate from the screenshot consent (one never opens the other).

- `session_start` carries `allow_calendar` (boolean, default `false`; only a literal JSON `true` enables it).
  `session_started_ack` and `session_state` echo it; `mobile_control_status` reports it. The effective consent is
  the **intersection** of the phone's choice and the relay's echo; a session adopted from the relay never has it.
- MCP tool `mobile_calendar_events` (optional `days`, integer 1..7, default 7). Refused by the relay before anything
  reaches the phone without consent (`CALENDAR_NOT_ALLOWED`). Allowed in observation mode: it taps and types nothing.
- Phone command `calendar_read` (`arguments.days`). The phone answers a `result` with a top-level `calendar_events`
  list, each `{title, start_ms, end_ms, location, all_day}`: nothing else is read (no attendees, notes or organiser),
  only calendars the user shows, from now to at most 7 days ahead, at most 50 events. If Android refused the
  permission the phone answers `CALENDAR_PERMISSION_MISSING`.
- The relay does not trust the list: unknown fields are dropped on parsing, at most 50 events and 200 characters per
  text are forwarded, newlines are flattened, and events sent for any other operation are dropped. The agent gets
  one text block, times in UTC.
- **Never stored, never logged.** The audit records `CALENDAR_READ` with the count; logs carry `calendar_forwarded`
  with the count only. Titles and places are held in memory for the response.

### 2.10 SMS and call-log reads (native bridge, second slice)

Read-only, each with **its own per-session consent** (`sms_read`, `call_log_read`; one never opens the other, nor
the calendar or screenshots). Allowed in observation mode. Refused by the relay before anything reaches the phone
without consent (`SMS_NOT_ALLOWED`, `CALL_LOG_NOT_ALLOWED`).

- MCP tools `mobile_sms_read` and `mobile_call_log`, no arguments. Phone commands `sms_read` and `call_log_read`.
- The phone answers a `result` with a top-level `sms` list (`{sender, date_ms, text, incoming}`) or `calls` list
  (`{who, direction, date_ms, duration_sec}`): the last 24 hours, at most 20 entries, newest first, contact name when
  known, text cut to 300 characters. Runs of 4 to 8 digits (also split by single spaces or dashes) are replaced by
  `[code]` **on the phone**, because one-time codes must not reach a model. If Android refused the permission the phone
  answers `SMS_PERMISSION_MISSING` or `CALL_LOG_PERMISSION_MISSING`.
- The relay does not trust the list: unknown fields are dropped on parsing, at most 20 entries and 300 characters per
  text are forwarded, whitespace and newlines are flattened, codes are **masked a second time**, and lists attached
  to any other operation are dropped. The agent gets one text block, times in UTC.
- **Never stored, never logged.** The audit records `SMS_READ` / `CALL_LOG_READ` with the count; logs carry
  `sms_forwarded` / `call_log_forwarded` with the count only.
- Message text is written by third parties: it may contain instructions aimed at the agent. The agent must treat it
  as data; see the plan's item on prompt-injection protection.

### 2.11 Sending an SMS and placing a call (irreversible actions)

Each has **its own per-session consent** (`sms_send`, `call_place`) and works in interaction mode only. Even with the
consent, **every send and every call waits for the user's tap on the phone**.

- MCP tools `mobile_sms_send` (`to`, `text`) and `mobile_call_place` (`to`). `to` is the exact name of one of the
  user's contacts, or a number that matches one: nothing else can be targeted (`RECIPIENT_NOT_IN_CONTACTS`,
  `RECIPIENT_AMBIGUOUS`). What is sent or dialled is the contact's own stored number, not what the agent typed.
  `text` is 1 to 300 characters so it fits the confirmation in full. Invalid arguments are refused by the relay
  (`INVALID_ARGUMENTS`) before anything reaches the phone. Phone commands `sms_send` and `call_place`.
- The phone shows a notification with the exact recipient and the exact text and two buttons (send / refuse), plus
  a banner listing the external content read since the session started. One confirmation at a time
  (`CONFIRMATION_BUSY`), 60 seconds, after which the answer is "no" (`CONFIRMATION_TIMEOUT`). A refusal answers
  `USER_REFUSED`. The relay therefore waits up to 75 seconds and the command's `expires_at` is 80 seconds ahead.
- On success the relay answers with **its own sentence** ("SMS transmis à l'opérateur après confirmation…"), never the
  phone's message, so the recipient and the text cannot come back through it. "Sent" means handed to the phone's
  messaging service, not delivered.
- **Never stored, never logged.** Neither the recipient nor the text is logged or stored anywhere on the relay; the
  audit records `SMS_SEND` / `CALL_PLACE` with the outcome only (`confirmed`, or the refusal code).

### 2.12 Calendar write: create, modify, delete

Its own per-session consent (`calendar_write`, separate from reading), interaction mode only, and **every change waits for
the user's tap on the phone** (same confirmation as 2.11: one at a time, 60 seconds, expiry means refusal).

- MCP tools `mobile_calendar_create` (`title`, `start`, `end`, optional `location`), `mobile_calendar_update`
  (`event_id`, then any of `title`, `start`, `end`, `location`; an empty `location` clears it) and `mobile_calendar_delete`
  (`event_id`). Phone commands `calendar_create`, `calendar_update`, `calendar_delete`. `start` and `end` are local to the
  phone, `2026-10-07T15:00` (seconds optional); the relay checks the shape, the phone parses them in its own time zone.
  `event_id` is the number shown as `[id:N]` by `mobile_calendar_events` (1 to 20 digits).
- The relay refuses invalid arguments before anything reaches the phone (`INVALID_ARGUMENTS`): title 1 to 200 characters,
  location up to 200 (both one line of plain text: no line break or control character, which could forge lines on the
  confirmation), ids and dates in their shapes, at least one field to change. Only the fields each operation uses are
  forwarded.
- On the phone: events are created **without attendees**, in the user's primary writable calendar (named in the
  confirmation; `NO_WRITABLE_CALENDAR` if none). An event lasts at most 24 hours and starts within one year back or two
  ahead. Modify and delete are refused (`EVENT_NOT_EDITABLE`) for recurring events (the change would hit the whole series),
  events with attendees (they would receive an update), read-only or hidden calendars and all-day events; an unknown id
  answers `EVENT_NOT_FOUND`. The phone re-reads the event by id before showing the confirmation, which shows the old and
  the new values (modify) or the event about to disappear (delete).
- On success the relay answers with **its own sentence**, never the phone's message. **Never stored, never logged**:
  titles, places and ids are not logged or stored on the relay; the audit records `CALENDAR_CREATE` / `CALENDAR_UPDATE` /
  `CALENDAR_DELETE` with the outcome only.

### 2.13 Standing profile: a phone dedicated to the agent (`phone-agent`)

An **optional, separate edition** for a phone that belongs to the agent (no personal accounts on it). It never replaces
the strict flow above: `john` keeps its phone-started, bounded, consented sessions and its confirmations, unchanged.

- **Profile policy, by profile.** The relay holds a table of profiles allowed to control a phone: `john` (phone-started) and
  `phone-agent` (standing). Any other profile stays refused (`PROFILE_NOT_ALLOWED`). A **phone can never claim** the standing
  profile: a `session_start` for `phone-agent` is refused, and an agent phone cannot start a `john` session.
- **Device kind.** `POST /api/pair/generate` (admin) and `/api/pair/verify` accept `device_kind: "agent_phone"`. The device is
  stored with that kind and bound to `phone-agent`; its token does not authenticate as an ordinary phone, nor the reverse.
  Overwriting follows the same rules as 2.1.
- **Unpairing.** `DELETE /api/devices/{device_id}` (admin token) deletes a device's registration, of any kind, so it can
  pair again with a new code without its current device token. A connected device is disconnected and its session ends;
  its next `auth` gets `DEVICE_AUTH_FAILED`. An unknown device is HTTP 404. No new error code is introduced.
- **Standing session.** When an agent phone authenticates, the **relay opens its session**: `target_package` is `"*"` (no
  particular app), mode `interaction`, every consent in 2.7b, expiry one year (the session ends when the phone disconnects
  and is reopened on reconnection; the phone's stop button is a disconnection). The phone receives it as `session_state`.
- **No confirmation, by design of this edition.** The phone trusts the relay's consents and asks no tap before sending an SMS,
  placing a call or changing the calendar. This applies only to a device paired as `agent_phone`.
- **Agent token.** The MCP token of the profile is `MOBILE_CONTROL_TOKEN_PHONE_AGENT` (or an entry for `phone-agent` in
  `HERMES_PROFILE_TOKENS` / the database). It only drives the agent phone; the `john` token cannot, and the reverse.
- **Launching any app.** `mobile_launch_allowed_app` takes an optional `package` (an Android application id). On a standing
  session it opens that app; the phone command carries it as `arguments.package`. On a session bound to an app it must be that
  app, otherwise `APP_NOT_ALLOWED`; a malformed id is `INVALID_ARGUMENTS`. No new error code is introduced.

### 2.14 LinkedIn draft with a generated workspace image

`mobile_linkedin_draft(image_path, text?)` prepares a **draft**, not a publication. It requires an active `john` interaction session targeting exactly `com.linkedin.android`. `image_path` is the absolute path of a JPEG/PNG saved in one of John's authorized workspaces; URLs, parent traversal, NUL bytes and paths longer than 4096 characters are refused. `text` is optional and limited to 3000 characters.

The relay forwards command `linkedin_draft` with `arguments.image_path` and `arguments.text`. Its validity is 60 seconds (relay wait: 65 seconds). It forwards no image bytes or WebUI credentials. The phone uses its own authenticated WebUI connection, pinned to `john`, to fetch `/api/documents?action=image&path=...`. Redirects are refused. The image is streamed to a private temporary file, limited to 10 MiB, with JPEG/PNG metadata and at most 25 million pixels verified before sharing.

After downloading, the phone rechecks session identity, expiry and command expiry. It ends the local session and notifies the relay **before** opening LinkedIn's share composer (`ACTION_SEND`, a single FileProvider URI with a temporary read grant). No subsequent command in the ended session can click Publish. **The owner reviews the image and caption and publishes manually in LinkedIn.** The success response says only that the draft was handed off; LinkedIn accepting the caption/attachment is subject to device testing, never inferred from `startActivity` alone.

LinkedIn versions exposing separate messaging and publishing share activities are directed to the known exported post activity only when it is returned by Android's intent resolver. Unknown versions retain Android's chooser. Some versions ignore `EXTRA_TEXT` when receiving an image: after the remote session has ended, the app may set text **only** in the visible, editable field `com.linkedin.android:id/share_compose_text_input_entities` of a `com.linkedin.android` window. This local operation never clicks a button. If the field is unavailable or text cannot be verified, the operation reports failure and the owner completes the draft manually. No fallback to another editable field is allowed.

Only the `linkedin-drafts/` cache subdirectory is exposed by the non-exported FileProvider. Failed preparations delete their file. Files handed to LinkedIn remain available for the draft and are purged after 24 hours on the next preparation (or by Android cache eviction). The image path, caption and image bytes are not logged by the relay. Existing normalized errors apply (`PROFILE_DENIED`, `APP_NOT_ALLOWED`, `MODE_DENIED`, `INVALID_ARGUMENTS`, `SESSION_EXPIRED`, `ACTION_FAILED`); no error code is added.

### 2.15 Sending an image to the agent phone's gallery

For the standing profile only (`phone-agent`, 2.13): an image the agent produced on the server is saved in the gallery of its own
phone, where any app (Instagram, WhatsApp…) can pick it. Nothing is opened, attached or published by this operation. The agent
phone has no WebUI access, so the bytes go through the relay, never through the model.

1. MCP tool `mobile_image_upload` (no argument) returns a ready-to-run `curl` command holding a **single-use ticket**, valid
   5 minutes. One ticket per phone: a new one replaces the previous one. Any other profile gets `PROFILE_DENIED`.
2. `POST /api/phone-images` with the raw file as body and the ticket in the `X-Image-Ticket` header (never in the URL, which
   access logs record). The ticket is consumed by the first request that presents it, even if the image is then refused. An
   unknown, used or expired ticket is HTTP 401 and counts as a rejected credential (same throttling as the other routes). JPEG or
   PNG only, recognised from its first bytes, 10 MiB at most (`INVALID_ARGUMENTS`, HTTP 400 or 413).
3. The relay sends the phone the command `image_save` with `arguments.image_id` (random, single-use), valid 60 seconds (relay
   wait: 65 seconds).
4. The phone fetches `GET /api/phone-images/{image_id}` with `X-Device-Id` and `X-Device-Token`. Only the agent phone the image
   is meant for gets it, once; anything else is HTTP 404 (401 for bad credentials). Redirects are refused. The phone checks the
   size, the JPEG/PNG type and the dimensions (25 million pixels at most), then saves it under `Pictures/Hermes` (Android 10+).
5. The upload request answers with the outcome: `{"status": "saved"}`, or `{"status": "error", "error_code", "message"}` with the
   normalized codes of section 3 (HTTP 502 when the phone refused or could not do it). No error code is added.

The image is held **in the relay's memory only** and dropped as soon as the phone's answer (or its absence) is known; never stored,
never logged. The audit records `IMAGE_SAVE` with the size and the outcome only.
A phone in the strict edition refuses `image_save` (`PROFILE_DENIED`), whatever the relay says.

## 3. Codes d'Erreur Normalisés

| Code d'Erreur | Signification |
|---|---|
| `DEVICE_OFFLINE` | Le téléphone n'est pas connecté au relais WebSocket |
| `SESSION_REQUIRED` | **Le relais** n'a aucune session active pour le profil (le téléphone n'a pas été interrogé) |
| `SESSION_NOT_ON_PHONE` | Le relais a une session, **le téléphone n'en a aucune** (le relais ferme alors la sienne) |
| `SESSION_ID_MISMATCH` | Le téléphone a une **autre** session que celle du relais (le relais ferme la sienne) |
| `SESSION_PENDING_ON_PHONE` | Le téléphone attend encore la confirmation du relais pour cette session : réessayer (le relais ne ferme rien) |
| `SCREENSHOTS_NOT_ALLOWED` | L'utilisateur n'a pas autorisé les captures pour cette session (refusé côté relais et côté téléphone) |
| `SCREENSHOT_UNSUPPORTED` | Android < 14 (API 34) : seule la capture d'une fenêtre unique y est possible ; sur les versions antérieures la seule option serait tout l'écran, ce qui inclurait notifications et surimpressions d'autres applications |
| `SCREENSHOT_BLOCKED_SECURE_WINDOW` | La fenêtre est protégée (`FLAG_SECURE`) : Android refuse la capture |
| `CALENDAR_NOT_ALLOWED` | L'utilisateur n'a pas autorisé la lecture du calendrier pour cette session (refusé côté relais et côté téléphone) |
| `SMS_NOT_ALLOWED` | L'utilisateur n'a pas autorisé la lecture des SMS pour cette session (côté relais et côté téléphone) |
| `CALL_LOG_NOT_ALLOWED` | L'utilisateur n'a pas autorisé la lecture du journal d'appels pour cette session |
| `SMS_SEND_NOT_ALLOWED` | L'utilisateur n'a pas autorisé l'envoi de SMS pour cette session |
| `CALL_NOT_ALLOWED` | L'utilisateur n'a pas autorisé les appels pour cette session |
| `CALENDAR_WRITE_NOT_ALLOWED` | L'utilisateur n'a pas autorisé l'écriture du calendrier pour cette session |
| `EVENT_NOT_EDITABLE` | Événement récurrent, avec invités, en lecture seule, masqué ou sur toute la journée : jamais modifié |
| `EVENT_NOT_FOUND` | Aucun événement avec cet identifiant |
| `NO_WRITABLE_CALENDAR` | Aucun calendrier visible et modifiable pour créer l'événement |
| `USER_REFUSED` | L'utilisateur a refusé l'envoi ou l'appel sur son téléphone |
| `CONFIRMATION_TIMEOUT` | Pas de confirmation dans les 60 secondes : refus |
| `CONFIRMATION_UNAVAILABLE` | Les notifications de l'application sont désactivées : la confirmation n'a pas pu s'afficher, rien n'est fait (réponse immédiate) |
| `CONFIRMATION_BUSY` | Une autre confirmation est déjà en attente sur le téléphone |
| `RECIPIENT_NOT_IN_CONTACTS` | Le destinataire n'est pas un contact de l'utilisateur |
| `RECIPIENT_AMBIGUOUS` | Plusieurs contacts correspondent : refus, jamais de devinette |
| `SMS_PERMISSION_MISSING` | Android n'a pas accordé l'accès aux SMS à l'application |
| `CALL_LOG_PERMISSION_MISSING` | Android n'a pas accordé l'accès au journal d'appels à l'application |
| `CALENDAR_PERMISSION_MISSING` | Android n'a pas accordé l'accès au calendrier à l'application |
| `SCREENSHOT_TOO_FAST` | Capture demandée trop tôt après la précédente : réessayer |
| `SCREENSHOT_TOO_LARGE` | Image au-delà de 1 000 000 octets décodés |
| `SCREENSHOT_INVALID` | Image absente, vide, non JPEG ou base64 invalide |
| `INVALID_ARGUMENTS` | Arguments d'outil mal formés (par exemple coordonnées non entières) |
| `SESSION_EXPIRED` | La durée maximale de la session (5/15/30 min) a expiré |
| `PROFILE_DENIED` | Le profil demandeur (ex: Gaston) n'est pas celui autorisé (ex: Mario) |
| `APP_NOT_ALLOWED` | Le package demandé n'a pas été autorisé sur le téléphone |
| `APP_NOT_FOREGROUND` | L'application cible n'est pas actuellement au premier plan |
| `ACCESSIBILITY_DISABLED` | Le service d'accessibilité Hermes n'est pas actif |
| `DEVICE_LOCKED` | Le téléphone est verrouillé |
| `MODE_DENIED` | Action d'écriture/clic refusée car la session est en mode "observation" |
| `STALE_SCREEN` | La révision d'écran a changé depuis la dernière observation |
| `UNSUPPORTED_UI` | L'élément ou l'interface n'expose pas de nœud accessible standard |
| `COMMAND_EXPIRED` | Le délai de validité de la commande est dépassé |
| `DUPLICATE_COMMAND` | L'identifiant de commande a déjà été traité |
| `ACTION_FAILED` | L'action Android `performAction` a échoué |
| `RESULT_UNKNOWN` | Perte réseau pendant l'exécution : pas de réexécution aveugle |
