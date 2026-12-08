"""Close hung tabs in the shared Hermes Chrome (hermes-browser).

agent-browser attaches to an existing tab, so a single tab whose renderer
stopped answering makes every profile's browser calls fail. This script asks
each page target to run Page.enable; a page that fails twice, a few seconds
apart, is closed. At least one tab is always left open.

Runs inside the hermes-agent container (it has `websockets`), started by a
host cron: see README.md.
"""

import asyncio
import json
import os
import sys
import time
import urllib.request

CDP_URL = os.environ.get("CDP_URL", "http://hermes-browser:9222")
PROBE_TIMEOUT = 3.0
RETRY_DELAY = 5.0


def plan_cleanup(page_ids, unresponsive):
    """Return (ids to close, whether to open a blank tab first)."""
    close = [pid for pid in page_ids if pid in unresponsive]
    open_blank = bool(close) and len(close) == len(page_ids)
    return close, open_blank


def _http(path, method="GET"):
    req = urllib.request.Request(CDP_URL + path, method=method)
    with urllib.request.urlopen(req, timeout=5) as resp:
        return resp.read().decode()


def _pages():
    targets = json.loads(_http("/json/list"))
    return [t for t in targets if t.get("type") == "page"]


async def _answers(ws_url):
    import websockets

    try:
        async with asyncio.timeout(PROBE_TIMEOUT):
            async with websockets.connect(ws_url, max_size=None) as ws:
                await ws.send(json.dumps({"id": 1, "method": "Page.enable"}))
                while True:
                    if json.loads(await ws.recv()).get("id") == 1:
                        return True
    except Exception:
        return False


async def _failing(pages):
    results = await asyncio.gather(*(_answers(p["webSocketDebuggerUrl"]) for p in pages))
    return {p["id"] for p, ok in zip(pages, results, strict=True) if not ok}


def _log(msg):
    print(time.strftime("%Y-%m-%dT%H:%M:%S"), msg, flush=True)


def main():
    pages = _pages()
    failing = asyncio.run(_failing(pages))
    if not failing:
        return 0
    time.sleep(RETRY_DELAY)
    pages = _pages()
    again = asyncio.run(_failing([p for p in pages if p["id"] in failing]))
    close, open_blank = plan_cleanup([p["id"] for p in pages], again)
    if open_blank:
        _http("/json/new?about:blank", method="PUT")
        _log("opened a blank tab so one stays open")
    by_id = {p["id"]: p for p in pages}
    for pid in close:
        _http("/json/close/" + pid)
        _log(f"closed hung tab {pid} {by_id[pid].get('url', '')[:120]}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
