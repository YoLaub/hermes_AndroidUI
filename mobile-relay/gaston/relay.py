"""How the relay hosts Gaston: access, background worker, purge (SPEC-gaston-hermes §2-3).

The relay also carries mobile control, Budget and TDAH: whatever fails here must stay here.
"""
import asyncio
import logging
import os
import sqlite3
import threading
from collections.abc import Callable
from datetime import date, datetime, timezone
from pathlib import Path

from fastapi import APIRouter, FastAPI, HTTPException, Request
from fastapi.exception_handlers import request_validation_exception_handler
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field
from starlette.concurrency import run_in_threadpool

from gaston.api.proposals import inventory_store
from gaston.app_routes import family_router
from gaston.domain.intents import Proposal
from gaston.domain.principals import ParentPrincipal
from gaston.security.receipt_upload_limit import ReceiptUploadLimitMiddleware
from gaston.services.backup import daily_backup
from gaston.services.devices import SQLiteDeviceStore
from gaston.services.dish_drawings import draw_next_dish
from gaston.services.family_context import (
    bounded_confirmed_menu,
    bounded_excluded_recipe_names,
    bounded_inventory,
)
from gaston.services.gestures import gesture_store
from gaston.services.lazy import LazyStore, database_path
from gaston.services.notifications import (
    dispatch_pending_validation,
    notify_weekly_planning_failed,
)
from gaston.services.parent_tokens import TooManyParents, parent_token_store
from gaston.services.proposals import proposal_store
from gaston.services.reasoning import GastonReasoningClient, HermesSettings
from gaston.services.stock_suggestions import suggest_low_stock
from gaston.services.weekly_planning_jobs import (
    WeeklyPlanningJobWorker,
    run_worker_loop,
    weekly_planning_job_store,
)

PREFIX = "/api/gaston"
_ADMIN_PATH = f"{PREFIX}/parent-tokens"
logger = logging.getLogger("gaston.relay")
_device_store = LazyStore(SQLiteDeviceStore)


class ParentGate:
    """Identify the parent before anything reads the request body.

    FastAPI parses a body before it runs dependencies: checked there, a stranger could still make the relay swallow
    uploads. Routes stay closed by themselves (`require_parent`) if a request ever gets past this gate.
    """

    def __init__(self, app, client_ip, enforce_not_blocked, note_auth_failure) -> None:
        self.app = app
        self._client_ip = client_ip
        self._enforce_not_blocked = enforce_not_blocked
        self._note_auth_failure = note_auth_failure

    async def __call__(self, scope, receive, send) -> None:
        path = scope.get("path", "")
        if (scope["type"] != "http" or not path.startswith(PREFIX + "/")
                or path == _ADMIN_PATH or path.startswith(_ADMIN_PATH + "/")):
            await self.app(scope, receive, send)
            return
        request = Request(scope)
        try:
            request.state.gaston_parent = await run_in_threadpool(self._identify, request)
        except HTTPException as error:
            response = JSONResponse({"detail": error.detail}, status_code=error.status_code, headers=error.headers)
            await response(scope, receive, send)
            return
        await self.app(scope, receive, send)

    def _identify(self, request: Request) -> ParentPrincipal:
        source = self._client_ip(request)
        self._enforce_not_blocked(source, "gaston")
        header = request.headers.get("authorization", "")
        token = header[7:].strip() if header.startswith("Bearer ") else ""
        try:
            parent_id = parent_token_store.verify(token) if token else None
        except (sqlite3.Error, OSError) as error:  # our fault, not a wrong token
            logger.error("event=gaston_store_unavailable cause=%s", type(error).__name__)
            raise HTTPException(503, "Gaston is unavailable") from error
        if parent_id is None:
            self._note_auth_failure(source, "gaston")
            raise HTTPException(401, "Invalid parent token")
        return ParentPrincipal(parent_id)


class ParentTokenRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    parent_id: str = Field(min_length=1, max_length=128)


def _admin_router(authenticate_admin_request) -> APIRouter:
    router = APIRouter(prefix=_ADMIN_PATH)

    @router.post("")
    def issue(request: Request, body: ParentTokenRequest) -> dict[str, str]:
        authenticate_admin_request(request)
        try:
            return {"parent_id": body.parent_id, "token": parent_token_store.issue(body.parent_id)}
        except TooManyParents as error:
            raise HTTPException(409, str(error)) from error

    @router.delete("/{parent_id}", status_code=204)
    def revoke(request: Request, parent_id: str) -> None:
        authenticate_admin_request(request)
        # Devices first: if this fails half-way, the admin sees an error and repeats a call that still has work to do.
        _device_store.forget_parent(parent_id=parent_id)
        if not parent_token_store.revoke(parent_id):
            raise HTTPException(404, "no active token for this parent")

    return router


