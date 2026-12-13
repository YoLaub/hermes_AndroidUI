# Hermes profile: tdah

The TDAH copilot's profile (spec: `app-tdah-hermes/SPEC-tdah-hermes.md`). Source of truth for the files deployed to
`/home/hermeswebui/.hermes/profiles/tdah/` on the VPS. Created 2026-12-13 for the stage-1 trial
(`app-tdah-hermes/STAGE1-existing-checks.md` §3).

## Profile settings (config.yaml, cloned from architecte)

- Created with `hermes profile create tdah --clone-from architecte --no-skills --no-alias`.
- `platform_toolsets` at creation: `cli` and `webui` = `[clarify]`; `api_server` and `cron` = `[]` (see below for the relay).
- `agent.disabled_toolsets`: every other built-in toolset (web, search, browser, camofox, terminal, file,
  code_execution, vision, video, image_gen, video_gen, x_search, moa, tts, skills, todo, memory, context_engine,
  session_search, delegation, cronjob, messaging, homeassistant, spotify, yuanbao, computer_use, kanban, catalog).
  Applied by the CLI, gateway and cron; **not** by the custom WebUI (see the stage-1 checks).
- `toolsets: []`, `memory.memory_enabled: false`.
- `mcp_servers.tdah`: `http://mobile-relay:8765/mcp` with `Authorization: Bearer <token>` (2026-12-13). The token's
  SHA-256 is in the relay's `profile_tokens` table (`database.register_profile_token("tdah", token)`, like `mario`);
  the token itself lives only in the profile's `config.yaml` on the VPS. The relay gives this profile the `tdah_*`
  tools only and refuses every other relay tool.
- `platform_toolsets`: `cli` and `webui` = `[clarify, tdah]` (the MCP server must be listed for the WebUI to load it).
- `workspace`: the profile's own `workspace/` (the clone pointed to architecte's; fixed).
- Write lists with a YAML tool, not `hermes config set key '[...]'`: on v0.15.1 that stores the list as a string,
  which Hermes then ignores (all tools back on) and, for `mcp_servers`, crashes `hermes tools list`.
- Model: `openai-codex`, own login required (`hermes -p tdah auth add openai-codex`), never a copy of another
  profile's `auth.json`.

## SOUL.md

`SOUL.md` here is the deployed one. The stage-1 trial version told the agent it had no tool except questions; once the
relay tools were added, the agent believed it and refused to use them. Keep SOUL.md in step with the tools.
