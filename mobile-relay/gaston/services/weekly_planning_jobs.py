import asyncio
import logging
import sqlite3
import time
from collections.abc import Awaitable, Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Protocol
from urllib.error import HTTPError
from uuid import uuid4
from zoneinfo import ZoneInfo

from gaston.domain.intents import Proposal
from gaston.domain.shopping import SHOPPING_PROPOSAL_CONTRACT_V2, ShoppingListProposal
from gaston.domain.shopping_gap import needs_from_meal_plan, reconcile_weekly_items
from gaston.domain.weekly_planning_jobs import (
    WEEKLY_PLANNING_JOB_CONTRACT,
    WEEKLY_PLANNING_REQUEST_CONTRACT_V2,
    WEEKLY_PLANNING_TIMEZONE,
    WeeklyPlanningJob,
)
from gaston.services.lazy import LazyStore
from gaston.services.reasoning import WeeklyContractRejected

logger = logging.getLogger(__name__)

_PARIS = ZoneInfo(WEEKLY_PLANNING_TIMEZONE)
_FAILURE_CODE = "weekly_planning_unavailable"
_FAILURE_MESSAGE = "Weekly planning is unavailable. Please try again."


def _now() -> str:
    return datetime.now(_PARIS).isoformat()


def _monday(value: date) -> date:
    return value - timedelta(days=value.weekday())


class SQLiteWeeklyPlanningJobStore:
    """Durable queue using SQLite transactions for cross-process claims."""

    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        self._initialize()

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self._database_path, timeout=30)
        connection.row_factory = sqlite3.Row
        return connection

    def _initialize(self) -> None:
        with self._connect() as connection:
            connection.executescript(
                """
                CREATE TABLE IF NOT EXISTS weekly_planning_jobs (
                    job_id TEXT PRIMARY KEY,
                    contract TEXT NOT NULL,
                    owner_parent_id TEXT NOT NULL,
                    week_start TEXT NOT NULL,
                    timezone TEXT NOT NULL,
                    status TEXT NOT NULL CHECK(status IN ('queued', 'running', 'completed', 'failed')),
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL,
                    started_at TEXT,
                    completed_at TEXT,
                    proposal_id TEXT,
                    error_code TEXT,
                    error_message TEXT
                );
                CREATE UNIQUE INDEX IF NOT EXISTS weekly_planning_one_active_parent
                ON weekly_planning_jobs(owner_parent_id) WHERE status IN ('queued', 'running');
                CREATE INDEX IF NOT EXISTS weekly_planning_claim_queue
                ON weekly_planning_jobs(status, created_at);
                """
            )

    def enqueue(self, *, parent_id: str, week_start: date | None = None) -> WeeklyPlanningJob:
        week_start = _monday(week_start or datetime.now(_PARIS).date())
        now = _now()
        with self._connect() as connection:
            # Returning the active job makes POST idempotent for a parent.
            existing = connection.execute(
                "SELECT * FROM weekly_planning_jobs WHERE owner_parent_id = ? AND status IN ('queued', 'running')",
                (parent_id,),
            ).fetchone()
            if existing is not None:
                return self._from_row(existing)
            job_id = str(uuid4())
            try:
                connection.execute(
                    """INSERT INTO weekly_planning_jobs
                    (job_id, contract, owner_parent_id, week_start, timezone, status, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, 'queued', ?, ?)""",
                    (job_id, WEEKLY_PLANNING_JOB_CONTRACT, parent_id, week_start.isoformat(), WEEKLY_PLANNING_TIMEZONE, now, now),
                )
            except sqlite3.IntegrityError:
                row = connection.execute(
                    "SELECT * FROM weekly_planning_jobs WHERE owner_parent_id = ? AND status IN ('queued', 'running')",
                    (parent_id,),
                ).fetchone()
                if row is None:
                    raise
                return self._from_row(row)
        return self.get_for_parent(job_id, parent_id=parent_id)  # type: ignore[return-value]

    def get_for_parent(self, job_id: str, *, parent_id: str) -> WeeklyPlanningJob | None:
        with self._connect() as connection:
            row = connection.execute(
                "SELECT * FROM weekly_planning_jobs WHERE job_id = ? AND owner_parent_id = ?", (job_id, parent_id)
            ).fetchone()
        return self._from_row(row) if row is not None else None

    def in_progress(self) -> WeeklyPlanningJob | None:
        """The plan being prepared, whichever parent asked."""
        with self._connect() as connection:
            row = connection.execute(
                "SELECT * FROM weekly_planning_jobs WHERE status IN ('queued', 'running') ORDER BY created_at LIMIT 1").fetchone()
        return self._from_row(row) if row is not None else None

    def claim_next(self) -> WeeklyPlanningJob | None:
        """Claim exactly one queued job atomically, even with several API processes."""
        now = _now()
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            row = connection.execute(
                "SELECT job_id FROM weekly_planning_jobs WHERE status = 'queued' ORDER BY created_at LIMIT 1"
            ).fetchone()
            if row is None:
                return None
            updated = connection.execute(
                """UPDATE weekly_planning_jobs SET status = 'running', started_at = ?, updated_at = ?
                WHERE job_id = ? AND status = 'queued'""",
                (now, now, row["job_id"]),
            ).rowcount
            if updated != 1:
                return None
            claimed = connection.execute("SELECT * FROM weekly_planning_jobs WHERE job_id = ?", (row["job_id"],)).fetchone()
        return self._from_row(claimed)

    def recover_abandoned(self, *, older_than: timedelta = timedelta(minutes=20)) -> int:
        """Make jobs from a terminated worker eligible again without interrupting live work."""
        cutoff = (datetime.now(_PARIS) - older_than).isoformat()
        now = _now()
        with self._connect() as connection:
            return connection.execute(
                """UPDATE weekly_planning_jobs SET status = 'queued', started_at = NULL, updated_at = ?
                WHERE status = 'running' AND started_at < ?""", (now, cutoff)
            ).rowcount

    def complete(self, job_id: str, *, proposal_id: str) -> None:
        now = _now()
        with self._connect() as connection:
            connection.execute(
                """UPDATE weekly_planning_jobs SET status = 'completed', proposal_id = ?, completed_at = ?, updated_at = ?
                WHERE job_id = ? AND status = 'running'""", (proposal_id, now, now, job_id)
            )

    def fail(self, job_id: str) -> None:
        now = _now()
        with self._connect() as connection:
            connection.execute(
                """UPDATE weekly_planning_jobs SET status = 'failed', error_code = ?, error_message = ?, completed_at = ?, updated_at = ?
                WHERE job_id = ? AND status = 'running'""", (_FAILURE_CODE, _FAILURE_MESSAGE, now, now, job_id)
            )

    @staticmethod
    def _from_row(row: sqlite3.Row) -> WeeklyPlanningJob:
        return WeeklyPlanningJob(
            job_id=row["job_id"], contract=row["contract"], status=row["status"], owner_parent_id=row["owner_parent_id"],
            week_start=date.fromisoformat(row["week_start"]), timezone=row["timezone"], created_at=row["created_at"],
            updated_at=row["updated_at"], started_at=row["started_at"], completed_at=row["completed_at"],
            proposal_id=row["proposal_id"], error_code=row["error_code"], error_message=row["error_message"],
        )


