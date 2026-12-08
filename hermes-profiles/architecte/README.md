# Hermes profile: architecte

Scoping partner: turns a product idea into a `cdc.md` (specification), then splits it
into work items. Source of truth for the files deployed to
`/home/hermeswebui/.hermes/profiles/architecte/` on the VPS.

## Files

- `SOUL.md`: persona, standing principles (KISS, YAGNI, DRY with restraint), limits.
- `skills/brainstorm-cdc/`: idea → `cdc.md` (diverge, lock decisions with `clarify`, write).
  Deployed under `skills/productivity/`.
- `skills/choix-architecture/`: decide architecture, storage or a design pattern.
- `skills/decoupage-taches/`: validated CDC → vertical, INVEST work items.

The rules come from the team's developer manual; the parts aimed at whoever writes
code (naming, SOLID definitions, commit conventions, review etiquette) were left out.

Third-party skills also installed on the profile, copied from `gaston`:
`creative/{creative-ideation,excalidraw,architecture-diagram}`, `research/{llm-wiki,arxiv}`,
`devops/{kanban-worker,kanban-orchestrator}`.

## Profile settings (config.yaml, cloned from phoneagent)

- `model`: `openai-codex` / `gpt-6.1-terra`, `agent.reasoning_effort: high`.
- `platform_toolsets.cli` and `.webui`: browser, clarify, file, kanban, memory,
  session_search, skills, todo, vision, web. `api_server`: browser, web, kanban.
  No terminal, messaging, cronjob or computer_use.
- `toolsets: [hermes-cli, kanban]`: the top-level key is what makes Hermes expose the kanban
  tools outside a dispatcher-spawned worker; `platform_toolsets` alone is not enough.
- `mcp_servers: {}` (no mobile relay).
- `memory.provider: ""` (built-in memory; no agent-memory token issued for this profile).
- Codex auth: its own login (`hermes -p architecte auth add openai-codex`), never a copy
  of another profile's `auth.json`.

## Deploy

Copy `SOUL.md` to the profile root and each skill folder to `skills/productivity/`,
then `chown -R 1000:1000` the copied files.
