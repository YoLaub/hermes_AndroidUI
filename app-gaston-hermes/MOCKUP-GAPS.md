# Mock-ups against the spec and the relay

Compared on 2026-12-24: `design/Gaston-refonte-export/` (41 screens, each in light and dark; texts read from the light
sources) against `SPEC-gaston-hermes.md` and the code of `mobile-relay/gaston/`. The app module does not exist yet, so
the "is it called by the client" level does not apply. Nothing here was run: it is a reading of the code.

`[x]` the relay already serves everything the screen shows. `[ ]` something is missing, see the gap number.

**Closed on 2026-12-24**: the relay now serves G1 to G7 and G9 to G12, and G8 is done by the app (SPEC §5-9). The list below
is kept as the state that was found.

## Screens

- [x] `connexion-vide`, `connexion-verif`, `connexion-refuse`, `connexion-reseau`: `GET /today` checks the token
- [ ] `aujourdhui`, `aujourdhui-trois`: G1 (picture), G2 (tasks), G3 (Gaston proposing on his own)
- [x] `aujourdhui-vide`
- [ ] `repas`: G11 (previous week)
- [x] `repas-vide`, `repas-echec`, `repas-revue`, `repas-valide`, `repas-feuille`
- [ ] `repas-planif`: G12 (only the parent who asked sees it)
- [x] `recettes`, `recettes-vide`, `recette-ajout` (the draft stays on the phone, as today)
- [ ] `fiche`: G1; portions are recalculated by the app
- [x] `cuisine-prepa`, `cuisine-ecoute`, `cuisine-fin`
- [x] `cuisine-etape`: G8 solved in the app (the ingredients are found in the text of the step)
- [ ] `courses`, `courses-fini`: G5 (aisle, quantity, suggestions)
- [x] `courses-vide`, `ajout-feuille`, `liste-gaston`
- [ ] `courses-cloturee`: G4
- [x] `maison`, `maison-vide` (display; editing has no mock-up, see below)
- [x] `ticket-lecture`, `ticket-illisible`
- [ ] `ticket-verif`: G6, G7
- [ ] `conversation`: G9 (understood criteria)
- [x] `dictee`
- [x] `hl-aujourdhui`
- [ ] `hl-courses`: G10
- [x] `widget`, `notification`, `reglages`, `composants`

## Gaps

| # | The mock-up shows | The relay today |
|---|---|---|
| G1 | an SVG picture of the dish, drawn by Gaston when a recipe is created | no picture field anywhere |
| G2 | "Sortir le poulet du congélateur", "Prendre le pain avant 18 h" | `tasks` and `alerts` exist in `TodayView` but nothing fills them |
| G3 | "Ajouter 3 articles aux courses" without anyone asking | Gaston only answers a parent's request |
| G4 | closing: checked items leave and are now at home; "Annuler" | `complete` closes the whole list, unchecked items included; no stock write; no undo |
| G5 | items grouped by aisle, with a quantity, and suggestions while typing | a direct add stores a label only; `category` is free text or null; no suggestion route |
| G6 | ticking the receipt lines to keep: "Ajouter 3 articles" | confirming applies every line |
| G7 | "Lu : « CR FR EP 20 »" and only doubtful lines flagged | the prompt forbids raw receipt text, and Gaston is not asked how sure he is |
| G8 | the ingredients of each cooking step | `step_details` (sheet v2) is readable but no prompt asks for it |
| G9 | "Compris, c'est noté": Dîner, Vendredi 25, Sans four, 4 portions | the reply is a sentence, with no list of criteria |
| G10 | shortage and check queued offline, applied at once | a stock report goes through Gaston and waits for approval; `POST /inventory` takes no idempotency key |
| G11 | "Semaine précédente" from the current week | plans of past weeks are dropped from `/today` |
| G12 | "Gaston prépare votre semaine" | a job is readable by id, by its author only |

Also found: a receipt puts everything in the location `maison`. An item is unique per name and location, so milk that
is low in the fridge stays low there and appears a second time under "Maison".

## No mock-up

Adding, editing or deleting a stock item; reporting a shortage; writing a recipe by hand, editing or deleting one;
picking a recipe for a slot; choosing the slot to move a meal to; stock statuses "à utiliser bientôt" and "estimé".
