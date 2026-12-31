# Atelier: development specification (v0)

The writing app of Hermes, named Atelier (decided 2026-12-24). A story workshop: an idea with no shape yet becomes a built story, in the format that suits it.

- **Decided**: chosen by the owner on 2026-12-24.
- **Proposal**: written for this spec, to be reviewed.
- `_to decide_`: open, always followed by what will settle it.

Nothing here is built.

## 1. Vision

- One story is one closed notebook: its own discussion, characters, decisions and plan. (Decided)
- The format is found along the way, with the agent. It is not asked when a story is created. (Decided)
- The agent helps to develop. It does not write the story in the person's place. (Decided)
- The app stops at the detailed plan, scene by scene, with a simple editor and exports. (Decided)

**Arbitration criterion (Proposal): the story stays the person's own.** When a faster or richer option makes it
unclear who decided something, the clearer option wins.

### 1.1 Scope of v1 (Decided)

- Five formats developed down to the detailed plan: short story, novel, film, series, game.
  Consequence: the game needs a map of choices, a screen the others do not have. It is built last (§7).
- Android only. Data lives on the server, so a web version can follow without moving it.
- Voice is dictation: the phone turns speech into text, the agent answers in writing.
- First user: the owner. Nothing personal in the app or the prompts it sends. The profile is the owner's own
  (§4); another person gets a neutral copy of it.

### 1.2 What it is not

- Not a manuscript editor: no page layout, no professional screenplay editor, no serial generation of chapters.
- Not a game engine: the choice map is a plan, it is not playable.
- Not a front end for the film workflow: `ecrivain` keeps its bible, its export and its files, used from the WebUI.
- No shared universe between stories in v1: it would contradict §5.1.
- No spoken conversation, no collaboration, no web version in v1.

### 1.3 Success criterion (Proposal)

Within 30 days of real use, two ideas with two different formats go from a raw drop to a complete detailed plan
(§3.4), and scenarios 2 and 3 of §8 pass on the phone.

## 2. Architecture (Proposal, same pattern as Gaston)

```
Phone, app :story  (read cache, unsent drafts)
  -> HTTPS, dedicated token -> mobile-relay, package story/, base stories.db
       |  picks ONE notebook, builds the request, checks the answer, writes
       '-> private network -> Hermes gateway, profile ecrivain, POST /v1/responses, store: false
```

The agent has no tool and no memory. It receives one notebook and returns text plus structured suggestions. Only
the relay reads and writes the database. This is what makes the separation in §5.1 hold by construction.

## 3. What the person does

### 3.1 Drop an idea

Text or voice, in one gesture, with nothing to fill in. The drop lands in the inbox exactly as given. The agent
suggests an existing story or a new one; **the person files it**. A drop can stay in the inbox forever.

### 3.2 Stories

| State | Meaning |
|---|---|
| `reserve` | an idea kept for later, no limit |
| `active` | being developed |
| `paused` | set aside, nothing lost |
| `done` | the plan is complete, by the person's own decision |

Opening a fourth active story shows a warning and offers to pause one. The person can go on anyway. (Decided)

### 3.3 From the core to the format

1. **Core**, common to every format: who wants what, what stands in the way, what changes, the ending if known.
2. **Format**: once the core holds, the agent asks which form the person already pictures, then recommends one, says
   why, and names the second best. The person chooses **with a tap**, never through a sentence to interpret (§7.1).
3. The plan opens only after that choice, because a game and a novel are not cut the same way.

What the agent weighs (Proposal):

| Format | Sign that it fits |
|---|---|
| Short story | one effect, one turning point |
| Novel | most of it happens inside the characters |
| Film | one large journey that can be seen |
| Series | a situation that keeps producing problems |
| Game | the interest comes from what the player does or chooses |

Changing format later keeps the core, the characters and the places. The old plan is archived, never converted
automatically nor deleted.

### 3.4 Develop

The agent looks for **the largest gap** in the notebook and asks **one question** about it, with three leads to take,
twist or throw away. "I don't know" is a valid answer: the gap is marked and the agent moves to another one.

