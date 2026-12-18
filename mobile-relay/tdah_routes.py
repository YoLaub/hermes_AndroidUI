"""HTTP API of the TDAH app (SPEC-tdah-hermes §6) under /api/tdah.

Every route but /app-token needs the dedicated TDAH token (Authorization: Bearer), which opens these routes only.
The relay admin issues it; issuing a new one revokes the old. Failed attempts count toward the relay's per-source
blocking. The app reads; its only writes are the person's own triage of an item, undo (actor `user`), storing the file of
a photo drop, which the agent then records as a capture (issue #61), the person's own mission decisions: granting and
revoking an authorisation, verifying a result (issue #71), confirming or rejecting an action the agent froze beyond
a mission's limits (issue #70), reporting what the phone did with a confirmed appointment (issue #73): the relay
never writes the calendar, and from Now (issue #93) picking a day for an uncertain date and choosing one of the next
action's alternatives, and an idea project's mind map (issue #105): reading it, adding, renaming and removing nodes,
as the person. A triage queued offline carries the item's updated_at as read and is refused (409) if the item
changed since.
"""
from typing import Annotated, Optional

import tdah_photos
import tdah_tools
import tdah_views
from fastapi import APIRouter, Body, HTTPException, Request
from fastapi.responses import JSONResponse

APP_ACTOR = "user"
JsonObject = Annotated[dict, Body()]
_STATUS = {"INVALID_ARGUMENTS": 400, "TDAH_NOT_FOUND": 404, "TDAH_NOT_AUTHORISED": 403, "TDAH_UNDO_REFUSED": 409}
_TRIAGE_FIELDS = {"state", "reason", "postponed_until", "delegated_to", "expected_updated_at"}
_NODE_FIELDS = {"branch", "parent_id", "label"}
ORPHAN_PHOTO_SECONDS = 24 * 3600


