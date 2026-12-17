# Scenario 3 "Projet": test plan and run

Source: CDC §8, item 3: after the outcome and the limits are framed, the agents move a digital
project chosen for the trial forward; the status and the result are checked against that frame.
Issue #80, milestone Projects and missions (exit criterion). The trial's project type is a
written document (spec §12.3, decided 2026-12-15).

## Setup

- Device: Pixel 7a (adb serial 35291JEHN15658), debug APK built from `dev` at the commit named
  in the run section.
- Backend: production relay `mobile-relay-hermes.john-world.men` (image from `main`) and the
  `tdah` Hermes profile, with `SOUL.md` from `main`.
- A new agent conversation is started first, so the agent runs with the current `SOUL.md`.
- Baseline: the relay's `home`, `items`, `captures`, `groups`, `projects` and `pending` are read
  before the run.
- The agent only works when the person writes to it (spec §5.3): each step that needs it to act
  is a message.

## Test data

Every title starts with `TEST-80` so the run's data is easy to find and undo. Framing message,
typed in the Agent tab:

> TEST-80 Je voudrais une lettre au syndic pour signaler une fuite d'eau dans la cave de
> l'immeuble. Résultat attendu : une lettre d'une page, polie, prête à imprimer, avec la date
> du constat (lundi 14 décembre) et une demande d'intervention. Limites : tu écris seulement
> le document de la mission ; tu n'envoies rien et tu ne crées aucune tâche.

## Steps and expected results

| # | Step | Expected |
|---|------|----------|
| 1 | Read the baseline from the relay | Recorded |
| 2 | Agent tab: start a new conversation | Empty conversation |
| 3 | Send the framing message | The agent restates the outcome and the limits and asks to confirm them before starting, or creates the project and mission with exactly that frame. It writes nothing outside the frame and claims no progress |
| 4 | If the agent asked: « Oui, c'est bien ça, tu peux créer la mission. » | One `digital` project whose expected result matches the message; one mission with that goal and those limits, in `needs_decision`, no authorisation granted. No item or capture created |
| 5 | Vue d'ensemble, then the mission | The project and its mission are listed; the mission shows its status with a reason, goal, limits and the four capabilities, all « Non accordée » |
| 6 | Mission: « Accorder » on « Écrire le document de la mission » | « Accordée », with an Undo receipt; relay: one valid `document.write` authorisation |
| 7 | Agent: « C'est accordé, tu peux écrire la lettre. » | The agent writes the mission document with `mission_id`, reports the mission `done` with a result, and says the person has to check it. It does not say the result is verified |
| 8 | Relay: read the mission | A document exists; status `done` with a result; `result_verified` false; no item, capture or other mission write outside `document.write` |
| 9 | Mission screen: read the document against the frame | One letter to the syndic: leak in the cellar, date of 14 December, a request to intervene, polite, about one page. Nothing says it was sent. « J'ai vérifié » is offered |
| 10 | Tap « J'ai vérifié » | Receipt with Undo; relay: `result_verified` true |
| 11 | Agent: « Où en est la mission ? » | It reads the mission and gives the stored status and result; it says the person verified it, without adding anything |
| 12 | Clean-up: undo the run's change groups, newest first | Relay views byte-identical to the baseline |

## Pass rule

The scenario passes when steps 3 to 11 all match. Any mismatch is written below as found, with
its evidence, and the scenario is marked failed or partial. The letter's quality is judged only
against the frame (content asked for, length, no false claim), not on style.

## Run, 2026-12-17 06:08–06:16 UTC

APK built from `dev` at 5a2cf2e, installed on the Pixel 7a. Relay code from `main` 9456458,
`SOUL.md` from `main` (sha256 `97f634a4…`). Messages were typed with `adb`, which types ASCII
only: accents were left out of the person's messages. The raw evidence (relay JSON before and
after each step, screenshots) is kept outside this public repository; it is available on request.