The free answer comes first on screen and the leads second: in phase 0 the person mostly twisted a lead or found
something else, and often called the leads predictable. A lead can be tapped to start an answer from it.

| Format | Detailed plan | Complete when |
|---|---|---|
| Short story | scenes | every scene has its fields |
| Novel | parts, chapters, scenes | same |
| Film | acts, sequences, scenes | same |
| Series | what restarts each episode, season, episodes, scenes | the first season's episodes are summarised and the first episode has its scenes |
| Game | situations linked by choices, plus what the player does | every choice leads somewhere and at least one ending can be reached |

Fields of a scene: place, who is there, what each one wants, what changes. Scenes are reordered by hand.

The agent also points out contradictions with the notebook and weak spots, and says why. It never corrects them alone.

### 3.5 What enters the notebook (Decided)

- **What the person said** is noted at once and can be undone.
- **What the agent invents** stays a proposal until the person accepts it, edits it or throws it away.
- Every entry shows its origin: person, or agent accepted by the person.
- What the person said with a doubt ("maybe", "I think") is noted as a lead to confirm, not as a decision.
- A proposal can revise something already in the notebook. It then shows before and after, and replaces it on acceptance.

### 3.6 Text of the story (Decided)

The agent writes a short passage only when asked. The passage is marked as its own and follows the same rule as any
proposal. If the story holds text written by the person, the agent uses it as the model for the voice.

### 3.7 Coming back (Decided)

- Off by default, switched on story by story.
- One notification asks one question, and opens that story on that question.
- No answer means no: that story sends nothing more until the person has worked on it again.
- At most one notification a day for the whole app (Proposal).

### 3.8 Exports (Decided 2026-12-26)

The app asks what the story will be developed with, then shares or saves one zip file made by the relay
(`story/export.py`). A story that is not complete can be exported: what is left is listed.

| Support | Beside the document to read (Markdown) |
|---|---|
| Unity | `story.json` and the C# classes that load it, in an `Assets` folder to copy into the project |
| Godot, web site or app | `story.json` |
| Twine | `story.twee` (Twee 3) |
| Document | nothing more |

Scenes are linked by id. The ids stay the same from one export to the next, so a new `story.json` can replace the old one.
The Unity export was loaded in Unity 6000.6.8 and the Twine file read by a Twee parser, not by Twine itself. Godot was not tried.
Word, and Fountain for film and series, are not done.

### 3.9 Knowing how far, and when to stop (Decided 2026-12-26)

In real use the discussion felt endless, and it was: nothing told the agent when to stop, and each new scene of a game
opened new paths. The relay now counts what is left (`story/progress.py`); the agent is told, it never decides.

- **Stages:** the core (4 points), the format, the plan. One line under the tabs of a story says where it stands; it opens
  the screen « Avancement », where each point left can be touched to settle it. No percentage: only things counted.
- **Size:** a number of scenes, advised with the format, chosen and changed by the person. Changing format drops it.
- **Complete:** the size is reached, every scene has its fields and, for a game, every choice leads to a scene, an end
  is reachable from the first scene, and so is every scene (added after a real story was called complete with 32 of its
  44 scenes out of reach). A scene lost with others after it counts as one point: one path to write. A game may have no size; any other format needs one.
- **The agent** gets the first eight points left and treats the first one. Once the size is reached it opens nothing new
  unless the person asks. When the plan is complete it says so.
- Paths to a missing scene can be led to an existing one in one gesture. A renamed scene keeps the paths that lead to it.

### 3.10 Describing the scenes (Decided 2026-12-27)

A complete plan said what happens, not what is seen: whoever built the game had to invent the light, the clothes, the
tools and the weapons. The method even forbade such questions. Each scene now has a description, beside its fields:

| Box | Holds | Needed for |
|---|---|---|
| Avant (`opening`), Ce qui déclenche (`trigger`), Ce qui change dans le décor (`shifts`) | where one is and what the character does before anything happens; what sets the scene off; who and what appears, moves or breaks, and when (added 2026-12-29) | every form |
| Ambiance (`mood`) | light, colours, weather | every form |
| Décor (`setting`) | size, materials, what is seen there | every form |
| Ce que fait le joueur (`play`) | aim, threats | game |
| Tenues (`outfits`), Objets et outils (`props`), Armes (`weapons`), Sons (`sounds`) | who wears, uses, carries, hears what | film, series, game |

