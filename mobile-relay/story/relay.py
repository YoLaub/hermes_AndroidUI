"""Atelier on the relay: /api/story/*, behind a dedicated token (SPEC-ecriture-hermes §5.2, §6).

The relay also carries mobile control, Budget and TDAH: whatever fails here must stay here. The caller is identified
before the body is read. Errors carry a code of the spec (§6.1) and never the text of a story.
"""
import json
import logging
import os
import sqlite3
import threading
from typing import Any, Callable, Optional

from fastapi import APIRouter, FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse
from starlette.concurrency import run_in_threadpool

from story.gateway import HermesGateway
from story.service import Busy, Invalid, StoryService
from story.store import NotFound, StoryStore, UndoRefused

PREFIX = "/api/story"
MAX_BODY_BYTES = 256 * 1024
logger = logging.getLogger("story")
_services: dict[str, StoryService] = {}
_opening = threading.Lock()


def agent() -> Callable[[dict], str]:
    return HermesGateway.from_environment(os.environ)


def service() -> StoryService:
    """The service on the file named by STORY_DB_PATH, opened at first use, one instance per path."""
    path = os.environ.get("STORY_DB_PATH", "/data/stories.db")
    with _opening:
        if path not in _services:
            opened = StoryService(StoryStore(path), agent(), os.environ.get("STORY_HERMES_MODEL", "").strip() or None)
            opened.recover()
            _services[path] = opened
        return _services[path]


def purge() -> int:
    """Hourly, with the relay's other purges. The day's copy comes first: it must not depend on the purge."""
    store = service().store
    store.backup(os.path.join(os.path.dirname(store.path), "story-backups"))
    return store.purge_change_log()


def _error(status: int, code: str, message: str) -> JSONResponse:
    return JSONResponse({"error_code": code, "message": message}, status_code=status)


async def _body(request: Request, allowed: Optional[set]) -> dict:
    """The JSON object sent, with known fields only; `allowed` None leaves the check to the service."""
    data = bytearray()
    async for chunk in request.stream():
        data.extend(chunk)
        if len(data) > MAX_BODY_BYTES:
            raise Invalid("request too large")
    try:
        body = json.loads(data)
    except (ValueError, RecursionError):
        raise Invalid("a JSON object is expected") from None
    if not isinstance(body, dict):
        raise Invalid("a JSON object is expected")
    if allowed is not None and not set(body) <= allowed:
        raise Invalid("only these fields are expected: " + ", ".join(sorted(allowed)))
    client_id = body.get("client_id")
    if client_id is not None and (not isinstance(client_id, str) or not 0 < len(client_id) <= 100):
        raise Invalid("client_id: text of 100 characters at most expected")
    return body


def _file(s: StoryService, p: dict, b: dict) -> dict:
    if "story_id" not in b or not isinstance(b["story_id"], (str, type(None))):
        raise Invalid("story_id: a story, or null for a new one")
    return s.file_drop(p["drop_id"], b["story_id"])


def _decide(s: StoryService, p: dict, b: dict) -> dict:
    if type(b.get("accepted")) is not bool or not isinstance(b.get("edits"), (dict, type(None))):
        raise Invalid("accepted: true or false expected; edits: an object")
    return s.decide(p["story_id"], p["proposal_id"], b["accepted"], b.get("edits"))


def _link(s: StoryService, p: dict, b: dict) -> dict:
    if not isinstance(b.get("scene_id"), str):
        raise Invalid("scene_id: a scene of the plan expected")
    return s.link(p["story_id"], b.get("to"), b["scene_id"])


def _idea(drop: dict) -> dict:
    return {"id": drop["id"], "text": drop["raw_text"], "source": drop["source"], "created_at": drop["created_at"],
            "story_id": drop["story_id"]}


def _done(_result: Any) -> dict:
    return {"done": True}


