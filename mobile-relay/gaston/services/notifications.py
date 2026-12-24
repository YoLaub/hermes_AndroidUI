import logging
import os
import sqlite3
from typing import Protocol

from fastapi import BackgroundTasks

from gaston.domain.intents import Proposal
from gaston.domain.notifications import (
    pending_validation_data,
    weekly_planning_failed_data,
)
from gaston.services.devices import SQLiteDeviceStore
from gaston.services.family_state import family_state_store
from gaston.services.fcm import FcmSender, FcmSettings, SendResult
from gaston.services.lazy import LazyStore

logger = logging.getLogger("gaston.notifications")

device_store = LazyStore(SQLiteDeviceStore)


class DataMessageSender(Protocol):
    def send_data_message(self, tokens: list[str], data: dict[str, str]) -> SendResult: ...


def dispatch_pending_validation(
    proposal: Proposal, background_tasks: BackgroundTasks | None = None
) -> None:
    """Single entry point: every place that creates a pending proposal calls this.

    In a request, pass `background_tasks` so the push runs after the response. In the
    weekly-planning worker (no request), call it directly — it never raises.
    """
    try:
        family_state_store.bump("proposals")  # the other phone, when open, reloads without waiting for the push
    except sqlite3.Error as error:
        logger.warning("event=proposal_revision_not_moved cause=%s", type(error).__name__)
    if background_tasks is not None:
        background_tasks.add_task(notify_pending_validation, proposal)
    else:
        notify_pending_validation(proposal)


def notify_pending_validation(proposal: Proposal, *, sender: DataMessageSender | None = None) -> None:
    """Push "a validation is waiting" to both parents' devices. Best-effort: never raises."""
    try:
        tokens = device_store.list_all_tokens()
        if not tokens:
            logger.info("pending-validation push for proposal %s skipped: no device registered", proposal.proposal_id)
            return
        resolved = sender or FcmSender(FcmSettings.from_environment(os.environ))
        result = resolved.send_data_message(tokens, pending_validation_data(proposal))

        for dead in result.dead_tokens:
            device_store.delete_token(dead)

        message = f"pending-validation push for proposal {proposal.proposal_id}: {result.summary()}"
        if result.disabled and tokens:
            logger.warning("%s — %d device(s) registered but no FCM credentials", message, len(tokens))
        elif result.auth_failed or result.failures:
            logger.warning(message)
        else:
            logger.info(message)
    except Exception:  # noqa: BLE001 - a push must never break the flow that created the proposal
        logger.exception("Pending-validation push failed for proposal %s", proposal.proposal_id)


def notify_weekly_planning_failed(*, sender: DataMessageSender | None = None) -> None:
    """Push "the weekly plan did not work, relaunch it" to both parents. Best-effort."""
    try:
        tokens = device_store.list_all_tokens()
        if not tokens:
            logger.info("weekly-planning-failed push skipped: no device registered")
            return
        resolved = sender or FcmSender(FcmSettings.from_environment(os.environ))
        result = resolved.send_data_message(tokens, weekly_planning_failed_data())

        for dead in result.dead_tokens:
            device_store.delete_token(dead)

        message = f"weekly-planning-failed push: {result.summary()}"
        if result.disabled and tokens:
            logger.warning("%s — %d device(s) registered but no FCM credentials", message, len(tokens))
        elif result.auth_failed or result.failures:
            logger.warning(message)
        else:
            logger.info(message)
    except Exception:  # noqa: BLE001 - a push must never turn a failed job into a crashed worker
        logger.exception("Weekly-planning-failed push raised")
