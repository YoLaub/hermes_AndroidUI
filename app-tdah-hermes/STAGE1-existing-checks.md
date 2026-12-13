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
- **Not verified**: on the real server. Test to run: create profile `tdah` with only `clarify` enabled, every other toolset in `agent.disabled_toolsets`, `mcp_servers: {}` for now; then ask it, through the WebUI, to run a shell command, write a file, search the web and create a scheduled task; each must fail for lack of the tool, and its tool list must show only `clarify`.
- Requires Yoann's approval: it changes the production VPS.
