# TDAH copilot — retrospectives

## Milestone "Daily v1" (closed 2026-12-15)

14 issues (#54 to #66, #91), 17 PRs into `dev`, released to `main` in #102.

### What shipped

- CI runs the `:tdah` unit tests and debug build (#54).
- One receipt per capture, with its items (#55).
- Next-action rules for the agent, with firm weekday dates (#56, spec §12.1).
- Delegate, Group (relay and app), voice capture without keeping audio (#57 to #60).
- Photo drops: the relay stores the photo, the agent reads it, undo deletes it (#61, spec §12.2).
- Offline capture through a persisted outbox, and its follow-ups (#62, #91).
- Unavailable banner and readable cache (#63), embedded fonts (#64).
- Mock-up conformity pass in four batches (#65).
- Scenario 1 "Vide-tête" run on the phone against production: partial on run 1, pass on run 2 after the next-action rules (#66).

### What worked

- One fresh compliance agent per PR, in a detached worktree, found real defects every time
  it was used on a non-trivial change (for #61: a second turn starting during upload, a
  false "sent" toast, undo deleting a photo shared by two drops). Each fix came with a test.
- Splitting the mock-up pass (#65) into four batches kept each PR reviewable.
- Scenario runs on the real phone, with relay snapshots before and after, proved more than
  unit tests could: they caught the agent's next-action behaviour that led to #56.
- Ending each production test by undoing and comparing the relay byte for byte with the
  starting snapshot left no test data behind.

### What went wrong

- Real item titles from a phone run ended up in a scenario document in this public repo.
  They were replaced and the commits squashed before the push. Phone evidence (JSON,
  screenshots) now stays outside the repo.
- Screenshots taken by mistake during phone automation showed the home screen, the mail
  inbox and the gallery picker; they were deleted at once. Screenshots are only taken
  on the app's own screens now.
- `uiautomator` lookups that matched an empty `text` before a `content-desc` returned no
  coordinates; a tap without coordinates left the app. Lookups now parse each node.
- `main` was not updated during the milestone, so production ran an old relay while the
  `SOUL.md` had been copied by hand. A release to `main` should come with each change that
  needs a redeploy.

### Open after this milestone

- Should a triage request propose before it applies? On scenario 1 the agent applied
  undoable changes when asked what it proposed.
- A photo sent without words reaches the agent as « Photo déposée », which it keeps in
  `raw_text` as if the person had written it.
- Showing a photo again in the app (spec §12.2).
