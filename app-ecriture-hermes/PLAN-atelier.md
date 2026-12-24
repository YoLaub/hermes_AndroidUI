# Atelier: build plan of phase 2 (one story from end to end)

Branch `feat/atelier`, from `dev`. Each step is test first, committed alone, suites green. Spec: `SPEC-ecriture-hermes.md`.

## Relay (`mobile-relay/story/`)

| Step | Delivers | Proof |
|---|---|---|
| R1 | `stories.db`: stories, drops, entries, plan, proposals, turns, undo | store tests |
| R2 | what the agent gets and what is kept of its answer: one notebook, origin check | tests on every request built, real answers of phase 0 |
| R3 | a turn runs in the background: saved first, one retry, honest failure, no duplicate on resend | tests with a fake gateway shaped on an observed answer |
| R4 | `/api/story/*` behind its own token | route tests, the token opens nothing else |

## App (`android-app/story/`, package `com.example.hermes.atelier`)

| Step | Delivers |
|---|---|
| A1 | module, theme from the mock-ups, connection |
| A2 | drop an idea, inbox, filing, drops kept while offline |
| A3 | stories, notebook, undo |
| A4 | discussion: note, proposals one by one, question alone, waiting, failure |
| A5 | format choice, plans for short story and film, scene editing and reordering |
| A6 | dictation, keyboard, enlarged fonts, TalkBack, dark theme, on the phone |

## Going live (each needs the owner's go)

- `ecrivain`: no tool on the API path, memory cut for the app, its gateway reachable from the relay only.
- Backup of `stories.db`, then relay deployment and app token.
- Scenarios 1, 2, 3 and 5 of the spec on the phone, packaged APK.

Not in phase 2: novel, series, game, exports, reminders.