def _error(error: tdah_tools.TdahError) -> JSONResponse:
    """The normalised error body; a write refused because its item changed since it was read is a conflict (409)."""
    body = {"error_code": error.code, "message": error.message, **(error.payload or {})}
    return JSONResponse(body, status_code=409 if body.get("changed") else _STATUS.get(error.code, 400))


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

    def run_app(tools: tdah_tools.TdahTools, name: str, arguments: dict):
        try:
            return tools.run_app(name, arguments)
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

    @router.get("/projects")
    def projects(request: Request, state: Optional[str] = None, kind: Optional[str] = None):
        filters = {k: v for k, v in {"state": state, "kind": kind}.items() if v is not None}
        return run(authorize(request), "tdah_list_projects", filters)

    @router.get("/projects/{project_id}")
    def project(request: Request, project_id: str):
        return run_app(authorize(request), "app_get_project", {"project_id": project_id})

    @router.get("/missions/{mission_id}")
    def mission(request: Request, mission_id: str):
        return run(authorize(request), "tdah_get_mission", {"mission_id": mission_id})

    @router.post("/missions/{mission_id}/authorisations")
    def grant(request: Request, mission_id: str, body: JsonObject):
        return run_app(authorize(request), "app_grant_authorisation", {**body, "mission_id": mission_id})

    @router.delete("/missions/{mission_id}/authorisations/{authorisation_id}")
    def revoke(request: Request, mission_id: str, authorisation_id: str):
        return run_app(authorize(request), "app_revoke_authorisation",
                       {"mission_id": mission_id, "authorisation_id": authorisation_id})

    @router.post("/missions/{mission_id}/verify")
    def verify(request: Request, mission_id: str, body: JsonObject):
        return run_app(authorize(request), "app_verify_result", {**body, "mission_id": mission_id})

    @router.post("/items/{item_id}/state")
    def set_state(request: Request, item_id: str, body: JsonObject):
        tools = authorize(request)
        if "state" not in body or not set(body) <= _TRIAGE_FIELDS:
            return JSONResponse({"error_code": "INVALID_ARGUMENTS",
                                 "message": "only state, reason, postponed_until, delegated_to and expected_updated_at can be set"}, status_code=400)
        arguments = {"id": item_id, "state": body["state"]}
        if body.get("reason") is not None:
            arguments["state_reason"] = body["reason"]
        if body.get("postponed_until") is not None:
            arguments["postponed_until"] = body["postponed_until"]
        if body.get("delegated_to") is not None:
            arguments["delegated_to"] = body["delegated_to"]
        if "expected_updated_at" not in body:
            return run(tools, "tdah_update_item", arguments)
        if not isinstance(body["expected_updated_at"], str):
            return JSONResponse({"error_code": "INVALID_ARGUMENTS",
                                 "message": "expected_updated_at is the item's updated_at as read"}, status_code=400)
        try:
            return tools.run_unless_changed("tdah_update_item", arguments, item_id, body["expected_updated_at"])
        except tdah_tools.TdahError as error:
            return _error(error)

    @router.post("/items/{item_id}/due")
    def set_due(request: Request, item_id: str, body: JsonObject):
        """The person picks a firm day for an uncertain date (spec §12.4): their words stay in due_hint."""
        tools = authorize(request)
        if set(body) != {"due_at"}:
            return JSONResponse({"error_code": "INVALID_ARGUMENTS", "message": "only due_at can be set"},
                                status_code=400)
        return run_app(tools, "app_set_due", {"item_id": item_id, "due_at": body["due_at"]})

    @router.post("/next-action/choose")
    def choose(request: Request, body: JsonObject):
        """The person makes one of the stored alternatives the next action (spec §12.4)."""
        return run_app(authorize(request), "app_choose_alternative", body)

    @router.get("/projects/{project_id}/map")
    def idea_map(request: Request, project_id: str):
        """An idea project's mind map, as the agent reads it (spec §12.5)."""
        return run_app(authorize(request), "app_get_idea_map", {"project_id": project_id})

    @router.post("/projects/{project_id}/map/nodes")
    def add_idea_node(request: Request, project_id: str, body: JsonObject):
        tools = authorize(request)
        if not set(body) <= _NODE_FIELDS:
            return JSONResponse({"error_code": "INVALID_ARGUMENTS",
                                 "message": "only branch, parent_id and label can be given"}, status_code=400)
        return run_app(tools, "app_add_idea_node", {**body, "project_id": project_id})

    @router.patch("/map/nodes/{node_id}")
    def rename_idea_node(request: Request, node_id: str, body: JsonObject):
        tools = authorize(request)
        if set(body) != {"label"}:
            return JSONResponse({"error_code": "INVALID_ARGUMENTS", "message": "only label can be set"},
                                status_code=400)
        return run_app(tools, "app_rename_idea_node", {"node_id": node_id, "label": body["label"]})

    @router.delete("/map/nodes/{node_id}")
    def remove_idea_node(request: Request, node_id: str):
        return run_app(authorize(request), "app_remove_idea_node", {"node_id": node_id})

    @router.get("/changes")
    def changes(request: Request, since: Optional[str] = None, limit: int = 50):
        tools = authorize(request)
        if not 1 <= limit <= 200:
            raise HTTPException(400, "limit must be between 1 and 200")
        return {"changes": tools.store.change_groups(since=since, limit=limit)}

    @router.post("/photos", status_code=201)
    async def store_photo(request: Request):
        """Stores the raw image body (Content-Type image/jpeg, image/png or image/webp) and returns its file_ref.
        Photos left without a drop for a day are deleted at the next upload."""
        tools = authorize(request)
        data = bytearray()
        async for chunk in request.stream():
            data.extend(chunk)
            if len(data) > tdah_photos.MAX_PHOTO_BYTES:
                return JSONResponse({"error_code": "INVALID_ARGUMENTS", "message": "photo larger than 10 MB"},
                                    status_code=413)
        try:
            ref = tools.photos.save(bytes(data), request.headers.get("content-type", ""))
        except tdah_photos.PhotoRejected as error:
            return JSONResponse({"error_code": "INVALID_ARGUMENTS", "message": str(error)}, status_code=400)
        referenced = {c["file_ref"] for c in tools.store.rows("capture", source="photo") if c["file_ref"]}
        tools.photos.purge_orphans(referenced | {ref}, ORPHAN_PHOTO_SECONDS)
        return {"file_ref": ref}

    @router.post("/undo/{change_group_id}")
    def undo(request: Request, change_group_id: str):
        return run(authorize(request), "tdah_undo", {"change_group_id": change_group_id})

    @router.get("/pending")
    def pending(request: Request):
        return {"pending": tdah_views.pending(authorize(request).store)}

    @router.post("/confirmations/{confirmation_id}")
    def confirm(request: Request, confirmation_id: str):
        return run_app(authorize(request), "app_confirm", {"confirmation_id": confirmation_id})

    @router.post("/calendar/{confirmation_id}/outcome")
    def calendar_outcome(request: Request, confirmation_id: str, body: JsonObject):
        """The phone reports what happened to a confirmed appointment it tried to write (issue #73)."""
        return run_app(authorize(request), "app_calendar_outcome", {**body, "confirmation_id": confirmation_id})

    @router.post("/calendar/{confirmation_id}/cancelled")
    def calendar_cancelled(request: Request, confirmation_id: str):
        """The person cancelled an appointment the phone created, and the phone deleted it."""
        return run_app(authorize(request), "app_calendar_cancelled", {"confirmation_id": confirmation_id})

    @router.post("/pending/{confirmation_id}/reject")
    def reject(request: Request, confirmation_id: str):
        if not authorize(request).store.reject_pending_action(confirmation_id):
            return JSONResponse({"error_code": "TDAH_NOT_FOUND",
                                 "message": "confirmation unknown, already used, rejected or expired"}, status_code=404)
        return {"rejected": confirmation_id}

    return router
