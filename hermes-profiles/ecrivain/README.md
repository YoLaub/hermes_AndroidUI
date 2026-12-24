# Hermes profile: ecrivain

Writing partner: takes a raw subject from Yoann, develops it with him into an episode
sheet, and exports the validated sheet to his film-creation workflow. The export format is
a draft (v0) inferred from one test file; the test series in it is not a reference and no
series is preloaded. Source of truth for the
files that would be deployed to `/home/hermeswebui/.hermes/profiles/ecrivain/` on the
VPS. Deployed 2026-12-18 (clone of `architecte`, emptied `.env`, own `workspace`, skills under `skills/creative/`).

## Files

- `SOUL.md`: persona, method, limits.
- `skills/developper-idee/`: subject → angles → closed questions → episode sheet.
- `skills/atelier-histoire/`: idea without a format → core, format, plan scene by scene, for the writing app
  (`app-ecriture-hermes/`). Tested on invented stories, **not deployed**.
- `skills/bible-serie/`: per-series bible (tone, characters, voices, sets, running gags),
  starting from the empty `references/bible-modele.md`.
- `skills/export-workflow/`: validated sheet → workflow JSON. All format knowledge lives in
  `references/schema-v0.md`, so a format change touches one file.

## Working files (profile workspace, not in this repo)

`series/<serie>/bible.md`, `episodes/<serie>/<slug>.md`, `exports/<serie>/<slug>.json`.

## Profile settings (to decide at deploy)

- Clone from `architecte` (same lightweight toolset), then empty `.env`, set `workspace`
  to the profile's own folder, no messaging channel. No terminal needed: the profile only
  writes files.
- Model and Codex auth: `_à décider_` (own login).
- Skills go under `skills/creative/`; `chown -R 1000:1000` the copied files.
- Open questions at the end of `skills/export-workflow/references/schema-v0.md` (why the first line starts at 5/24 s or 22/24 s,
  which extra `action` values are allowed).
