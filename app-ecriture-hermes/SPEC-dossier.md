# Atelier: the production file (v0, Proposal)

Follows `SPEC-ecriture-hermes.md` §3.8 to §3.10. Asked for by the user on 2026-12-28 and 2026-12-29, after a real game was built from
an export. Marked **Decided** when the user said so; everything else is a proposal to validate.

## 1. Why

The export of a complete, fully described game still left most of the making to be asked again or invented:

- Only scenes have boxes. A place, an enemy, a boss or a weapon used in ten scenes is described nowhere, or ten times differently.
- Rules that decide the whole game (what dying costs, what gets harder and when) had no place where they were asked.
- A box counts as filled with three words: the typical mood of a scene was seven words long.
- The same boxes are asked for a film and for a game, although they are not made the same way.

**Success criterion:** someone who has never talked with the author starts making the work from the export alone, and every question they
still have to ask is written down. Each of these questions is a defect of the Atelier, to be added here.

## 2. Principle

One story, one core; what is asked next and what is exported depend on the form (**Decided**).

| Form | Common sheets | Unit under the scene | Export |
|---|---|---|---|
| Game | style, place, character, enemy, boss, weapon, power, rules | none: the scene has a route and fights | data and document for the engine |
| Film, series | style, place, character, object | shot | document, one image prompt and one video prompt for each shot |
| Illustrated book (new form) | style, place, character, object | page or double page | text of the pages, one image prompt for each picture |
| Novel, short story | character, place, voice of the telling | none | detailed plan, no prompt |

**Sheets first, scenes after.** A place described once serves all its scenes; a scene only says what differs there.

## 3. Sheets

Bold: needed for the sheet to count as done. The others are offered once, never claimed again.

| Sheet | Boxes |
|---|---|
| Style | **medium** (photo, 3D, watercolour...), **palette**, **light**, grain and texture, what must never appear |
| Place | **size**, **materials**, **light and colours**, **three things seen there**, what is seen far away, weather, sounds, plan |
| Character | **body and age**, **face**, **outfit**, way of moving, voice; for a novel: **what they want**, **what they hide**, way of speaking |
| Object | **shape and size**, **material and state**, who uses it |
| Enemy | **look**, **size against the player**, **behaviour**, **attacks**, weak point, how many, how it dies |
| Boss | boxes of an enemy, plus **its place**, **phases**, arena, how it is finished |
| Weapon, power | **look**, **what leaves it**, **what it does where it hits**, sound, strength, where it is found |
| Rules (one per game) | **what dying costs**, **what is kept**, **what gets harder and when**, **what changes from one run to the next**, **how it is won** |
| Voice of the telling (one per novel) | **who tells**, **tense**, **distance**, rhythm, what is forbidden |

- A sheet belongs to one story, like everything else. It is named once; scenes, shots and pages point to it by id, not by title.
- A character or place already in the notebook is offered as the start of its sheet. Nothing is converted without the person.
- Sheets are asked only for what the plan uses. A name found in a scene without a sheet is a point left.
- A sheet can hold a reference: a link, or an image. See §8 for what is not known yet.

## 4. The scene

The boxes of §3.10 stay, and are filled from the sheets: only the difference is written.

| Form | Added to the scene |
|---|---|
| Game | way in, what is met on the way and in which order, way out and passage to the next scene; who is fought, how many, when; gestures asked and what the screen shows; played or cinematic; lines and signs |
| Film, series | list of shots (§5) |
| Illustrated book | list of pages (§5) |
| Novel, short story | point of view, what is felt, what the reader does not know yet, pace, last image |

For a novel the agent prepares and does not write the text (§3.6 of the main spec, **Decided**).

## 5. Shots, pages and prompts

A **shot** has: action, framing, camera movement, light when it differs, lines, sound, duration, sheets on screen.
A **page** has: its text, the moment drawn, framing, where the text goes, sheets in the picture; it may be double.

### 5.1 A prompt is built, not written

Generators forget everything from one prompt to the next: a hero described again for each shot changes face each time. A prompt is
therefore assembled by the relay from blocks, always in this order:

1. style sheet;
2. sheets of the characters and objects present, **word for word the same everywhere**;
3. sheet of the place, word for word too;
4. the shot or page: the only part written for it;
5. for a video: movement, duration, sound, first image if there is one.

- Correcting a sheet corrects every prompt that uses it, with no call to the agent. Nothing assembled is stored.
- The agent never writes a whole prompt; the person may edit block 4, never a copy of a sheet.
- A shot whose sheets are not done shows what is missing instead of a poor prompt.
- The same words do not guarantee the same face: the reference image of a sheet is exported beside its prompts.

### 5.2 No tool chosen (**Decided**)

The tools are not chosen: the export stays neutral. Each prompt comes as text to copy, and as separate blocks in `prompts.json`
(`style`, `subjects`, `place`, `shot`, `motion`, `duration`, `avoid`, `references`). No name of a tool, no syntax of a tool, no
seed or ratio invented. A tool chosen later is one adapter that reads these blocks; it changes no story.
The JSON of the user's own film workflow is such an adapter, once its format is settled.

## 6. Precise, without being endless

- **Whole sheets proposed.** The agent proposes a complete sheet to keep, change box by box or throw away. It asks one question only
  when the choice changes the work. "I don't know" gives a proposal, never the same question again.
- **Vague is not filled.** The relay cannot judge a text, but it can count: a box that is only a name, an adjective or under a
  minimum of words is marked « à préciser », once. The person can answer "that is enough", and it is never claimed again.
- **Order:** rules or style, places, characters, the rest, then scenes. « Avancement » counts each family: « Lieux · 4 sur 9 ».
- The plan stays complete without sheets: export is possible at any time, and says what is missing.
- Everything kept can be undone, as today.

## 7. Technical consequences

- **Data:** two tables, `sheet` (kind, title, boxes) and `block` (shot or page, scene, position, boxes), both by foreign key to the story
  and in the change log. Links to sheets are kept by id in the scene and block boxes.
- **New form:** `FORMATS` is a CHECK of the `story` table: SQLite needs the table rebuilt. Copy of the database first, test on a copy.
- **What the agent reads:** sheets used by the scenes under discussion, whole; the others by name. Same rule as for the
  descriptions: it is told what it does not see, and cannot write over it.
- **Prerequisite:** the local commit that sends only the useful descriptions must be corrected before it is deployed.
- **Export:** version 2 of `story.json`, with `sheets` and `blocks` added and every field of version 1 kept.

## 8. Open points

| Point | What will settle it |
|---|---|
| Language of the prompts: the person's, English, or both | the same three shots generated in both languages with the first tool used |
| Can the agent look at a reference image through the gateway? | one real request; until then the image is only stored and exported |
| Minimum of words for each box | counted on the user's own stories, not guessed |
| Screens of the sheets, shots and pages | mock-ups, with the existing design system |

## 9. Stages

Each one is used for real before the next.

| Stage | Holds | Exit |
|---|---|---|
| 1. Sheets | places and characters, for every form; scenes point to them | a sheet corrected once shows in all its scenes and in the export |
| 2. Game | enemies, bosses, weapons, powers, rules, route and fights | the export of an invented game is given to a fresh session, which lists its questions: none is about a box of §3 or §4 |
| 3. Film and series | style, objects, shots, neutral prompts | three shots of the same character generated from the prompts alone, compared by the user |
| 4. Illustrated book | new form, pages, picture prompts | an invented book of eight double pages exported whole |
| 5. Novel and short story | voice of the telling, boxes of the scene | a chapter plan judged useful by the user, with no sentence of the text written by the agent |
