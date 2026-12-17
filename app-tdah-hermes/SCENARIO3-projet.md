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
