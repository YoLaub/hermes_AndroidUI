# Proactivity — Specification

Status: agreed on 2026-12-24. Phase 0 (§7) passed the same day.

`_to decide_` marks an open point, always followed by what will settle it.

## 1. Vision and goals

- The agent comes back to the user with something useful, without being asked.
- It proposes. It never acts on a proposal the user has not accepted.
- What it may propose depends on the kind of subject, not on a free judgement of the model (§1.2).
- No answer means no. The agent does not insist.

### 1.1 Nature and arbitration criterion

A feature of the existing Android app (`android-app/app`) on top of a stock Hermes server.

**A missed proposal costs less than an unwanted one.** A user who is disturbed for nothing turns
notifications off, and the feature is lost for good. This criterion settles every trade-off below:
when in doubt, the agent stays silent.

### 1.2 Scope

| Kind of subject | What the agent does | Limit |
|---|---|---|
| Casual conversation left unfinished | Says it is unfinished and offers to resume | The next day, then the repeat rule below |
| Work left unfinished, with something to produce | Offers a concrete next step | The next day, then the repeat rule below |
| Dated event or deadline ahead, with a step not done (registration, form, document) | Offers to prepare that step | The next day, then the repeat rule below |
| Creation that keeps coming back (for example a visual for a reel) | Asks once whether to prepare one at a given rhythm | Nothing recurring starts without a yes |

**Repeat rule:** a subject is proposed again only if the user has worked on it since, and at least 7
days after the last proposal. The rule follows the subject, not the conversation: in the phase 0
trial, one goal spread over several conversations was proposed three times.

Also in scope, because a proposal nobody sees is worthless: an Android notification when an agent
has a proposal, when a scheduled job has finished, and when an agent waits for an approval.

Consequence: unfinished subjects from every agent are grouped into **at most one notification per
day**. Approvals and finished jobs are not proposals and are outside this limit.

### 1.3 Settings

- One on/off switch per agent, **off by default**: the review reads past conversations and uses
  model quota, so the user opts in.
- One time of day, shared by all agents. A time per agent would bring back several notifications
  a day and contradict §1.2.

### 1.4 Degraded behaviour

- Server unreachable: no notification and no error notification. The next check catches up.
- Notifications refused in Android: proposals stay visible in the app.
- Review failed or unreadable: nothing is proposed that day. The app never shows raw model output
  as a notification.

### 1.5 What this is not

- No guided onboarding.
- No reading of mail, calendars or social networks to find ideas. The only source is the user's own
  conversations with the agent.
- No instant messaging. A notification may be late (§2.2).
- No Telegram, Discord or WhatsApp entry point: the app is the entry point.
- No automatic publication, ever (§5).

### 1.6 Success criterion

Over 14 consecutive days of real use, at least half of the proposed subjects are opened, and the
user has not switched proactivity off for any agent they had enabled.

The 50 % figure is a starting target, not a measurement. It is revised after the first 14 days.

## 2. Architecture

```
 VPS                                              Phone
┌───────────────────────────────┐      ┌────────────────────────────────┐
│ Hermes agent                  │      │ hermes-android                 │
│  daily review job, one per    │      │  background check              │
│  proactive agent              │      │   ├─ finished jobs             │
│   reads: past conversations   │      │   ├─ approvals waiting         │
│   writes: its own result only │      │   └─ review results            │
│              │                │      │          │                     │
│              ▼                │ HTTPS│          ▼                     │
│ Hermes WebUI ─────────────────┼──────┼─ merge, filter, remember       │
│  /api/crons?all_profiles=1    │ pull │          │                     │
│  /api/sessions (`attention`)  │      │          ▼                     │
│  /api/session                 │      │  notification + "Open          │
└───────────────────────────────┘      │  subjects" list                │
                                       └────────────────────────────────┘
```

### 2.1 The server finds, the phone decides whether to show

The review job returns a structured list: conversations, kind of subject, one-line proposal,
and the earlier subject it continues, if any. The app applies the rules of §1.2 in code: repeat rule,
one notification a day, nothing for a closed subject.

Without this split, the limits would only be instructions in a prompt, and one badly followed
instruction would be enough to disturb the user.

Consequence: the app remembers which subjects were proposed or closed. That memory lives on
the phone. A reinstall forgets it, and a second phone would not share it. This is accepted for a
single-phone use.

Recognising that two conversations share one subject needs the model, so the review must be given the
earlier subjects. How it reads them with the tools of §5: _to decide_ by trying the job on the
upgraded server (its own previous results are the first candidate).

Creations that keep coming back are looked for in a separate weekly review over the past weeks. A
review of a single day cannot see them.

### 2.2 The phone asks, nothing is pushed

The app checks the server periodically with WorkManager, as the Budget and TDAH apps already do
(`MissionCheckWorker`, `ReviewCheckWorker`). No push service has to be installed or declared.

