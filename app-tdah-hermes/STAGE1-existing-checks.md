# TDAH stage 1: checks of the existing (CDC §7 step 1)

Started 2026-12-13. Each line says what was actually run or read. "Not verified" means not verified, not "absent".

## 1. Voice capture: is audio kept?

- **Read (code)**: `android-app/app/.../core/audio/SpeechRecognitionManager.kt` (module `:app`, not `:hermes-core`) starts a `MediaRecorder` alongside the `SpeechRecognizer` and writes `filesDir/audio_notes/note_<time>.m4a`. `stopListening()` keeps the file; only `cancelListening()` deletes it. The Notes feature uses `audioFilePath` for playback (`NotesRepository`, `NoteCard`). So **the audio is kept by design**.
- **Read (code)**: recognition uses `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE`, a preference only: the system recognizer may process audio off the device.
- **Consequence for TDAH**: do not reuse this manager. Use `SpeechRecognizer.createOnDeviceSpeechRecognizer` (API 31+) without any recorder, so "transcribed on your phone, audio not kept" (mock-ups: Capture, My data) is true. Below API 31 or when no on-device model is installed: Open (refuse dictation and say so, or allow typed capture only).
- **Not verified**: behaviour on a device (on-device model availability on Yoann's phone, no file left in app storage).

## 2. Calendar writing

- **Run**: `./gradlew :app:testFullDebugUnitTest --tests '*Calendar*'`: `CalendarPureTest` 7/7, `CalendarWritePureTest` 18/18, `CalendarViewModelTest` 8/8 pass (rules: dates, refusal of recurring, attendee and all-day events).
- **Read (code)**: `CalendarWriter` runs only after the user's tap on the confirmation; it needs `READ_CALENDAR` and `WRITE_CALENDAR`; it writes to the primary writable calendar.
- **Not verified**: a real write on a device (no phone or emulator available on 2026-12-13). Device test to run: from the Hermes app (`john`), ask for an event, confirm on the phone, check it in the calendar app, then undo / delete it.

## 3. Switching off a profile's other tools

- **Read (Hermes docs)**: `agent.disabled_toolsets` in the profile's `config.yaml` removes the listed toolsets from the CLI and every gateway platform, and applies after `platform_toolsets`; MCP servers come only from the profile's `mcp_servers`. The `architecte` profile already restricts its tools this way (`hermes-profiles/architecte/README.md`).
- **Not verified**: on the real server. Test to run: create profile `tdah` with only `clarify` enabled, every other toolset in `agent.disabled_toolsets`, `mcp_servers: {}` for now; then ask it, through the WebUI, to run a shell command, write a file, search the web and create a scheduled task; each must fail for lack of the tool, and its tool list must show only `clarify`.
- Requires Yoann's approval: it changes the production VPS.