_ONE = "/stories/{story_id}"
# method, path, fields of the body (None: no body, "any": checked by the service), what it does, status
_ROUTES = [
    ("GET", "/ideas", None, lambda s, p, b: {"ideas": [_idea(d) for d in s.inbox()]}, 200),
    ("POST", "/ideas", {"text", "source", "client_id"},
     lambda s, p, b: _idea(s.drop(b.get("text"), b.get("source"), b.get("client_id"))), 201),
    ("POST", "/ideas/{drop_id}/file", {"story_id"}, _file, 200),
    ("GET", "/stories", None, lambda s, p, b: {"stories": s.stories()}, 200),
    ("GET", _ONE, None, lambda s, p, b: s.notebook(p["story_id"]), 200),
    ("GET", _ONE + "/export/{support}", None, lambda s, p, b: s.export(p["story_id"], p["support"]), 200),
    ("PATCH", _ONE, "any", lambda s, p, b: s.update_story(p["story_id"], b), 200),
    ("DELETE", _ONE, None, lambda s, p, b: _done(s.delete_story(p["story_id"])), 200),
    ("POST", _ONE + "/undo/{group}", None, lambda s, p, b: _done(s.undo(p["story_id"], p["group"])), 200),
    ("POST", _ONE + "/turns", {"text", "client_id"},
     lambda s, p, b: s.say(p["story_id"], b.get("text"), b.get("client_id")), 202),
    ("POST", _ONE + "/turns/{turn_id}/retry", None, lambda s, p, b: s.retry(p["story_id"], p["turn_id"]), 202),
    ("POST", _ONE + "/revisions", {"text", "client_id"},
     lambda s, p, b: s.revise(p["story_id"], b.get("text"), b.get("client_id")), 202),
    ("POST", _ONE + "/revisions/{revision_id}", {"apply"},
     lambda s, p, b: s.apply_revision(p["story_id"], p["revision_id"], b.get("apply")), 200),
    ("POST", _ONE + "/revisions/{revision_id}/retry", None,
     lambda s, p, b: s.retry_revision(p["story_id"], p["revision_id"]), 202),
    ("POST", _ONE + "/proposals/{proposal_id}", {"accepted", "edits"}, _decide, 200),
    ("POST", _ONE + "/entries", "any", lambda s, p, b: s.save_entry(p["story_id"], None, b), 201),
    ("PATCH", _ONE + "/entries/{entry_id}", "any", lambda s, p, b: s.save_entry(p["story_id"], p["entry_id"], b), 200),
    ("DELETE", _ONE + "/entries/{entry_id}", None, lambda s, p, b: s.remove(p["story_id"], "entry", p["entry_id"]), 200),
    ("POST", _ONE + "/scenes", "any", lambda s, p, b: s.save_scene(p["story_id"], None, b), 201),
    ("POST", _ONE + "/sheets", "any", lambda s, p, b: s.save_sheet(p["story_id"], None, b), 201),
    ("PATCH", _ONE + "/sheets/{sheet_id}", "any", lambda s, p, b: s.save_sheet(p["story_id"], p["sheet_id"], b), 200),
    ("DELETE", _ONE + "/sheets/{sheet_id}", None, lambda s, p, b: s.remove(p["story_id"], "sheet", p["sheet_id"]), 200),
    ("POST", _ONE + "/links", {"to", "scene_id"}, _link, 200),
    ("PUT", _ONE + "/scenes/order", {"ids"}, lambda s, p, b: s.reorder(p["story_id"], b.get("ids")), 200),
    ("PATCH", _ONE + "/scenes/{scene_id}", "any", lambda s, p, b: s.save_scene(p["story_id"], p["scene_id"], b), 200),
    ("DELETE", _ONE + "/scenes/{scene_id}", None, lambda s, p, b: s.remove(p["story_id"], "plan_node", p["scene_id"]), 200),
]


def install(app: FastAPI, client_ip, enforce_not_blocked, note_auth_failure, authenticate_admin_request) -> None:
    router = APIRouter(prefix=PREFIX)

    def identify(request: Request) -> StoryService:
        source = client_ip(request)
        enforce_not_blocked(source, "story")
        header = request.headers.get("authorization", "")
        opened = service()
        if not opened.store.verify_app_token(header[7:].strip() if header.startswith("Bearer ") else ""):
            note_auth_failure(source, "story")
            raise HTTPException(401, "Invalid story token")
        return opened

    @router.post("/app-token")
    def issue_token(request: Request):
        authenticate_admin_request(request)
        return {"token": service().store.issue_app_token()}

    def endpoint(fields, action, status: int):
        async def handle(request: Request):
            try:
                opened = await run_in_threadpool(identify, request)
                body = await _body(request, None if fields == "any" else fields) if fields else {}
                result = await run_in_threadpool(action, opened, request.path_params, body)
                return JSONResponse(result, status_code=status)
            except Invalid as error:
                return _error(400, "INVALID_ARGUMENTS", str(error))
            except NotFound as error:
                return _error(404, "STORY_NOT_FOUND", f"unknown {error}")
            except Busy:
                return _error(409, "STORY_BUSY", "the agent is already answering in this story")
            except UndoRefused as error:
                return _error(409, "STORY_UNDO_REFUSED", str(error))
            except (sqlite3.Error, OSError) as error:  # our fault, not the caller's
                logger.error("event=story_store_unavailable cause=%s", type(error).__name__)
                return _error(503, "STORY_UNAVAILABLE", "stories cannot be read for now")
        return handle

    for method, path, fields, action, status in _ROUTES:
        router.add_api_route(path, endpoint(fields, action, status), methods=[method])
    app.include_router(router)