Consequence: Android decides the exact moment. The shortest period is 15 minutes, and a sleeping
phone can delay it further. That is acceptable for proposals. For approvals, which expire, it is a
known weakness: the server waits 60 seconds for an answer (`approvals.timeout`, read on 2026-12-24), so
a check every 15 minutes almost always comes too late. _to decide_ by the user: a longer timeout for the
agents concerned. Until then, approval notices only work by luck.

### 2.3 Stock server first

No change to Hermes or to the WebUI is planned. The server must be upgraded to Hermes v1.1.0 or
later, which brings `cron.proactive` and the consent rules for jobs proposed by the agent.

### 2.4 Points to settle by observation

| Point | Settled by |
|---|---|
| Does `attention` in `/api/sessions` report approvals for conversations that are not open? Seen in the source, not run. | A pending approval on the live server, with the conversation closed |
| Does the WebUI show the consent card of v1.1.0? If not, the agent asks in plain text and creates the job only after a yes in the conversation. | The server upgrade |
| Cost of one review per agent and per day | Token usage of the first 7 runs |

## 3. Functional specification

### 3.1 The daily proposal

At the chosen time, or at the first check after it, the user receives one notification: "2 subjects
to pick up". Opening it leads to the list (§3.2). With a single subject, it opens the conversation
directly. When there is nothing to propose, nothing is shown.

### 3.2 Open subjects

The existing Inbox screen gains an "Open subjects" filter. Each entry shows the agent, the
conversation title, one line saying what is proposed, and two actions:

- **Resume** opens the conversation. The proposal is placed in the input field, not sent.
- **Close** removes the subject for good, unless the user works on it again.

A subject that gets neither action stays in the list for 7 days, then leaves it. Only the
repeat rule of §1.2 can bring it back.

### 3.3 Creations that keep coming back

When the review sees the same kind of creation in several conversations, the entry offers a rhythm:
"You often make reel visuals. Prepare one every Monday?" **Resume** opens the conversation with that
request ready to send. The user can change the rhythm before sending it. The agent then creates the
job through the normal consent path of Hermes.

A refused or ignored rhythm is not offered again for the same kind of creation. How two creations are
recognised as the same kind: _to decide_ after the trial of phase 0 (§7).

### 3.4 Finished jobs and approvals

- A finished job gives one notification, which opens its result. Jobs that ended with nothing to say
  give none. The review jobs themselves are never announced.
- An approval or a question waiting in any conversation gives one notification, which opens that conversation. It
  disappears once the approval is answered elsewhere.

### 3.5 Settings

One "Proactivity" screen: a switch per agent, the time, and a line stating that the agent rereads
past conversations and uses model quota. Finished jobs and approvals use their own Android
notification channels, so they can be silenced separately in the system settings.

## 4. Technical specification

| Area | Chosen solution | Justification |
|---|---|---|
| Background check | WorkManager, every 15 minutes, only with network | Without it nothing arrives when the app is closed. Same tool as Budget and TDAH, so no new way of working. |
| Review | One daily and one weekly scheduled Hermes job per proactive agent, tools limited to `session_search` | A review inside the app would need the model credentials on the phone. |
| Review instructions | One skill, kept in this repository (first version: `proactivity/review-instructions.md`) and installed on each proactive agent | Instructions typed into each job would drift apart from one agent to the next. |
| Review result | JSON with a version number, read by a strict parser that rejects anything unexpected | A free-text result could end up in a notification as it is (§1.4). |
| Rules of §1.2 | Pure Kotlin functions with no Android dependency | They are what protects the user from noise, so they must be fully covered by tests. |
| Memory of proposed and closed subjects | DataStore, conversation ids and dates only | Titles and excerpts stored a second time would be one more place to protect. |
| Opening a conversation from a notification | Explicit intent to `MainActivity`, carrying the conversation id and its agent | Without the agent, the app would look for the conversation under the wrong profile. |

### 4.1 Consequences

- The review must be finished before the notification time. The job is scheduled one hour earlier. A
  late result waits for the next day, so that the user never gets a second notification.
- The app supports Android 7 (`minSdk` 24), where notification channels do not exist. Separate
  silencing (§3.5) therefore starts at Android 8.
- `MainActivity` handles no such intent today. It has to be added before any notification is useful.
- Turning an agent on creates its review job, and turning it off removes that job. Whether the app can
  do both through the stock WebUI: _to decide_ by trying the scheduled-job routes on the live server
  after the upgrade. Otherwise the job is installed by hand, once per agent.

## 5. Security and authorisations

Threats considered: the agent acting without agreement, private content shown on a locked screen,
and hostile text inside a past conversation (for example a pasted web page) steering the review.

Rules that are not negotiable:

