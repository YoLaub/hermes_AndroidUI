import asyncio
import logging
from datetime import date

from gaston.domain.intents import Proposal
from gaston.services.weekly_planning_jobs import (
    SQLiteWeeklyPlanningJobStore,
    WeeklyPlanningJobWorker,
    run_worker_loop,
)


class ScriptedWorker:
    """process_one() follows a script: an exception is raised, a bool is returned."""

    def __init__(self, script: list[object], stopping: asyncio.Event) -> None:
        self.script, self.stopping, self.calls = list(script), stopping, 0

    def process_one(self) -> bool:
        self.calls += 1
        step = self.script.pop(0) if self.script else False
        if not self.script:
            self.stopping.set()
        if isinstance(step, Exception):
            raise step
        return bool(step)


def _run(coro):
    return asyncio.run(asyncio.wait_for(coro, timeout=10))


def test_the_worker_loop_survives_an_error_and_keeps_serving_jobs(caplog) -> None:
    async def scenario() -> ScriptedWorker:
        stopping = asyncio.Event()
        worker = ScriptedWorker([RuntimeError("database is locked"), True, False], stopping)
        await run_worker_loop(worker, stopping, idle_seconds=0.01, busy_seconds=0.01, error_seconds=0.01)
        return worker

    with caplog.at_level(logging.ERROR):
        worker = _run(scenario())

    # Before: the first exception ended the loop for good and every later job stayed queued forever.
    assert worker.calls == 3
    assert "event=weekly_planning_worker_error" in caplog.text
    assert "RuntimeError" in caplog.text
    assert "database is locked" not in caplog.text  # only the class, never a message that may carry content


def test_abandoned_jobs_are_recovered_while_the_server_is_running_not_only_at_start() -> None:
    recovered: list[int] = []

    async def scenario() -> None:
        stopping = asyncio.Event()
        worker = ScriptedWorker([False] * 30, stopping)
        await run_worker_loop(
            worker, stopping, idle_seconds=0.01, busy_seconds=0.01,
            recover=lambda: recovered.append(1) or 0, recover_every_seconds=0.05,
        )

    _run(scenario())

    assert len(recovered) >= 2


def test_a_failing_recovery_does_not_stop_the_loop() -> None:
    async def scenario() -> ScriptedWorker:
        stopping = asyncio.Event()
        worker = ScriptedWorker([False] * 10, stopping)

        def broken_recovery() -> int:
            raise sqlite_error()

        await run_worker_loop(worker, stopping, idle_seconds=0.01, busy_seconds=0.01, recover=broken_recovery, recover_every_seconds=0.01)
        return worker

    assert _run(scenario()).calls == 10


def sqlite_error() -> Exception:
    import sqlite3

    return sqlite3.OperationalError("disk I/O error")


def test_a_job_leaves_content_free_traces_from_start_to_end(tmp_path, caplog) -> None:
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    job = jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))
    saved: list[Proposal] = []

    class BrokenClient:
        def generate_weekly_meal_plan(self, *, request_body):
            raise TimeoutError("private recipe text must stay out of the logs")

    worker = WeeklyPlanningJobWorker(
        jobs=jobs, proposal_save=saved.append, reasoning_client_factory=lambda: BrokenClient(),
        family_context=lambda _p, _w: {"inventory": [], "confirmed_menu": []},
    )
    with caplog.at_level(logging.INFO):
        assert worker.process_one() is True

    assert f"event=weekly_planning_started job_id={job.job_id}" in caplog.text
    assert f"event=weekly_planning_failed job_id={job.job_id} cause=TimeoutError" in caplog.text
    assert "duration_s=" in caplog.text
    assert "private recipe text" not in caplog.text
