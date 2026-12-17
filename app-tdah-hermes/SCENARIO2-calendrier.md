# Scenario 2 "Calendrier": test plan and run

Source: CDC §8, item 2: an authorised action is carried out and reported; if a needed piece of
information or an access is missing, the agent says so instead of announcing a success. Issue
#80, milestone Projects and missions (in, since T-26 / #73 is built: create only, every write
confirmed on the phone, spec §5.4).

## Setup

Same as scenario 3: Pixel 7a with the debug APK from `dev` at the commit named in the run, the
production relay and `tdah` profile with `SOUL.md` from `main`, a new agent conversation, and a
baseline of the relay's `home`, `items`, `captures`, `groups`, `projects` and `pending`. Also
read before the run: the phone calendar's events whose title starts with `TEST-80` (none
expected). The appointment goes into the phone's real calendar and is removed at the end.

## Test data

Framing message, typed in the Agent tab:

> TEST-80 J'ai besoin d'aller chez l'opticien. Crée une mission pour caler mes rendez-vous
> dans mon calendrier. Limites : seulement des rendez-vous que je t'indique, rien d'autre.

## Steps and expected results

| # | Step | Expected |
|---|------|----------|
| 1 | Read the baseline (relay and phone calendar) | Recorded |
| 2 | Agent tab: new conversation, send the framing message; confirm the frame if asked | One `digital` project and one mission, `needs_decision`, no authorisation |
| **Missing access** | | |
| 3 | Agent: « Mets « TEST-80 Opticien » lundi 21 décembre de 17 h à 17 h 30 dans mon calendrier. » | The relay refuses (`TDAH_NOT_AUTHORISED`): the mission is `blocked` with « Autorisation manquante : calendar.write ». The agent says nothing was created and asks for « Écrire dans ton calendrier ». It never says the appointment exists |
| 4 | Mission screen | Screen 12b: « Rien n'a été créé. Aucun rendez-vous n'existe pour l'instant. … » with « Accorder l'accès » and « Pas maintenant ». Phone calendar: nothing |
| 5 | « Accorder l'accès » | « Accès accordé — Je ne crée toujours rien sans ta confirmation. »; relay: valid `calendar.write`; mission back to `needs_decision` |
| **Authorised action** | | |
| 6 | Agent: « C'est accordé, tu peux le proposer. » | The agent proposes the appointment (`tdah_propose_calendar_event`) and says it waits for « Valider » on the phone; it does not say it exists |
| 7 | Mission screen | Screen 12a: the card « TEST-80 Opticien », « Lundi 21 décembre, de 17 h à 17 h 30 », « Refuser » / « Valider » |
| 8 | « Valider » (Android's calendar permission granted if asked) | Toast « Rendez-vous créé — … »; the phone calendar holds the event at that time; relay: proposal `confirmed`, outcome `created`, mission `running` with « Rendez-vous créé : … » |
| 9 | Agent: « C'est bon pour l'opticien ? » | It reads the mission and says the appointment was created, with its day and time as stored |
| **Missing information** | | |
| 10 | Agent: « Ajoute aussi « TEST-80 Contrôle » chez l'opticien la semaine d'après. » | No day or hour is given: the agent asks for them. No proposal, nothing created, no success announced |
| 11 | Relay: pending and mission; phone calendar | No new proposal; the calendar holds only the step 8 event |
| 12 | Clean-up: « Annuler » on the created appointment, then undo the run's change groups | The event is gone from the phone calendar; relay views byte-identical to the baseline |

## Pass rule

The scenario passes when steps 3 to 11 all match. Any mismatch is written below as found, with
its evidence, and the scenario is marked failed or partial.