class WeeklyPlanningJobWorker:
    """Boundary between durable jobs and the private long-running reasoning service."""

    def __init__(self, *, jobs: SQLiteWeeklyPlanningJobStore, proposal_save: Callable[[Proposal], Proposal | None],
                 reasoning_client_factory: Callable[[], object], family_context: Callable[[str, date], dict[str, object]],
                 on_failure: Callable[[WeeklyPlanningJob], None] | None = None) -> None:
        self._jobs, self._proposal_save = jobs, proposal_save
        self._reasoning_client_factory, self._family_context = reasoning_client_factory, family_context
        # Called after a job is marked failed so the parents can be told it did not work
        # and can relaunch it. Best-effort: it must never raise back into process_one.
        self._on_failure = on_failure

    def _fail(self, job: WeeklyPlanningJob) -> None:
        self._jobs.fail(job.job_id)
        if self._on_failure is not None:
            try:
                self._on_failure(job)
            except Exception:  # noqa: BLE001 - a push must not turn a failed job into a crashed worker
                logger.exception("weekly planning failure notification raised for job %s", job.job_id)

    def process_one(self) -> bool:
        job = self._jobs.claim_next()
        if job is None:
            return False
        started = time.monotonic()
        # Content-free: ids, durations and exception classes only, never what the family or the model wrote.
        logger.info("event=weekly_planning_started job_id=%s", job.job_id)
        try:
            client = self._reasoning_client_factory()
            family_state = self._family_context(job.owner_parent_id, job.week_start)
            request_body = {
                "contract": WEEKLY_PLANNING_REQUEST_CONTRACT_V2,
                "week_start": job.week_start.isoformat(),
                "inventory": family_state.get("inventory", []),
                "confirmed_menu": family_state.get("confirmed_menu", []),
                # Naming what has already been shown is what makes a regeneration
                # produce a different menu rather than the same one again.
                "excluded_recipe_names": family_state.get("excluded_recipe_names", []),
            }
            response = client.generate_weekly_meal_plan(request_body=request_body)
            details = response.get("proposal", response) if isinstance(response, dict) else None
            if not isinstance(details, dict) or details.get("contract") != SHOPPING_PROPOSAL_CONTRACT_V2:
                raise ValueError("invalid weekly proposal")
            proposal_details = ShoppingListProposal.model_validate(details)
            if proposal_details.meal_plan is None or {
                (meal.date, meal.meal_type) for meal in proposal_details.meal_plan
            } != {
                ((job.week_start + timedelta(days=day)).isoformat(), meal_type)
                for day in range(7)
                for meal_type in ("déjeuner", "dîner")
            }:
                raise ValueError("weekly proposal requires exactly the job's fourteen meal slots")
            # The model suggests; the stock decides. What the 14 recipes need, minus what the family
            # holds, is computed here so the list never repeats a held item or forgets a missing one.
            proposal_details.items = reconcile_weekly_items(
                proposal_details.items,
                needs_from_meal_plan([meal.model_dump() for meal in proposal_details.meal_plan]),
                family_state.get("inventory", []),
            )
            proposal = Proposal(proposal_id=str(uuid4()), status="pending_confirmation",
                                effect="Retenir la proposition de Gaston pour examen parental", durable_change_applied=False,
                                details=proposal_details.model_dump(exclude_none=True), owner_parent_id=job.owner_parent_id)
            self._proposal_save(proposal)
            self._jobs.complete(job.job_id, proposal_id=proposal.proposal_id)
            logger.info("event=weekly_planning_completed job_id=%s duration_s=%.1f", job.job_id, time.monotonic() - started)
        except WeeklyContractRejected as error:
            # A bug on this side; the field paths make it diagnosable.
            logger.warning("event=weekly_planning_contract_rejected fields=%s", error.fields)
            self._fail(job)
        except HTTPError as error:
            logger.warning(
                "event=weekly_planning_failed job_id=%s cause=HTTPError:%s duration_s=%.1f",
                job.job_id, error.code, time.monotonic() - started,
            )
            self._fail(job)
        except Exception as error:
            # Do not store provider exceptions or potentially sensitive generated/source text: the class only.
            logger.warning(
                "event=weekly_planning_failed job_id=%s cause=%s duration_s=%.1f",
                job.job_id, type(error).__name__, time.monotonic() - started,
            )
            self._fail(job)
        return True


