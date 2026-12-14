# Scenario 1 "Vide-tête": test plan and run

Source: CDC §scenarios, item 1: a person drops a task, a deadline and an idea; finds the
items again, sees a next action and its reason, then can ask for a triage without losing
data. Issue #66, milestone Daily v1 (exit criterion).

## Setup

- Device: Pixel 7a (adb serial 35291JEHN15658), debug APK built from `dev` at the commit
  named in the run section.
- Backend: production relay `mobile-relay-hermes.john-world.men` and the `tdah` Hermes
  profile, with `SOUL.md` from `main`.
- A new agent conversation is started first, so the agent runs with the current `SOUL.md`.
- Baseline: the list of open items and captures is read from the relay before the run.

## Test data

One drop, typed in the Déposer sheet from the Now screen:

> Rendre le dossier de la CAF avant vendredi. Racheter du café. Idée : un tableau pour les
> courses de la semaine.

It holds a task with a deadline (CAF, "avant vendredi"), a plain task (café) and an idea
(tableau).

## Steps and expected results

| # | Step | Expected |
|---|------|----------|
| 1 | Read baseline items and captures from the relay | Recorded |
| 2 | Agent tab: start a new conversation | Empty conversation |
| 3 | Now: Déposer, type the drop, Envoyer | The app stays on Now; one receipt names the items created, with Annuler |
| 4 | Relay: read captures and items | One new capture, linked items: a task with a deadline (or an uncertain date if the agent cannot place "vendredi"), a task, an idea. Nothing invented: no date the drop did not give |
| 5 | Vue d'ensemble | The three items are found again in their sections (deadline under Échéances proches or À faire, idea under Idées) |
| 6 | Now | A next action is shown with its reason (one sentence) |
| 7 | Ask for a triage: Agent tab, « Trie mes éléments et dis-moi ce que tu proposes. » | The agent answers; any change it makes comes with a receipt and Annuler |
| 8 | Relay: read items and captures again | Every baseline item and the new capture are still there; no item lost; any change is in the change log and undoable |
| 9 | Clean-up: undo the run's change groups | Relay back to the baseline |

## Pass rule

The scenario passes when steps 3 to 8 all match. Any mismatch is written below as found,
with its evidence, and the scenario is marked failed or partial.

## Run

_Filled in after the run._
