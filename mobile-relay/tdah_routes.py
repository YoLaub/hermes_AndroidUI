"""HTTP API of the TDAH app (SPEC-tdah-hermes §6) under /api/tdah.

Every route but /app-token needs the dedicated TDAH token (Authorization: Bearer), which opens these routes only.
The relay admin issues it; issuing a new one revokes the old. Failed attempts count toward the relay's per-source
blocking. The app reads; its only writes are the person's own triage of an item and undo (actor `user`).
"""
from typing import Annotated, Optional

import tdah_tools
import tdah_views
from fastapi import APIRouter, Body, HTTPException, Request
from fastapi.responses import JSONResponse

APP_ACTOR = "user"
JsonObject = Annotated[dict, Body()]
_STATUS = {"INVALID_ARGUMENTS": 400, "TDAH_NOT_FOUND": 404, "TDAH_UNDO_REFUSED": 409}
_TRIAGE_FIELDS = {"state", "reason", "postponed_until", "delegated_to"}


def _error(error: tdah_tools.TdahError) -> JSONResponse:
    body = {"error_code": error.code, "message": error.message, **(error.payload or {})}
    return JSONResponse(body, status_code=_STATUS.get(error.code, 400))


def router_for(client_ip, enforce_not_blocked, note_auth_failure, authenticate_admin_request) -> APIRouter:
    router = APIRouter(prefix="/api/tdah")

    def authorize(request: Request) -> tdah_tools.TdahTools:
        source = client_ip(request)
        enforce_not_blocked(source, "tdah")
        header = request.headers.get("authorization", "")
        token = header[7:].strip() if header.startswith("Bearer ") else ""
        tools = tdah_tools.tools_for(APP_ACTOR)
        if not tools.store.verify_app_token(token):
            note_auth_failure(source, "tdah")
            raise HTTPException(401, "Invalid tdah token")
        return tools

    def run(tools: tdah_tools.TdahTools, name: str, arguments: dict):
        try:
            return tools.run(name, arguments)
        except tdah_tools.TdahError as error:
            return _error(error)

    @router.post("/app-token")
    def issue_token(request: Request):
        authenticate_admin_request(request)
        return {"token": tdah_tools.tools_for(APP_ACTOR).store.issue_app_token()}

    @router.get("/home")
    def home(request: Request):
        return tdah_views.home(authorize(request).store)

    @router.get("/items")
    def items(request: Request, kind: Optional[str] = None, state: Optional[str] = None):
        filters = {k: v for k, v in {"kind": kind, "state": state}.items() if v is not None}
        return run(authorize(request), "tdah_list_items", filters)

    @router.get("/captures")
    def captures(request: Request, status: Optional[str] = None):
        return run(authorize(request), "tdah_list_captures", {} if status is None else {"status": status})

    @router.get("/groups")
    def groups(request: Request):
        return run(authorize(request), "tdah_list_groups", {})

    @router.post("/items/{item_id}/state")
    def set_state(request: Request, item_id: str, body: JsonObject):
        tools = authorize(request)
        if "state" not in body or not set(body) <= _TRIAGE_FIELDS:
            return JSONResponse({"error_code": "INVALID_ARGUMENTS",
                                 "message": "only state, reason, postponed_until and delegated_to can be set"}, status_code=400)
        arguments = {"id": item_id, "state": body["state"]}
        if body.get("reason") is not None:
            arguments["state_reason"] = body["reason"]
        if body.get("postponed_until") is not None:
            arguments["postponed_until"] = body["postponed_until"]
        if body.get("delegated_to") is not None:
            arguments["delegated_to"] = body["delegated_to"]
        return run(tools, "tdah_update_item", arguments)

    @router.get("/changes")
    def changes(request: Request, since: Optional[str] = None, limit: int = 50):
        tools = authorize(request)
        if not 1 <= limit <= 200:
            raise HTTPException(400, "limit must be between 1 and 200")
        return {"changes": tools.store.change_groups(since=since, limit=limit)}

    @router.post("/undo/{change_group_id}")
    def undo(request: Request, change_group_id: str):
        return run(authorize(request), "tdah_undo", {"change_group_id": change_group_id})

    return router