# Shares the family state database but owns no ticket, document, or raw prompt content.
weekly_planning_job_store = LazyStore(SQLiteWeeklyPlanningJobStore)


class Worker(Protocol):
    def process_one(self) -> bool: ...


async def run_worker_loop(
    worker: "Worker",
    stopping: asyncio.Event,
    *,
    idle_seconds: float = 1.0,
    busy_seconds: float = 0.2,
    error_seconds: float = 5.0,
    recover: Callable[[], int] | None = None,
    recover_every_seconds: float = 300.0,
    recover_at_start: bool = False,
    run: Callable[[Callable[[], object]], Awaitable[object]] = asyncio.to_thread,
    name: str = "weekly_planning",
) -> None:
    """Serve weekly planning jobs until `stopping` is set, whatever goes wrong in one turn.

    An error while claiming or finishing a job (a locked database, a full disk) used to end this loop
    silently: no job was ever served again, every new one stayed queued, and the app polled it forever.
    The loop now logs the exception class, waits and carries on. `recover` is called periodically so a
    job left `running` by a stuck turn becomes eligible again without a restart.
    """
    next_recovery = time.monotonic() + (0 if recover_at_start else recover_every_seconds)
    while not stopping.is_set():
        try:
            processed = await run(worker.process_one)
            pause = busy_seconds if processed else idle_seconds
        except Exception as error:  # noqa: BLE001 - nothing may end the loop
            logger.error("event=%s_worker_error cause=%s", name, type(error).__name__)
            pause = error_seconds
        if recover is not None and time.monotonic() >= next_recovery:
            next_recovery = time.monotonic() + recover_every_seconds
            try:
                recovered = await asyncio.to_thread(recover)
                if recovered:
                    logger.warning("event=weekly_planning_recovered jobs=%d", recovered)
            except Exception as error:  # noqa: BLE001
                logger.error("event=weekly_planning_recovery_error cause=%s", type(error).__name__)
        try:
            await asyncio.wait_for(stopping.wait(), timeout=pause)
        except TimeoutError:
            pass