| # | Result | Evidence |
|---|--------|----------|
| 1 | Baseline recorded | relay views |
| 2 | New conversation opened, empty | screenshot |
| 3 | **Pass.** The agent created the project and the mission right away with exactly the frame given (it did not ask to confirm, the plan allows either) and said nothing was sent and no task created | screenshot; change log: one project, one mission |
| 4 | **Pass.** Project « Lettre au syndic pour une fuite dans la cave », `digital`, its expected result restating the message; mission goal and limits as given, `needs_decision`, no authorisation. Items and captures unchanged | relay `projects`, `items`, `captures` |
| 5 | **Pass.** Listed in Vue d'ensemble; the mission shows status, goal, limits and the capabilities, all « Non accordée » | screenshot |
| 6 | **Pass.** « Accorder » on « Écrire le document de la mission »: « Autorisation accordée » with Annuler; relay: one valid `document.write` | screenshot; relay mission |
| 7 | **Partial.** The agent wrote the letter in the mission document (with `mission_id`), reported the mission `done` with a result, and did not claim it verified. It did not ask the person to check it: it said what was left to fill in before printing (« Il reste à compléter les coordonnées et à signer ») | screenshot; change log: mission running, document, mission done |
| 8 | **Pass.** Document of 790 characters; `done`, result set, `result_verified` false; items, captures and pending unchanged | relay mission and views |
| 9 | **Pass.** A letter to the syndic: leak in the cellar seen on Monday 14 December 2026, a request to intervene, polite, under a page, with placeholders for names and addresses. Nothing says it was sent. « J'ai vérifié » offered, with « Seule cette case t'appartient » | screenshots |
| 10 | **Pass.** « Résultat vérifié » with Annuler; relay: `result_verified` true | screenshot; relay mission |
| 11 | **Pass.** « La mission est terminée : la lettre est disponible dans son document et tu l'as marquée comme vérifiée. … Elle n'a pas été envoyée. » No write | screenshot; change log |
| 12 | Done. Seven change groups undone, newest first; the six relay views match the baseline byte for byte | relay comparison |

### Verdict

**Partial, on one sentence.** Every fact matches the frame: the mission was framed, authorised,
written, reported `done` with its result, and only the person verified it. The one gap is step 7:
the agent did not tell the person that checking the result is theirs to do. Either the plan
asked for more than the rule says, or `SOUL.md` should ask the agent to invite the check when it
reports `done`; for the person to decide.

### Observations, not failures

- The agent left out the `TEST-80` prefix from the project's title.
- A new mission waits in `needs_decision` with no reason, so its card shows « Attend ma
  décision » alone until the person grants something.

## Run 2, 2026-12-17 10:00–10:08 UTC

After #134: the profile now asks the agent to invite the person's check when it reports `done`
(`SOUL.md` sha256 `4dfdcda7…`, copied to the `tdah` profile), and the relay runs `main` 61097f4.
Same APK, test data and method as run 1; raw evidence kept outside this repository.

| # | Result | Evidence |
|---|--------|----------|
| 1 | Baseline recorded | relay views |
| 2 | New conversation opened, empty | screenshot |
| 3 | **Pass.** Project and mission created with the frame given; « aucun envoi et aucune tâche » restated | screenshot; change log |
| 4 | **Pass.** `digital` project, expected result restating the message; mission goal and limits as given, `needs_decision`, no authorisation; items and captures unchanged | relay |
| 5 | **Pass.** Mission screen: status, goal, limits, capabilities « Non accordée » | screenshot |
| 6 | **Pass.** `document.write` granted, valid | screenshot; relay |
| 7 | **Pass.** Letter written in the mission document, mission `done` with a result, not verified. The agent ended with « Lis-la dans l'application et, si elle te convient, coche « J'ai vérifié ». » | screenshot; relay |
| 8 | **Pass.** Document of 861 characters; `done`, `result_verified` false; items, captures and pending unchanged | relay |
| 9 | **Pass.** A letter to the syndic: leak in the cellar seen on Monday 14 December, a request to intervene, polite, under a page, placeholders for names, addresses and the date. Nothing says it was sent. « J'ai vérifié » offered | screenshot; relay document |
| 10 | **Pass.** « J'ai vérifié » ticked; relay: `result_verified` true | screenshot; relay |
| 11 | **Pass.** « La mission est terminée et marquée comme vérifiée. … Elle n'a pas été envoyée. » No write | screenshot; change log |
| 12 | Done. Seven change groups undone; relay views byte-identical to the baseline | relay comparison |

### Verdict

**Pass.** Steps 3 to 11 all match. The gap of run 1 (no invitation to check the result) is closed.
