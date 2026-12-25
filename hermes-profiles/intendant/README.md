# Hermes profile: intendant

The kitchen steward behind the Gaston app (`app-gaston-hermes/`). It plans meals, writes recipes, draws up shopping lists
and reads receipts for the relay. Source of truth for `SOUL.md` in `/home/hermeswebui/.hermes/profiles/intendant/` on
the VPS. Deployed on 2026-12-25 (Hermes v1.0.4, `openai-codex`, the default profile's login).

First check from the relay's container: no toolset enabled, a household rule respected against the request, a printed test
receipt read, and its key refused by another profile (401).

## Why its own profile

- The `gaston` profile has tools, a GitHub login and memories. This one has none: a receipt or a recipe holding hidden
  instructions finds nothing to use.
- It gets its own API key, which opens this profile only.

## Why everything is in SOUL.md

The relay calls the profile without any tool, and an agent without tools cannot open a skill. `SOUL.md` is always read.
The exact output formats stay in the relay (`mobile-relay/gaston/reasoning/hermes.py`), next to the code that checks them.

## The household's rules are private

This repository is public. `SOUL.md` ends with an empty section, « Règles du foyer »; the rules are added on the server
only, from a private `regles-foyer.md` kept in the profile's folder:

```bash
cat SOUL.public.md regles-foyer.md > SOUL.md
```

## Profile settings

- Cloned from `ecrivain`, then `skills/` and `memories/` emptied (`--no-skills` is refused with `--clone-from`). The clone
  also copies the default profile's API keys into `.env`: replace the whole file.
- As in `ecrivain`: `platform_toolsets.api_server` empty, `memory.memory_enabled` and
  `memory.user_profile_enabled` set to `false`, own `workspace`, every plugin off except the `google` model provider, no messaging channel.
- `API_SERVER_KEY` in the profile's `.env`: a new value, also stored in `/data/secrets/gaston_hermes.key` for the relay.
- The model must read pictures (receipts).
- After any Hermes upgrade: `GET /p/intendant/v1/toolsets` must show no enabled toolset.

## Inspiration

Ideas, not text, from MIT-licensed skills found on skills.sh: `dedinc/chef-agentic-skills` (dish templates, substitution by
role), `cooklang/cooklang-skills` (perishables early, planned leftovers), `jayrha/agent-skills` (quantities summed and
written as one buys them), `lyndonkl/claude` (a visual cue next to each duration).
