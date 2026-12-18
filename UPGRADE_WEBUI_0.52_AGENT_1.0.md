# Production upgrade: WebUI v0.52.797 + Hermes Agent v1.0.4

Runbook for switching the Coolify service `u30pq0exm68ta2re4emuezws` from the fork based on
WebUI v0.51.92 + agent v0.15.1 to WebUI v0.52.797 + agent v1.0.4. Each step marked
**(go)** waits for an explicit go from the owner.

## What was verified, and what was not

Verified on a local staging copy of the production data (agent v1.0.4, WebUI image built from
branch `webui-upgrade-0.52.797`), driven from the phone with the app from the same branch:
chat and streaming, `/new`, `/goal`, `/stop`, an approval (denied), documents, profile switch
(John, Gaston), voice reply (`/api/voice/speak` + `/api/media`), a read-only CRM MCP call
(`ping`), the WebUI test suite inside the agent v1.0.4 image (105 passed).

Not verified, to check right after the switch (step 7):

- **Phone control** (MCP `mobile`, off in staging). Agent v1.0 no longer inlines an MCP
  screenshot in the tool result: it saves it under the profile and hands the model a
  `MEDIA:<path>` line to open with `vision_analyze`. One extra step for the model.
- **Gateways** (`gateway-john`, `gateway-gaston`, `gateway-mario`, Mario's Telegram). Not run in
  staging: the Telegram bot would have competed with production.
- **agent-memory provider** (archiviste, john, mario, phoneagent). Off in staging.

Behaviour changes to know:

- MCP tools are named `mcp__<server>__<tool>` (was `mcp_<server>_<tool>`) and sit behind
  `tool_search` / `tool_call` by default. The model finds them on its own (checked with the CRM).
- Tool results reach the model wrapped in `<untrusted_tool_result>`.
- The WebUI signs the `hermes_profile` cookie. **Apps older than commit `fecbb17` cannot chat
  with the new server** (409 on every chat): install the new app first (step 1).
- Existing app logins may be refused once (401): log out and back in.

## Values

| | Current (rollback) | New |
|---|---|---|
| Agent image (hermes-agent, gateways, browser-init) | `nousresearch/hermes-agent@sha256:2f1f2f1725e5dc9a61cf6a2dea5aca52a776ec4d022cb29679e6aa3ff303e77a` | `nousresearch/hermes-agent@sha256:d4d5a7ccb8970eb225a094b96e310c3ab72f7ce271d79e9c54e91b5e7bf2bd7b` (v1.0.4, amd64 + arm64) |
| `HERMES_WEBUI_VERSION` | `main@sha256:69cea024fa964655e639279e1a8bc57e404c83891e94f0220486677affff9ca2` | `sha-<commit>` published by CI (step 0) |

## Steps

0. **(go) Publish the image.** Merge `webui-upgrade-0.52.797` into `dev` and push `dev`. CI runs
   the tests and publishes `ghcr.io/yolaub/hermes-webui-custom:sha-<commit>` and `:dev`. Note
   the `sha-` tag. The dev → main PR follows the usual route; production uses the `sha-` tag
   meanwhile.

1. **Install the new app** on the phone (same branch). It still works with the current server:
   it falls back to the plain profile name, and the stop route already was `GET` there. Check one
   chat on production.

2. **(go) Stop the stack** in Coolify.

3. **(go) Back up** (about 7.7 GB, 74 GB free):

   ```sh
   V=/var/lib/docker/volumes; B=/root/backups/hermes-20261215; mkdir -p $B
   tar czf $B/hermes-home.tgz -C $V/u30pq0exm68ta2re4emuezws_hermes-home/_data .
   tar czf $B/hermes-workspace.tgz -C $V/u30pq0exm68ta2re4emuezws_hermes-workspace/_data .
   cp /data/coolify/services/u30pq0exm68ta2re4emuezws/docker-compose.yml $B/
   ```

4. **(go) Drop the agent code volume.** Docker only fills a named volume from the image when it
   is empty, so `hermes-agent-src` still holds v0.15.1 (checked) and would shadow the new image:

   ```sh
   U=u30pq0exm68ta2re4emuezws
   # A stopped container still holds the volume: remove the five (Coolify recreates them).
   docker rm hermes-webui-$U gateway-john-$U gateway-gaston-$U gateway-mario-$U hermes-agent-$U
   docker volume rm ${U}_hermes-agent-src
   ```

5. **(go) Migrate the session databases** with the new image, stack still stopped. Without it the
   WebUI fails on `no such table: resumable_subagents` (seen in staging):

   ```sh
   IMG=nousresearch/hermes-agent@sha256:d4d5a7ccb8970eb225a094b96e310c3ab72f7ce271d79e9c54e91b5e7bf2bd7b
   run() { docker run --rm --init --user 1000:1000 -e HERMES_HOME=/home/hermeswebui/.hermes \
     -e HOME=/home/hermeswebui/.hermes/home -v u30pq0exm68ta2re4emuezws_hermes-home:/home/hermeswebui/.hermes \
     --entrypoint /opt/hermes/.venv/bin/hermes $IMG "$@"; }
   run sessions optimize
   for p in $(ls /var/lib/docker/volumes/u30pq0exm68ta2re4emuezws_hermes-home/_data/profiles); do
     [ -f /var/lib/docker/volumes/u30pq0exm68ta2re4emuezws_hermes-home/_data/profiles/$p/state.db ] && run --profile $p sessions optimize
   done
   run --profile john sessions list | tail -3   # must list sessions, not "needs migration"
   ```

6. **(go) Deploy.** In Coolify's compose editor, replace the agent digest (four services) and set
   `HERMES_WEBUI_VERSION` to the `sha-` tag. Deploy, then read the logs of `hermes-webui` and the
   three gateways: no traceback, gateways connected.

7. **Check on the phone** (re-login if asked): a chat with John, `/stop`, an approval,
   **phone control** (a screenshot and one harmless tap), a Mario message on Telegram, a turn
   on a profile with agent-memory (John) and check the memory panel.

## Done on 2026-12-15

Switched at 22:10 UTC. Checked after the switch: John (chat, read-only CRM, agent-memory recall
and events), Mario (budget MCP, read-only), phone control (by the owner). The dead Codex pool
entry `openai-codex-oauth-2` (refresh token reused since September) was removed.
`hermes-agent` logs `s6-svscan: unable to chdir to /run/hermes-service` in a loop because the
compose removes `02-reconcile-profiles`; its gateway and cron scheduler run.

## Rollback

Stop the stack, then:

```sh
B=/root/backups/hermes-20261215; V=/var/lib/docker/volumes
rm -rf $V/u30pq0exm68ta2re4emuezws_hermes-home/_data/* $V/u30pq0exm68ta2re4emuezws_hermes-home/_data/.[!.]*
tar xzf $B/hermes-home.tgz -C $V/u30pq0exm68ta2re4emuezws_hermes-home/_data
docker volume rm u30pq0exm68ta2re4emuezws_hermes-agent-src
```

Put the "Current" values back in Coolify and deploy. The migrated databases cannot go back to
v0.15.1: the archive restores them as they were before step 5, so anything said to the agents
after the switch is lost. Keep the old app, or not: the new one works with both servers.
