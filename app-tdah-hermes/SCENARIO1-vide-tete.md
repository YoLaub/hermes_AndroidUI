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

## Run, 2026-12-14 14:51–14:57 UTC

APK built from `dev` at d617e78, installed on the Pixel 7a. Relay image from `main` at
90d18e5 (container created 07:23 UTC), `SOUL.md` from `main`. The raw evidence (relay JSON
before and after each step, 7 screenshots) is kept outside this public repository, because
it holds the tester's real items; it is available on request.

| # | Result | Evidence |
|---|--------|----------|
| 1 | Baseline: 3 open items (task A with « avant jeudi », task B with « début de semaine prochaine », both uncertain; one idea), 2 captures | relay `items`, `captures`, `home` |
| 2 | New conversation opened, empty | screenshot |
| 3 | **Pass.** The app stayed on Now; one receipt: « Dépôt trié · 3 éléments créés : Rendre le dossier de la CAF, Racheter du café, Un tableau pour les courses de la semaine », with Annuler | screenshot; agent log: a single `tdah_add_capture_with_items` call |
| 4 | **Pass.** One capture (`processed`), three items linked to it: « Rendre le dossier de la CAF » task, `due_uncertain`, `due_hint` « avant vendredi », no `due_at`; « Racheter du café » task, no date; « Un tableau pour les courses de la semaine » idea. No date invented | relay `items`, `captures` |
| 5 | **Pass.** Vue d'ensemble: the two tasks under À faire, the CAF one showing « Date incertaine · « avant vendredi » »; the idea under Idées | screenshot |
| 6 | **Partial.** Now shows a next action with a reason, but it is stale: a baseline task (task B), with a reason that called it the only open task, chosen on 2026-12-13 18:47 UTC. With four open tasks the reason is now false. The agent did not reconsider the next action after the drop | screenshot; relay `home` |
| 7 | **Pass.** « Trie mes éléments et dis-moi ce que tu proposes. »: the agent read the items and the next action, proposed an order (task B, task A, CAF, café) and set the two ideas apart, and changed nothing, so no receipt was due | screenshot; agent log: `tdah_list_items`, `tdah_get_next_action` only |
| 8 | **Pass.** Every baseline item (still open) and capture is there, plus the run's capture and items; the change log holds one group for the run, undoable | relay before/after comparison |
| 9 | Done. The run's change group was undone; items and captures match the baseline | relay comparison |

### Verdict

**Partial.** Steps 3, 4, 5, 7 and 8 pass. Step 6 fails on its reason: a next action is
always shown, but its reason is not kept true when new items arrive. The triage answer in
step 7 also kept the old next action and gave a new reason in the chat (« son échéance
approche ») without updating the stored one, so Now kept showing the false sentence.

This is the gap issue #56 (T-03, next-action rules) is about: when the agent must
reconsider the next action, and what makes a reason valid. The scenario is to be run again
once #56 is decided and built.

### Observations, not failures

- « avant vendredi » was stored as an uncertain date rather than Friday 18 December. It
  follows the « never invent a date » rule; whether a weekday this week counts as clear is
  for #56 or the `SOUL.md` date rule to settle.
- The receipt toast covers the second row of gestures while it shows; the screen scrolls,
  and it goes away after Annuler.

## Run 2, 2026-12-14 21:00–21:05 UTC

APK built from `dev` at faaa2da (after #99, the next-action rules of #56), installed on the
Pixel 7a. Relay image unchanged (`main` 90d18e5). `SOUL.md` from #99 deployed to the `tdah`
profile (sha256 `317e9ac5…`). Same baseline and test data as run 1. Raw evidence kept outside
this repository, as for run 1.

| # | Result | Evidence |
|---|--------|----------|
| 1 | Baseline: 3 open items, 2 captures, identical to run 1's | relay `items`, `captures`, `home` |
| 2 | New conversation opened, empty | screenshot |
| 3 | **Pass.** The app stayed on Now; one receipt: « Dépôt trié · 3 éléments créés : … », with Annuler | screenshot; change log: one group (1 capture, 3 items) |
| 4 | **Pass.** One capture (`processed`), three linked items: « Rendre le dossier de la CAF » task, `due_at` 2026-12-18, `due_hint` « avant vendredi », not uncertain; « Racheter du café » task, no date; « Un tableau pour les courses de la semaine » idea. No date invented | relay `items`, `captures` |
| 5 | **Pass.** Vue d'ensemble: CAF under Échéances proches (« Vendredi 18 ») and under À faire; café under À faire; the idea under Idées | 2 screenshots |
| 6 | **Pass.** Right after the drop, Now shows « Rendre le dossier de la CAF », reason « Le dossier CAF a une échéance indiquée : avant vendredi. », set by the agent 8 s after the drop in its own undoable change group. The reason is true | screenshot; relay `home`, change log |
| 7 | **Pass.** « Trie mes éléments et dis-moi ce que tu proposes. »: the agent proposed an order (task A, CAF, task B, café), set the two ideas apart, and made two changes, each with a receipt and Annuler in the chat: baseline task A's « avant jeudi » became `due_at` 2026-12-17 (words kept in `due_hint`), and the next action became task A, with the reason that it has the nearest precise deadline. Now showed that stored reason | screenshots; relay change log |
| 8 | **Pass.** Every baseline item and capture is there; the only change to a baseline item is task A's date above; the change log holds four groups for the run, all undoable | relay before/after comparison |
| 9 | Done. The four groups were undone, newest first; items, captures and home match the baseline byte for byte | relay comparison |

### Verdict

**Pass.** Steps 3 to 8 all match. The gap of run 1 (a stale next-action reason) is closed: the
agent reconsiders the next action after a turn that changes items, and the stored reason
matches what Now shows.

### Observations, not failures

- In step 7 the request said « dis-moi ce que tu proposes », and the agent applied two
  changes rather than only proposing them. Both follow the `SOUL.md` rules (weekday = firm
  date; review the next action after changes) and both are undoable, but whether a triage
  request should change data without asking first is a product choice worth settling.
- The receipt toast stays on Vue d'ensemble after switching tabs from Now, as designed (D3).
