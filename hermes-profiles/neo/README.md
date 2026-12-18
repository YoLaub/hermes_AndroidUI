# Hermes profile: neo

Security auditor for client engagements. Two phases: a free passive audit of a public
URL, then a paid intrusive audit only after the client signs a written authorization.
Source of truth for the files deployed to `/home/hermeswebui/.hermes/profiles/neo/`
on the VPS.

## Files

- `SOUL.md`: persona, the passive/intrusive split, limits.
- `skills/audit-passif/`: public-only checks (HTTP GET like a browser, TLS, DNS,
  email auth, public sources) and the sales-ready report template.
- `skills/audit-intrusif/`: refuses to start without a signed scope file; scope file
  example and authorization letter template.

## Engagement data

Client files live outside this repo, on the profile volume:
`engagements/<client>/{scope.yaml,notes.md,report.md}`. Never commit them.

## Profile settings (deployed 2026-12-18)

- Cloned from `architecte` (`hermes profile create neo --clone-from architecte`), then
  `.env` emptied (the clone copies the default profile's API keys), `workspace` set to
  the profile's own folder, `mobile_device` removed, `terminal` added to `cli` and `webui`.
  Kanban is kept on purpose. No messaging channel.
- `terminal.backend: ssh` to `neo-box`, a separate service of the Coolify compose
  (`TERMINAL_SSH_HOST/USER/KEY` in the profile `.env`, key in `ssh/neo_box`). Commands
  never run in the Hermes containers, so they see none of their API keys or volumes.
- `neo-box` isolation: Coolify attaches every service of a compose to the project network
  and to `coolify`, whatever `networks:` says, so a dedicated Docker network does not
  isolate. The service therefore drops all outbound traffic to private ranges and to the
  VPS's own public IP with `iptables` before starting `sshd` (it stops if a rule fails).
  The agent user cannot flush them. The block list comes from the compose variables
  `NEO_BOX_BLOCKED_IPS` and `NEO_BOX_BLOCKED_IPS6`.
- `neo-box` also needs `bash` and GNU `tar` (Hermes' ssh backend fails on Alpine's `sh`
  and BusyBox `tar`), and the WebUI's workspace path created inside it, because the
  WebUI makes it the working directory of every command.
- Intrusive tooling (nmap and similar): `_à décider_`. Recommended: a separate small
  server (own IP to name in the signed scope), reached the same way by changing the SSH
  host. The `scope.yaml` gate is a prompt rule, not a technical guarantee.
- Still to do by Yoann: `hermes -p neo auth add openai-codex` (until then the profile uses
  the default profile's login), then restart the gateway so the profile is served.

## Deploy

Copy `SOUL.md` to the profile root and each skill folder to `skills/security/`,
then `chown -R 1000:1000` the copied files.
