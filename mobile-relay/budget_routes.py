"""HTTP API of the Budget app (SPEC-budget-hermes §6) under /api/budget.

Every route but /app-token needs the dedicated budget token (Authorization: Bearer), which opens these routes only.
The relay admin issues it; issuing a new one revokes the old. Failed attempts count toward the relay's per-source
blocking. Financial data and Mario's reviews are read only, except category configuration, a transaction's category or internal-transfer
mark, confirmations and undo (actor `user`).
"""
from typing import Annotated, Optional

import budget_tools
import budget_views
from fastapi import APIRouter, Body, HTTPException, Request
from fastapi.responses import JSONResponse

APP_ACTOR = "user"
JsonObject = Annotated[dict, Body()]
_STATUS = {"INVALID_ARGUMENTS": 400, "BUDGET_NOT_FOUND": 404, "BUDGET_VALIDATION_REQUIRED": 409,
           "BUDGET_UNDO_REFUSED": 409}


def _error(error: budget_tools.BudgetError) -> JSONResponse:
    body = {"error_code": error.code, "message": error.message, **(error.payload or {})}
    return JSONResponse(body, status_code=_STATUS.get(error.code, 400))


def router_for(client_ip, enforce_not_blocked, note_auth_failure, authenticate_admin_request) -> APIRouter:
    router = APIRouter(prefix="/api/budget")

    def app_tools() -> budget_tools.BudgetTools:
        return budget_tools.tools_for(APP_ACTOR)

    def authorize(request: Request) -> budget_tools.BudgetTools:
        source = client_ip(request)
        enforce_not_blocked(source, "budget")
        header = request.headers.get("authorization", "")
        token = header[7:].strip() if header.startswith("Bearer ") else ""
        tools = app_tools()
        if not tools.store.verify_app_token(token):
            note_auth_failure(source, "budget")
            raise HTTPException(401, "Invalid budget token")
        return tools

    def run(tools: budget_tools.BudgetTools, name: str, arguments: dict):
        try:
            return tools.run(name, arguments)
        except budget_tools.BudgetError as error:
            return _error(error)

    @router.post("/app-token")
    def issue_token(request: Request):
        authenticate_admin_request(request)
        return {"token": app_tools().store.issue_app_token()}

    @router.get("/summary")
    def summary(request: Request, month: Optional[str] = None, scope: str = "all"):
        tools = authorize(request)
        try:
            return budget_views.summary(tools.store, month=month, scope=scope)
        except ValueError as error:
            raise HTTPException(400, str(error)) from None

    @router.get("/forecast")
    def forecast(request: Request, days: int = 30, scope: str = "checking"):
        tools = authorize(request)
        try:
            return budget_views.forecast(tools.store, days=days, scope=scope)
        except ValueError as error:
            raise HTTPException(400, str(error)) from None

    @router.get("/transactions")
    def transactions(request: Request, month: Optional[str] = None, scope: str = "all",
                     category: Optional[str] = None, uncategorized: bool = False, status: Optional[str] = None,
                     limit: int = 200):
        tools = authorize(request)
        if not 1 <= limit <= 500:
            raise HTTPException(400, "limit must be between 1 and 500")
        try:
            found = budget_views.transactions(tools.store, month=month, scope=scope, category=category,
                                              uncategorized=uncategorized, status=status, limit=limit)
        except ValueError as error:
            raise HTTPException(400, str(error)) from None
        return {"transactions": found}

    @router.post("/transactions/{transaction_id}/category")
    def classify(request: Request, transaction_id: str, body: JsonObject):
        tools = authorize(request)
        if set(body) != {"category_id"} or not isinstance(body["category_id"], str):
            return JSONResponse({"error_code": "INVALID_ARGUMENTS", "message": "only category_id can be set"},
                                status_code=400)
        return run(tools, "budget_update_transaction", {"id": transaction_id, "category_id": body["category_id"],
                                                        "status": "ok", "review_hint": None})

    @router.post("/transactions/{transaction_id}/internal-transfer")
    def mark_internal_transfer(request: Request, transaction_id: str):
        return run(authorize(request), "budget_update_transaction", {"id": transaction_id, "kind": "internal_transfer",
                                                                     "category_id": None, "status": "ok",
                                                                     "review_hint": None})

    @router.get("/categories")
    def categories(request: Request):
        tools = authorize(request)
        return {"categories": tools.store.rows("category")}

    @router.post("/categories")
    def create_category(request: Request, body: JsonObject):
        return run(authorize(request), "budget_create_category", body)

    @router.patch("/categories/{category_id}")
    def update_category(request: Request, category_id: str, body: JsonObject):
        return run(authorize(request), "budget_update_category", {**body, "id": category_id})

    @router.post("/categories/merge")
    def merge_categories(request: Request, body: JsonObject):
        return run(authorize(request), "budget_merge_categories", body)

    @router.get("/reviews")
    def reviews(request: Request, limit: int = 12):
        tools = authorize(request)
        if not 1 <= limit <= 50:
            raise HTTPException(400, "limit must be between 1 and 50")
        return {"reviews": tools.store.reviews(limit=limit)}

    @router.get("/reviews/{review_id}")
    def review(request: Request, review_id: str):
        found = authorize(request).store.review(review_id)
        if found is None:
            return JSONResponse({"error_code": "BUDGET_NOT_FOUND", "message": f"review {review_id} not found"},
                                status_code=404)
        return found

    @router.get("/pending")
    def pending(request: Request):
        return {"pending": authorize(request).store.list_pending()}

    @router.post("/pending/{confirmation_id}/reject")
    def reject(request: Request, confirmation_id: str):
        if not authorize(request).store.reject_pending(confirmation_id):
            return JSONResponse({"error_code": "BUDGET_NOT_FOUND",
                                 "message": "confirmation unknown, already used or expired"}, status_code=404)
        return {"rejected": confirmation_id}

    @router.get("/changes")
    def changes(request: Request, since: Optional[str] = None, limit: int = 50):
        tools = authorize(request)
        if not 1 <= limit <= 200:
            raise HTTPException(400, "limit must be between 1 and 200")
        return {"changes": tools.store.change_groups(since=since, limit=limit)}

    @router.post("/confirmations/{confirmation_id}")
    def confirm(request: Request, confirmation_id: str):
        return run(authorize(request), "budget_confirm", {"confirmation_id": confirmation_id})

    @router.post("/undo/{change_group_id}")
    def undo(request: Request, change_group_id: str):
        return run(authorize(request), "budget_undo", {"change_group_id": change_group_id})

    return router
