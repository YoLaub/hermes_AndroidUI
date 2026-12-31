# Atelier: the production file (v0, Proposal)

Follows `SPEC-ecriture-hermes.md` §3.8 to §3.10. Asked for by the user on 2026-12-28 and 2026-12-29, after a real game was built from
an export, then played (§1.1). Marked **Decided** when the user said so; everything else is a proposal to validate.

## 1. Why

The export of a complete, fully described game still left most of the making to be asked again or invented:

- Only scenes have boxes. A place, an enemy, a boss or a weapon used in ten scenes is described nowhere, or ten times differently.
- Rules that decide the whole game (what dying costs, what gets harder and when) had no place where they were asked.
- A box counts as filled with three words: the typical mood of a scene was seven words long.
- The same boxes are asked for a film and for a game, although they are not made the same way.

**Success criterion:** someone who has never talked with the author starts making the work from the export alone, and every question they
still have to ask is written down. Each of these questions is a defect of the Atelier, to be added here.

### 1.1 What playing the game showed

Everything below was missing from the export, was invented by whoever made the game, and came out wrong or empty. The code of stages 1
and 2 must make each of these questions impossible to miss.

| Seen while playing | Missing question | Where it goes now |
|---|---|---|
| The first scene opened in the wrong place, with the person already facing the event | Where are we, what is the character doing **before** anything happens, what sets it off? | opening of the scene, §4.1 |
| Things that should appear during the scene were there from the start | What appears, disappears or changes in the place, and at which moment? | opening of the scene, §4.1 |
| A character did not look like the one imagined | One look, fixed once, for every scene | character sheet, §3 |
| Decoration generic: no object said what the person was living through | Which objects tell what happened here, and what do they say when one looks closely? | place sheet, §3 |
| Corridors between two scenes empty | What does the way tell: words, traces, objects, those one meets? | way, §4.2 |
| People of the background stood still | What do those who are not foes do, and how do they react when one comes near? | crowd, §3 |
| Killing blows felt flat: the foe did not react | What does each press do, and what does the foe do in return? | key action, §4.3 |
| Playing with a pad had been forgotten | What does one play with? | rules, §3 |

Seen in later plays, added on 2026-12-31:

| Seen while playing | Missing question | Where it goes now |
|---|---|---|
| The hero did things with bare hands that a person cannot do | What can the hero do, and what does the hero never do? | rules, §3 |
| Someone was wanted who comes to help in a fight | Who helps, when, and within what limit? | ally, §3 |
| Things to pick up, and someone to trade them with, had to be invented | What does one gather, and what is it exchanged for? | rules, §3 |
| Those met behaved the same whatever had been done before | Which gauge changes how the world behaves? | rules, §3 |
| Parts of the story differed by their colour only | What does the place do to the player? | place sheet, §3 |
| Playing again brought nothing new to know | What is learnt only by starting again? | rules, §3 |
| Text floating on the screen broke the setting | How does the game speak to the player? | rules, §3 |

## 2. Principle

One story, one core; what is asked next and what is exported depend on the form (**Decided**).

| Form | Common sheets | Unit under the scene | Export |
|---|---|---|---|
| Game | style, place, character, crowd, enemy, boss, weapon, power, rules | none: the scene has a way and fights | data and document for the engine |
| Film, series | style, place, character, crowd, object | shot | document, one image prompt and one video prompt for each shot |
| Illustrated book (new form) | style, place, character, object | page or double page | text of the pages, one image prompt for each picture |
| Novel, short story | character, place, voice of the telling | none | detailed plan, no prompt |

**Sheets first, scenes after.** A place described once serves all its scenes; a scene only says what differs there.

## 3. Sheets

Bold: needed for the sheet to count as done. The others are offered once, never claimed again.

| Sheet | Boxes |
|---|---|
| Style | **medium** (photo, 3D, watercolour...), **palette**, **light**, grain and texture, what must never appear |
| Place | **size**, **materials**, **light and colours**, **three things that tell what happened there** (and what is written on them, if anything), what is seen far away, weather, sounds, plan, what it does to the player (game) |
| Character | **body and age**, **face**, **outfit**, way of moving, voice; for a novel: **what they want**, **what they hide**, way of speaking |
| Crowd | **who they are**, **look**, **what they do alone**, **what they do when one comes near**, how many, sounds |
| Object | **shape and size**, **material and state**, who uses it |
| Enemy | **look**, **size against the player**, **way of moving**, **behaviour**, **attacks**, **how it reacts when hurt**, weak point, how many, how it dies (§4.3) |
| Boss | boxes of an enemy, plus **its place**, **phases**, arena, how it is finished |
| Ally | **look**, **what it does**, **when it comes**, **its limit**, how one calls it |
| Weapon, power | **look**, **what leaves it**, **what it does where it hits**, sound, strength, where it is found |
| Rules (one per game) | **what dying costs**, **what is kept**, **what gets harder and when**, **what changes from one run to the next**, **how it is won**, **what one plays with** (keyboard and mouse, pad, touch), **what the hero can and never does**, how crude it may be, what one gathers and exchanges, the gauge that changes the world, what is learnt only by starting again, how the game speaks to the player |
| Voice of the telling (one per novel) | **who tells**, **tense**, **distance**, rhythm, what is forbidden |

