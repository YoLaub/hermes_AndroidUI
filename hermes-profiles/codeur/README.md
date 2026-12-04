# Hermes profile: codeur

TDD developer. Two modes: a one-shot project in a workspace folder (local git, no
GitHub), or a card from the `dev` kanban board, delivered through `gaston`, the only
profile with GitHub access. Source of truth for the files deployed to
`/home/hermeswebui/.hermes/profiles/codeur/` on the VPS.

## Files

- `SOUL.md`: persona, TDD discipline, the two modes, limits.
- `skills/code-propre/`: writing rules from the developer manual (naming, small
  functions, SOLID when useful, test pyramid, input/secret safety, structured logs).
- `skills/livraison-git/`: Conventional Commits, ~200-line PRs, and the hand-off card
  to `gaston` (push the branch, open the PR, never merge).

Both are deployed under `skills/software-development/`. Bundled Hermes skills also
installed: `software-development/{test-driven-development,systematic-debugging,
writing-plans,plan}` and `devops/kanban-worker`.

## Profile settings (config.yaml, cloned from architecte)

- `model`: `openai-codex` / `gpt-6.1-terra`, `agent.reasoning_effort: high`.
- `platform_toolsets.cli` and `.webui`: browser, clarify, code_execution, file, kanban,
  memory, session_search, skills, terminal, todo, vision, web.
- No MCP server, built-in memory, empty `.env`, no GitHub token.
- Codex auth: its own login (`hermes -p codeur auth add openai-codex`).