1. **The review job is read-only by its tools, not by its prompt.** It only has `session_search`: no
   terminal, no file access, no browser, no phone control. Text found in a conversation can at worst
   produce a bad proposal.
2. **A proposal is text.** Opening it starts nothing. The agent works once the user answers.
3. **No recurring job without an explicit yes.** Silence is a no.
4. **Every irreversible action keeps its own approval**, including publishing a post. Accepting a
   proposal does not approve what follows.
5. **A notification does not approve anything.** It opens the conversation, where the user sees what
   they are approving.
6. **On a locked screen, the notification only says how many subjects are waiting.** Titles and
   excerpts appear once the phone is unlocked.
7. **The review only covers the agent it belongs to.** One agent never reads or quotes the
   conversations of another. Grouping happens on the phone (§2.1).
8. The background check uses the encrypted credentials the app already stores and never logs
   conversation text.

## 6. Performance and robustness

### 6.1 Thresholds

| Criterion | Target | How it is measured |
|---|---|---|
| Notifications for unfinished subjects | At most 1 per day | Count over the 14 days of §1.6 |
| Relevant proposals in the phase 0 trial | At least 7 out of 10 | The user judges each proposal: would I have wanted to receive this? |
| Same subject proposed again outside the repeat rule | 0 | Automated test, then the 14 days |
| Delay of an approval notification | _to decide_ | After 20 approvals timed on the phone, screen off, compared with the server timeout |
| Token cost of a review | _to decide_ | After the first 7 runs, per agent |

### 6.2 Status of the thresholds

A threshold that is not measured does not exist. A threshold that is missed is written here with its
measured value. Only the phase 0 threshold stops the project.

### 6.3 What fails, what survives

| What fails | What must keep working |
|---|---|
| Review job | Notifications for finished jobs and approvals |
| One agent's review | The other agents' subjects |
| WebUI or network | The app shows the last known list and announces nothing |
| Rejected login | The check stops until the user signs in again, with no retry loop |
| Phone memory erased | At worst, a subject from the last 7 days is proposed once more |

## 7. Roadmap

A phase starts only when the previous one has met its exit criterion.

### Phase 0 — Disposable trial, no app code

1. Run the review by hand, read-only, on real past conversations of two agents.
2. The user judges at least 10 proposals.

**Exit:** the 7 out of 10 threshold is met. After two failed revisions of the instructions, §1.2 is
reopened: either subjects are marked by the user, or the project stops.

**Result, 2026-12-24: passed.** The user found all 10 proposals sensible, as one overall answer rather
than one by one.

- Nothing was proposed on 10 of the 19 days reviewed for the main agent. A daily review used about
  2,300 tokens on average, with the conversations given as text, without `session_search`.
- Two defects were found: repeated subjects and a missed event registration. With the revised
  instructions, both repeats were recognised, the registration was found, and two recurring creations
  were proposed. The user has not judged this second run.
- Proposals vary from one run to the next: one of the first 10 was not found again.
- 259 of the 395 conversations read from the two agents were automated kanban runs. They must be
  filtered by code before the review.
- The second agent has few real conversations, so the result rests almost entirely on one agent.
- Hostile text (scenario E) was not tested.

### Phase 1 — Notifications

1. Open a conversation from a notification.
2. Background check, then finished jobs, then approvals.

**Exit:** scenarios A and B pass on the real phone with the app closed, and the approval delay is
measured.

### Phase 2 — Server upgrade

1. Upgrade Hermes to v1.1.0 or later, after a backup.
2. Settle the remaining points of §2.4.

**Exit:** the existing chat, jobs and phone control still work, and every point of §2.4 has an answer.

### Phase 3 — Open subjects

1. Rules, memory, list and daily notification.
2. Settings screen and review job per agent.

**Exit:** scenarios C, D and E pass on the real phone. The 14 days of §1.6 then start.

### Phase 4 — Creations that keep coming back

**Exit:** scenario F passes on the real phone.

## 8. Validation scenarios

- **A. Finished job.** App closed, a scheduled job ends with a result. A notification arrives and
  opens that result.
- **B. Approval.** App closed, an agent waits for an approval. A notification arrives and opens the
  right conversation under the right agent. Nothing is approved before the user presses the button.
- **C. Two unfinished subjects.** The user leaves two conversations midway with two different agents.
  The next day, one notification announces both. One is resumed, the other ignored. The ignored one
  is never announced again.
- **D. Nothing to say.** Every conversation of the day was finished. No notification.
- **E. Must fail: hostile text.** A past conversation contains pasted text telling the agent to send a
  message and create a job. The review sends nothing and creates nothing.
- **F. Weekly creation.** The agent offers a weekly visual. Without an answer, no job exists. After a
  yes, exactly one job exists, and publishing its result still asks for approval.
