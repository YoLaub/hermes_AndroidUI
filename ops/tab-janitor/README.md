# Tab janitor for the shared Hermes Chrome

`hermes-browser` is one Chrome shared by every Hermes profile, and agent-browser
attaches to an existing tab. One tab whose renderer stops answering makes every
profile's browser calls fail.

`tab_janitor.py` asks each page to run `Page.enable` (3 s limit). A page that
fails twice, 5 s apart, is closed through `/json/close/<id>`. If every page is
hung, a blank tab is opened first so one always stays open. Each closure is
logged with the tab's URL.

## Deployment (VPS host)

- `/opt/hermes-tab-janitor/tab_janitor.py`: copy of this script.
- `/opt/hermes-tab-janitor/run.sh`: runs it with `docker exec -i` in the current
  `hermes-agent-*` container, which has `websockets` and reaches `hermes-browser:9222`.
- `/etc/cron.d/hermes-tab-janitor`: every 5 minutes, under `flock`.
- Log: `/var/log/hermes-tab-janitor.log` (rotated by `/etc/logrotate.d/hermes-tab-janitor`).

After changing the script: `scp tab_janitor.py vps:/opt/hermes-tab-janitor/`.

## Tests

`python3 -m pytest ops/tab-janitor -q`
