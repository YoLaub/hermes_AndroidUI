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
- **Hermes upgrades add tools: check after each one.** The upgrade to Hermes v1.0.4 (2026-12-15) added `connections`
  (`manage_connections`: install, enable and authorise new MCP servers) to `platform_toolsets.cli` and `.webui`, and
  installed and enabled the plugin `hermes-mobile-app-connector` (toolset `mobile_device`: 16 phone tools, calendar,
  alarms, reminders, contacts, location, health). Both bypass the relay's check. Fixed 2026-12-16 (#72): `connections`
  removed from both platforms and added to `agent.disabled_toolsets`; the plugin disabled for this profile
  (`hermes -p tdah plugins disable hermes-mobile-app-connector`). Backup: `config.yaml.bak-before-72`. The other
  plugins stay: `google` is a model provider, `qqbot` and `weixin` are unconfigured messaging platforms, none has tools.
  After any upgrade run `hermes -p tdah tools list`: only `clarify` enabled, no plugin toolset, MCP `tdah`.
- **Keep `web` and `search` in `agent.disabled_toolsets`.** With the `openai-codex` model, enabling `search` gives the
  agent the provider's hosted `web.run`, which opens any page, not just search results (tried and reverted
  2026-12-16, spec §12.3).
- `workspace`: the profile's own `workspace/` (the clone pointed to architecte's; fixed).
- Write lists with a YAML tool, not `hermes config set key '[...]'`: on v0.15.1 that stores the list as a string,
  which Hermes then ignores (all tools back on) and, for `mcp_servers`, crashes `hermes tools list`.
- Model: `openai-codex`, own login required (`hermes -p tdah auth add openai-codex`), never a copy of another
  profile's `auth.json`.

## SOUL.md

`SOUL.md` here is the deployed one. The stage-1 trial version told the agent it had no tool except questions; once the
relay tools were added, the agent believed it and refused to use them. Keep SOUL.md in step with the tools.