def install(app: FastAPI, client_ip, enforce_not_blocked, note_auth_failure, authenticate_admin_request) -> None:
    app.include_router(_admin_router(authenticate_admin_request))
    app.include_router(family_router, prefix=PREFIX)
    app.add_middleware(ReceiptUploadLimitMiddleware)
    app.add_middleware(ParentGate, client_ip=client_ip, enforce_not_blocked=enforce_not_blocked,
                       note_auth_failure=note_auth_failure)  # added last: runs first

    @app.exception_handler(RequestValidationError)
    async def log_rejected_body(request: Request, error: RequestValidationError):
        """Name the rejected fields of a family request, never their value. The answer itself is unchanged."""
        if request.url.path.startswith(PREFIX + "/"):
            logger.warning("event=request_validation_failed path=%s errors=%s", request.url.path,
                           [{"loc": item["loc"], "type": item["type"]} for item in error.errors()])
        return await request_validation_exception_handler(request, error)


def purge() -> int:
    """Hourly, with the relay's other purges. The day's copy comes first: it must not depend on the purge."""
    daily_backup(Path(database_path()), now=datetime.now(timezone.utc))
    return gesture_store.purge()


def _weekly_family_context(_requester_parent_id: str, week_start: date) -> dict[str, object]:
    """The shared family state when the job runs, bounded: Gaston's contract rejects a request that overflows."""
    confirmations = proposal_store.list_confirmations()
    already_seen = [proposal for proposal, _confirmed_by in confirmations] + proposal_store.list_pending()
    return {
        "inventory": bounded_inventory(inventory_store.list_recipe_stock()),
        "confirmed_menu": bounded_confirmed_menu(confirmations, week_start=week_start),
        "excluded_recipe_names": bounded_excluded_recipe_names(already_seen, week_start=week_start),
    }


def _save_and_notify(proposal: Proposal) -> Proposal:
    saved = proposal_store.save(proposal)
    dispatch_pending_validation(saved)
    return saved


async def in_daemon_thread(function: Callable[[], object]) -> object:
    """Like asyncio.to_thread, but a plan in progress (up to ten minutes) does not hold the relay's shutdown.

    The job it leaves `running` is picked up again by `recover_abandoned`.
    """
    loop = asyncio.get_running_loop()
    done: asyncio.Future = loop.create_future()

    def settle(result: object, error: Exception | None) -> None:
        if done.done():
            return
        if error is None:
            done.set_result(result)
        else:
            done.set_exception(error)

    def run() -> None:
        result, failure = None, None
        try:
            result = function()
        except Exception as error:  # handed to the awaiting loop
            failure = error
        try:
            loop.call_soon_threadsafe(settle, result, failure)
        except RuntimeError:  # the relay has stopped meanwhile
            pass

    threading.Thread(target=run, name="gaston-background", daemon=True).start()
    return await done


class BackgroundChores:
    """What Gaston prepares unasked: the drawing of a dish, and what runs low (SPEC-gaston-hermes §7)."""

    def process_one(self) -> bool:
        suggest_low_stock()
        settings = HermesSettings.from_environment(os.environ)
        return settings.enabled and draw_next_dish(GastonReasoningClient(settings=settings))


async def run_worker() -> None:
    """Weekly plans and background chores for as long as the relay runs; the relay cancels this task when it stops."""
    await asyncio.gather(_serve_weekly_plans(), run_worker_loop(
        BackgroundChores(), asyncio.Event(), idle_seconds=60.0, busy_seconds=10.0, error_seconds=300.0,
        run=in_daemon_thread, name="background_chores"))


async def _serve_weekly_plans() -> None:
    worker = WeeklyPlanningJobWorker(
        jobs=weekly_planning_job_store,
        proposal_save=_save_and_notify,
        reasoning_client_factory=lambda: GastonReasoningClient(settings=HermesSettings.from_environment(os.environ)),
        family_context=_weekly_family_context,
        on_failure=lambda _job: notify_weekly_planning_failed(),
    )
    await run_worker_loop(worker, asyncio.Event(), recover=lambda: weekly_planning_job_store.recover_abandoned(), run=in_daemon_thread,
                          error_seconds=60.0, recover_at_start=True)
