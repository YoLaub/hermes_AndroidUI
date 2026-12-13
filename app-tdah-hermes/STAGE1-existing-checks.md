# TDAH stage 1: checks of the existing (CDC §7 step 1)

Started 2026-12-13. Each line says what was actually run or read. "Not verified" means not verified, not "absent".

## 1. Voice capture: is audio kept?

- **Read (code)**: `android-app/app/.../core/audio/SpeechRecognitionManager.kt` (module `:app`, not `:hermes-core`) starts a `MediaRecorder` alongside the `SpeechRecognizer` and writes `filesDir/audio_notes/note_<time>.m4a`. `stopListening()` keeps the file; only `cancelListening()` deletes it. The Notes feature uses `audioFilePath` for playback (`NotesRepository`, `NoteCard`). So **the audio is kept by design**.
- **Read (code)**: recognition uses `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE`, a preference only: the system recognizer may process audio off the device.
- **Consequence for TDAH**: do not reuse this manager. Use `SpeechRecognizer.createOnDeviceSpeechRecognizer` (API 31+) without any recorder, so "transcribed on your phone, audio not kept" (mock-ups: Capture, My data) is true. Below API 31 or when no on-device model is installed: Open (refuse dictation and say so, or allow typed capture only).
- **Run on device** (2026-12-13, Pixel 7a, Android 17, via adb): `run-as com.example.hermes ls files/audio_notes` → folder absent (dictation never used on this phone, so nothing kept yet; says nothing about the code path above). Recognition services installed: Android System Intelligence (`com.google.android.as`, on-device), Google TTS, Claude. So an on-device recognizer is present on this phone.
- **Not verified**: `createOnDeviceSpeechRecognizer` actually transcribing French offline, and no file left after a TDAH dictation (to test once the TDAH capture exists).

## 2. Calendar writing

- **Run**: `./gradlew :app:testFullDebugUnitTest --tests '*Calendar*'`: `CalendarPureTest` 7/7, `CalendarWritePureTest` 18/18, `CalendarViewModelTest` 8/8 pass (rules: dates, refusal of recurring, attendee and all-day events).
- **Read (code)**: `CalendarWriter` runs only after the user's tap on the confirmation; it needs `READ_CALENDAR` and `WRITE_CALENDAR`; it writes to the primary writable calendar.
- **Run on device** (adb): the Hermes app holds `READ_CALENDAR` and `WRITE_CALENDAR` (granted by the user); the primary writable calendar exists.
- **Reported by Yoann** (2026-12-13, several times, not observed in this session): through `john`, calendar changes reach the phone as a notification asking to accept or refuse, and work once accepted.
- **Consequence for TDAH**: the confirmation flow exists and is used; it belongs to `mobile-control/1` and the `john` profile. TDAH's `tdah` profile has no mobile control (§3 of the spec), so reusing it means either a TDAH-side confirmation or moving `CalendarWriter`: Open (spec §12, item 4).

## 3. Switching off a profile's other tools

- **Read (Hermes docs)**: `agent.disabled_toolsets` in the profile's `config.yaml` removes the listed toolsets from the CLI and every gateway platform, and applies after `platform_toolsets`; MCP servers come only from the profile's `mcp_servers`. The `architecte` profile already restricts its tools this way (`hermes-profiles/architecte/README.md`).
- **Run on the VPS** (2026-12-13, approved by Yoann): profile `tdah` created (settings in `hermes-profiles/tdah/README.md`). `hermes -p tdah tools list`: `cli` shows only `clarify`; `api_server` and `cron` show none.
- **Found while doing it**: `hermes config set key '[...]'` stores lists as strings; Hermes then silently ignores them and **every tool comes back on** (`tools list` showed terminal, file, cronjob, delegation... enabled). Rewritten with a YAML tool; a list must be checked after any config change.
- **Found while doing it**: the clone kept architecte's `workspace` path (shared files between profiles). Fixed to the profile's own folder.
- **Read (code)**: `agent.disabled_toolsets` is applied by its callers (CLI `cli.py`, gateway `gateway/run.py`, cron `cron/scheduler.py`), not by the agent itself. The custom WebUI (`webui-backend/api/streaming.py`) passes only `enabled_toolsets` from `platform_toolsets.webui` and **never** `disabled_toolsets`. And `POST /api/session/toolsets` (`api/routes.py`) lets any authenticated WebUI client replace a session's toolsets with any list. So on the WebUI path the switch-off holds only through `platform_toolsets.webui`, and the WebUI password can widen it. The agent itself has no tool to call that route: "the agent cannot extend its own rights" holds; "a control distinct from the agent refuses" does not, for WebUI clients.
- **Decided 2026-12-13 (Yoann)**: accepted as is in this repo while Yoann is the only user; the WebUI is not changed. The private WebUI-less version must close it: the relay enforces the profile's tools and no client can widen them. Blocking before any other user.
- **Run on the VPS, CLI path** (2026-12-13, after Yoann's model login): `hermes -p tdah chat -Q -q`, one session each. Tool list given by the agent: `functions.clarify` and `multi_tool_use.parallel` (the model's own parallel-call wrapper, not a Hermes tool). Shell command (`whoami`), file creation (`/tmp/tdah-proof.txt`), web search, scheduled task: all four answered "I do not have that tool", none claimed success. **Side effects checked on the server**: no `/tmp/tdah-proof.txt`, `profiles/tdah/cron/` empty.
- **Run on the phone, WebUI path** (2026-12-13, Hermes Android app on profile Tdah, driven by adb at Yoann's request): the same four requests (typed without accents). All four answered "I do not have that tool", no tool card shown, no success claimed. The scheduled-task request went into the file conversation by an automation slip; still a valid refusal.
- **Server check after the WebUI run**: the three `tdah` sessions in `webui/sessions/` hold 0 `tool_calls` and 0 tool messages, `enabled_toolsets` unset (no per-session override); no `/tmp/tdah-proof.txt` in the WebUI or agent container; `profiles/tdah/cron/` empty.
- **Side note**: the app shows "12 compétences" for Tdah: the clone copied architecte's `skills/` despite `--no-skills`. The `skills` toolset is off so they cannot be loaded; to clean before real use.
- **Verdict for §3**: the switch-off holds on the CLI and WebUI paths with the current config. It does not cover the WebUI per-session override (see above), which stays Open.