- Among those a scene names, one name has one sheet: character, enemy or boss. A character sheet can be turned into an enemy or a boss, and back; no box is lost.
- Enemy and boss sheets are asked for once they exist, even when seen in one scene; the rules of a game are always asked for.
- A sheet belongs to one story, like everything else. **It holds every name it goes by in the scenes** (« Alice », « La gardienne »): one name settled once serves all the scenes that use it, and those written later. Renaming a sheet keeps its old name among
  them. A name belongs to one sheet of its kind. The export gives ids.
- A character or place already in the notebook is offered as the start of its sheet. Nothing is converted without the person.
- Sheets are asked only for what comes back in two scenes or more; what is seen once is described in its scene, and may have a sheet if
  the person wants one. On a real plan, about half of the names were used once.
- What a whole sheet says is not asked again in its scenes: `setting` once the place is done, `outfits` once everybody there is.
- A sheet can hold a reference: a link, or an image. See §8 for what is not known yet.

## 4. The scene

The boxes of §3.10 stay, and are filled from the sheets: only the difference is written.

| Form | Added to the scene |
|---|---|
| Game | way in, what is met on the way and in which order, way out, the way to the next scene (§4.2); who is fought, how many, when; gestures asked and what the screen shows; played or cinematic; lines and signs |
| Film, series | list of shots (§5) |
| Illustrated book | list of pages (§5) |
| Novel, short story | point of view, what is felt, what the reader does not know yet, pace, last image |

### 4.1 The opening, for every form

A scene is not described by its event alone. Four boxes come before the others, all needed, in this order:

1. **where** we are: one place sheet, never a new description;
2. **before**: what the character is doing, and in what state, when nothing has happened yet;
3. **what sets it off**: a gesture, a sound, someone coming, a choice;
4. **what changes**: who appears and how, what appears, moves, breaks or goes out in the place, and at which moment.

The agent proposes the four together, from what it already knows, and never starts a scene with its event. The first scene of the story
is asked first: it is the one that is seen most.

### 4.2 The way between two scenes, for a game

One way for each passage, or one for a whole part of the story, whichever the author prefers. Boxes: **shape** (straight, winding, open),
**what it tells**, **words found there** (and with what they are written), **objects and traces**, who wanders there, who attacks there,
light, sounds. Words are proposed as a list, kept one by one: they are text of the story, and only the author accepts them.

### 4.3 A key action, for a game

For a killing blow, a rite, an opening: any gesture the player makes in several presses. A list of steps, each with **what the player does**
(attack, parry, hold), **what the other does in return** and **what is seen and heard**; then **what a miss costs** and **the last image**.
A step without a reaction is a point left. For a film the same list is a list of shots (§5).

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
- **Vague is not filled.** The agent proposes boxes someone could draw from: two precise things one can see. The relay cannot judge a
  text, but it can count: once everything is filled, needed boxes under seven words, on sheets of three scenes or more, are raised once,
  one sheet at a time, then never again. The story stays « Prêt à développer » meanwhile (coded 2026-12-29).
- **A name that covers several places** (« Une rue », in three scenes or more) is split: one proposal gives each scene its own place.
- **Two sheets of the same person or place** are joined by a proposal: what the kept sheet lacks comes from the other.
- **Order:** rules or style, places, characters, the rest, then scenes. « Avancement » counts each family: « Lieux · 4 sur 9 ».
- The plan stays complete without sheets: export is possible at any time, and says what is missing.
- Everything kept can be undone, as today.

## 7. Technical consequences

- **Data:** two tables, `sheet` (kind, title, boxes) and `block` (shot or page, scene, position, boxes), both by foreign key to the story
  and in the change log. The names of a scene lead to its sheets (§3), so a scene stores no link; blocks keep the ids of theirs. A way (§4.2) and a key action (§4.3) are blocks too, of kind `way` and `action`.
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
| Screens of the shots and pages | sheets are drawn in the current style of the app (**Decided** 2026-12-29); the others are still open |

## 9. Stages

Each one is used for real before the next.

| Stage | Holds | Exit |
|---|---|---|
| 1. Sheets (coded 2026-12-29) | places and characters, and the opening of a scene (§4.1), for every form; scenes point to them | a sheet corrected once shows in all its scenes and in the export |
| 2. Game (first slice coded 2026-12-31: rules, enemies, bosses) | crowds, enemies, bosses, allies, weapons, powers, rules, ways, key actions | the export of an invented game is given to a fresh session, which lists its questions: none is about a box of §3 or §4 |
| 3. Film and series | style, objects, shots, neutral prompts | three shots of the same character generated from the prompts alone, compared by the user |
| 4. Illustrated book | new form, pages, picture prompts | an invented book of eight double pages exported whole |
| 5. Novel and short story | voice of the telling, boxes of the scene | a chapter plan judged useful by the user, with no sentence of the text written by the agent |