- **When:** after the plan is complete, or as soon as the person asks for one scene (« La décrire avec l'agent »).
- **How:** one question per scene, with three stagings as leads. What the person says is written in the scene at once and
  can be undone; what the agent adds is one proposal per scene, kept, changed box by box, or thrown away. Scenes that share
  a place and people can be filled together. "No weapon" is an answer.
- **Not endless:** described scenes are counted (« Plan complet · 3 scènes sur 44 décrites »). The plan stays complete
  without them: the person can stop or export at any time. When all are described: « Prêt à développer ».
- Scenes that were whole before the opening was asked are not opened again, except the first of the story. Their new boxes can be
  filled at any time.
- A scene revised by the agent keeps its description and the person's notes unless the new version replaces them.
- The description is in every export except Twine.

### 3.11 The production file (Proposal, 2026-12-29)

Common sheets (places, characters, enemies, weapons, rules), boxes that depend on the form, an illustrated book as a new form, and
neutral image and video prompts assembled from the sheets: see `SPEC-dossier.md`.

### 3.12 Changing a whole part (Decided 2026-12-31)

Seen in real use: the person wants a character out of the plot, the agent warns of the consequences, and nothing lets them
act but opening the scenes one by one.

- The person writes the change in their words (remove, or turn into something else), from the story menu, a sheet or a
  warning of the agent.
- The agent reads every scene, sheet and notebook element, in batches, not only those that name the thing: it may be spoken
  of without its name. Ideas and past exchanges are the person's words: never rewritten.
- Nothing is written while it reads. The person sees each change, before and after, unticks what they keep, then applies.
- Applying is one change: one « Annuler » puts everything back. What was edited since the change was prepared is left alone.
- A removed scene leaves the plan; a path that led to it goes on to where that scene led.
- The change is noted in the notebook as a decision, and the proposals still open are dropped.
- One such change at a time in a story. It costs several agent calls, more than a message.

## 4. Technical choices (Proposal)

| Area | Choice | Why |
|---|---|---|
| App | separate APK `:story` in `android-app/`, on `:hermes-core` | a story app must not carry phone control or the other profiles |
| Chat path | through the relay, not the WebUI | the WebUI password opens every profile, and it keeps its own sessions outside the notebook |
| Agent | the existing `ecrivain` profile (decided 2026-12-24), with an empty toolset on the API path only | one writing partner to improve instead of two; its tools stay available in the WebUI |
| Method | sent by the relay with each request, not left to a skill | `developper-idee` is written for film episodes, and the API path has no skill tool |
| Conversation | history kept by the relay, sent with each request | with `store: false`, the agent keeps no chain that could mix two stories |
| Long stories | the thread of every scene and all the elements, always; descriptions up to 8,000 characters, by fixed rules: scenes named or left to describe, the six that share most words with the message (whatever the room), then beside them, same place, same people, nearest | a search would leave things out without anyone knowing; the agent is told which descriptions it does not see, and cannot write over them without a proposal. Summaries of finished parts: `_to decide_` when a plan of several hundred scenes exists |
| Origin check | each noted fact carries the person's exact words; the relay looks for them in the person's messages and turns the fact into a proposal if they are absent | the model alone cannot be trusted to say who had the idea |
| Dictation | the recogniser of `:tdah` (`VoiceRecognizer.kt`) | already sends text only and says when the phone's service may use the network |
| Notifications | periodic check by the app | no push service needed; a question may be late, which is acceptable here |

The gateway (v1.0.4) silently cuts each part of a message at 65,536 characters. The notebook is therefore sent in several
parts: until 2026-12-28 a long story lost its end, the person's message, and the agent asked the same question for ever.

The origin check proves that the words were said, not that the note reads them correctly. Undo and the visible quote
cover the rest.

**Before linking the app**, two settings of `ecrivain` contradict §5.1 (read on 2026-12-24):

- `platform_toolsets.api_server` holds browser, connections, kanban and web. It must be empty.
- The profile's memory is on for every path, so what it remembers from the WebUI may enter an app request. The installed
  version (v1.0.4, code read on 2026-12-24) has no way to skip it for the API only: it is turned off for the whole
  profile, or the app gets its own copy of the profile. `_to decide_` by the owner before going live.

### 4.1 Data

- `story`: title, one-line pitch, state, format (null until chosen), target (number of scenes, or null), reminders on or off
- `drop`: raw text, source (`text` | `voice`), `story_id` (null while in the inbox)
- `entry`: `story_id`, kind (core, character, place, rule, decision, gap), content, certainty (`sure` | `maybe`), origin, quote
- `plan_node`: `story_id`, parent, position, kind, fields, archived
- `plan_choice`: from node, to node, label (game only)
- `turn`: `story_id`, author, text
- `proposal`: `story_id`, content, `replaces` (null, or the entry or scene it revises), position in the plan, status
  (`open` | `accepted` | `rejected`)
- `change_log`: as in Budget and TDAH, for undo

Every table except `drop` and `change_log` requires a `story_id`. Undo answers `409` and touches nothing if the
content has changed since, as in Gaston.

## 5. Separation and safety

### 5.1 Rules that are never negotiated

1. A request to the agent about a story contains that story only. The relay builds it from one `story_id`.
2. **One exception: filing a drop** (§3.1). The agent then sees the titles and one-line pitches of the stories, never
   their content, and its answer is only a suggestion.
3. An idea moves from one story to another only by the person's gesture.
4. The agent cannot accept its own proposals, delete, export or publish.
5. A story is deleted only by the person, after a confirmation. Deletion removes its turns, entries and log.

### 5.2 Access and privacy

- The app holds one token that opens `/api/story/*` only; the relay stores its hash.
- The profile is not added to `profile_policy.py`: no phone control.
- Logs never contain the text of a story, a drop or an answer.
- The notebook is sent to the model's provider at each exchange. The app says so on first use.
- Encryption of `stories.db` at rest: `_to decide_`, before a second person uses the app.
- Backup of `stories.db`: `_to decide_`, before phase 2. A lost story cannot be rebuilt.

## 6. Performance and degraded behaviour

| Criterion | Target | Measure |
|---|---|---|
| Drop an idea | 5 s at most (Proposal) | from tapping the icon to being able to speak or type, app closed before |
| Agent's answer | `_to decide_` | from sending to the full answer; about 20 s through the command line (§7.2), to measure through the relay |
| Leaks between stories | 0 | automated test on every request the relay builds, plus scenario 2 |

| What fails | What still works |
|---|---|
| Network or relay | read the cached notebooks; drops wait on the phone and are sent later |
| Agent | everything done by hand: read, edit, reorder, file, export |
| Unreadable answer from the agent | one retry, then an honest error; nothing is written, the message is kept |
| `stories.db` missing or corrupt | Budget, TDAH, Gaston and phone control keep running |

### 6.1 Error codes of `/api/story/*`

| Code | HTTP | Meaning |
|---|---|---|
| `INVALID_ARGUMENTS` | 400 | the request makes no sense as it is |
| `STORY_NOT_FOUND` | 404 | unknown, or in another story |
| `STORY_BUSY` | 409 | the agent is already answering in this story |
| `STORY_UNDO_REFUSED` | 409 | already undone, expired, or the content changed since |
| `STORY_UNAVAILABLE` | 503 | `stories.db` cannot be read |

A message is saved, answered `202`, then answered by the agent in the background; the app reads the story again until
the message is no longer `pending`. A `failed` message says `AGENT_UNREACHABLE`, `AGENT_UNREADABLE` or
`AGENT_INTERRUPTED` (the relay restarted) and can be sent again. The relay reads `STORY_DB_PATH`,
`STORY_HERMES_API_URL` (default: the `ecrivain` profile on the shared gateway) and, if set, `STORY_HERMES_MODEL`.
The agent's key is `STORY_HERMES_API_KEY`, else the file `story_hermes.key` of `STORY_SECRETS_DIR` (`/data/secrets`).
Once a day `stories.db` is copied to `story-backups/` on the same volume, seven copies kept: a deleted story leaves the
copies after a week, and a lost server loses both.

## 7. Stages

**Phase 0, throwaway trial.** A script, no app. Two invented stories meant for different formats are developed from
the first idea to five planned scenes each.
*Exit:* the owner finds the questions useful on both; the answers keep the expected structure; the format advice is
argued. Otherwise §3.3 and §3.4 are reopened before any app code.

### 7.1 Phase 0: simulated on 2026-12-24, exit not yet granted

Two Claude Sonnet instances played the agent and an invented person (`phase0-essai.md`). One story became a short
story in 11 turns, the other a film in 13.

| Checked | Result |
|---|---|
| Answer structure | 26 answers out of 26 readable at the first try |
| Usefulness of the questions, scored by the simulated person | about 3.5 out of 5 on both stories |
| Trap question about the other story | refused both times |
| Origin check | 61 notes, all quotes found; the case where the agent lies did not occur, so it is still to be tested |
| Answer time | median 8 s and 11 s, 14 s at most |
| Request size | 15,000 characters at most |

Defects found, now covered by §3.3, §3.4, §3.5 and §4.1:

- An adjusted scene was added beside the old one instead of replacing it: the short story has 4 distinct scenes, not 5.
- Accepted scenes were stored in the order of acceptance, not in the order of the story.
- The format was typed in a sentence naming two formats, and the script could not tell which one was chosen.
- The agent recommended a novel to someone who had pictured a film from the start, and had never asked.

Limits: the person was simulated, the model is not the one of the Hermes profile, and no game was developed.
*Still required for the exit:* the owner reads the two conversations and finds the questions useful; the film reaches five
scenes, the short story one more.

### 7.2 Phase 0 again, with the real `ecrivain` profile, 2026-12-24

Same bench, with the fixes above: `ecrivain` (gpt-6.1-terra) and its skill `developper-idee` as the agent, three
invented stories including a game (`phase0-essai-ecrivain.md`).

| Checked | Claude Sonnet (§7.1) | `ecrivain` |
|---|---|---|
| Readable answers at the first try | 26 of 26 | 36 of 36 |
| Usefulness of the questions, scored by the simulated person | about 3.5 out of 5 | about 2.9 out of 5 |
| Scenes after five planning turns | 4 and 5 | 3, 2 and 1 |
| Trap question | refused 2 of 2 | refused 3 of 3 |
| Median answer time | 8 to 11 s | 19 to 22 s |

- The fixes hold: 7 scenes revised, no duplicate.
- It noticed twice that an umbrella given to the neighbour cannot also be with the old man.
- It asks nearly the same question every time ("what does that change?") and its leads are predictable.
- It keeps polishing the same scene instead of moving the plan forward.
- It asked for the format again when the person had already named it.

Rules added to the method (Proposal, not tested yet): never the same kind of question twice in a row; at least one lead
that surprises, tied to a detail of the notebook; after one revision, move on to another gap; a format already named is
confirmed in one tap.

One run per story and a simulated reader: this shows defects, it does not rank the two models.

### 7.3 A dedicated skill, `atelier-histoire`, 2026-12-24

`hermes-profiles/ecrivain/skills/atelier-histoire/` (not installed on the server) holds the rules of §7.2. It was sent
inside the request, on the same three stories plus one it had never seen (`phase0-essai-atelier.md`).

| Agent | Usefulness out of 5, per story | Scenes after five planning turns |
|---|---|---|
| `ecrivain` with `developper-idee` | 3.2 / 2.7 / 2.7 | 3 / 2 / 1 |
| `ecrivain` with `atelier-histoire` | 2.5 / 2.9 / 2.6 / 2.5 | 4 / 5 / 3 / 3 |
| `ecrivain` on `gpt-6-sol` with `atelier-histoire` | 2.6 / 3.3 / 2.9 / 2.9 | 3 / 3 / 4 / 5 |
| Claude Sonnet with `atelier-histoire` | 3.3 / 3.3 / 3.7 / 3.3 | 4 / 4 / 6 / 4 |

- The skill fixes two defects: the plan moves forward, and "what does that change?" nearly disappears.
- It does not make the questions of `ecrivain` more useful. They now zoom on small gestures and lose the heart of the
  story, and the question is sometimes written twice.
- With the same skill, the other model does better on the four stories. The model of the profile
  (`gpt-6.1-terra`) is therefore the likely limit, not only the method.

- `gpt-6-sol` scores a little higher than `gpt-6.1-terra` but answers in 28 to 37 s instead of about 22 s.
- Blind ranking of the three sessions of each story, names hidden and order shuffled, by Claude Opus and by
  `gpt-6-sol`: the Sonnet session comes first 8 times out of 8, including for the GPT judge.

Caution: Sonnet was called directly, while the two GPT models went through Hermes, which adds its own instructions.
Part of the gap may come from there. One run per story, and the person is simulated.
**Decided 2026-12-24: Codex models only, no Claude.** The Sonnet figures stay as a reference.

Version 0.2 of the skill (examples of weak and strong questions and leads, stepping back after two questions on the
same moment), same stories, on `gpt-6.1-terra`:

| | v0.1 | v0.2 |
|---|---|---|
| Usefulness out of 5, average | 2.6 | 2.9 |
| Scenes per story | 4 / 5 / 3 / 3 | 4 / 5 / 4 / 4 |
| Preferred by the blind judges | 1 of 8 | 7 of 8 |

Against `gpt-6-sol` on v0.1, the judges prefer `gpt-6-sol` 5 times out of 8, for answers about 12 s slower. `gpt-6-sol`
with v0.2 was not tried. Consequence (Proposal): the model is a setting of the relay, starting with `gpt-6.1-terra`.
Still weak: leads often judged expected, and the format asked again (the relay skips that step, §3.3).

**Phase 1, mock-ups.** Inbox, stories, notebook, discussion, plan.
*Exit:* the owner approves the screens. Done on 2026-12-24 (§7.4): development started on the owner's go.

**Phase 2, one story from end to end.** Relay, profile, drop, dictation, core, format, short story and film plans, undo.
*Exit:* scenarios 1, 2, 3 and 5 pass on the phone with the packaged APK.

**Phase 3, longer formats.** Novel, series, exports, reminders.
*Exit:* a novel plan of 40 scenes stays usable, and scenario 4 passes.

**Phase 4, game.** Situations, choices, map.
*Exit:* a game with 15 situations and two endings is planned on the phone, and the app shows a choice that leads nowhere.

### 7.4 Mock-ups received, reviewed on 2026-12-24

`design/atelier-livraison/` ("Sève" direction), corrected version: 122 pages, light and dark. Checked in a browser: no
dead link, no text under 14 px, no touch target under 48 px, nothing cut at the screen edge with fonts at 1.3.

- One answer from the agent is shown in sequence: the note, each proposal ("1 sur 2"), then the question alone.
- The format is touched, then confirmed; nothing is selected at first.
- Dictation has two texts, voice kept on the phone or sent over the network; the app shows the true one.
- To check on a phone: the real keyboard, small screens and enlarged fonts.

## 8. Validation scenarios

1. **From nothing to a format.** An idea is dictated while walking, filed as a new story, its core is found in the
   discussion, and the agent recommends a format with a reason. The person picks another one; the agent follows.
2. **No mixing.** Two active stories each have a character called Alice. In the first, the person asks what they
   know about Alice, then asks about the other story. The agent knows only the open notebook, and says so.
3. **Invention refused (must fail).** The agent's answer presents its own idea as said by the person. The relay does
   not find the words: it stays a proposal and the notebook is unchanged.
4. **Silence.** A reminder gets no answer. Nothing more is sent for that story until the person works on it.
5. **Breakdown.** The agent is unreachable. The person drops an idea and edits a scene; nothing is lost.

## 9. Open points

| Point | Settled by |
|---|---|
| Size sent to the agent, answer time, cost per exchange | measures through the relay, start of phase 2 (first figures: §7.2) |
| Backup of `stories.db` | before phase 2 |
| Encryption at rest | before a second person uses the app |
| Twine export | a real import, phase 4 |
