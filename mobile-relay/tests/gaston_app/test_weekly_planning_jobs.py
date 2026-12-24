from datetime import date, timedelta

from gaston.domain.intents import Proposal
from gaston.services.reasoning import WeeklyContractRejected
from gaston.services.weekly_planning_jobs import (
    SQLiteWeeklyPlanningJobStore,
    WeeklyPlanningJobWorker,
)


def _technical_sheet() -> dict[str, object]:
    return {
        "contract": "family.recipe-technical-sheet/v1", "portions": 4,
        "preparation_active": "15 min", "cooking_or_waiting": "20 min", "duration_total": "35 min", "difficulty": "facile",
        "essential_equipment": ["casserole"], "ingredients": [{"name": "lentilles", "quantity": "300", "unit": "g", "note": ""}],
        "preparation": ["Cuire les lentilles."], "attention_points": "Vérifier la cuisson.",
    }


def valid_weekly_proposal(week_start: date = date(2026, 8, 31)) -> dict[str, object]:
    return {
        "type": "shopping_list",
        "contract": "family.shopping-proposal/v2",
        "title": "Courses de la semaine",
        "items": [{"label": "lait", "quantity_text": "2 L", "category": "Frais", "reason": "menus"}],
        "meal_plan": [
            {"date": (week_start + timedelta(days=day)).isoformat(), "meal_type": meal, "recipe_name": f"Repas {day}-{meal}", "technical_sheet": _technical_sheet()}
            for day in range(7)
            for meal in ("déjeuner", "dîner")
        ],
    }


def test_job_store_enforces_one_active_job_and_atomic_claim(tmp_path) -> None:
    store = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    job = store.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))

    assert job.status == "queued"
    assert job.contract == "family.weekly-planning-job/v1"
    assert store.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31)).job_id == job.job_id
    assert store.claim_next() is not None
    assert store.claim_next() is None
    assert store.get_for_parent(job.job_id, parent_id="parent-a").status == "running"
    assert store.get_for_parent(job.job_id, parent_id="other") is None


def test_worker_creates_only_pending_proposal_after_strict_weekly_success(tmp_path) -> None:
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    proposals: list[Proposal] = []
    job = jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))

    class Client:
        def generate_weekly_meal_plan(self, *, request_body: dict[str, object]) -> dict[str, object]:
            assert request_body == {
                "contract": "family.weekly-planning-request/v2",
                "week_start": "2026-08-31",
                "inventory": [],
                "confirmed_menu": [],
                "excluded_recipe_names": [],
            }
            return valid_weekly_proposal()

    worker = WeeklyPlanningJobWorker(
        jobs=jobs,
        proposal_save=proposals.append,
        reasoning_client_factory=lambda: Client(),
        family_context=lambda _parent_id, _week_start: {"inventory": [], "confirmed_menu": []},
    )
    assert worker.process_one() is True

    completed = jobs.get_for_parent(job.job_id, parent_id="parent-a")
    assert completed is not None and completed.status == "completed"
    assert completed.proposal_id is not None
    assert len(proposals) == 1
    assert proposals[0].status == "pending_confirmation"
    expected = valid_weekly_proposal()
    # Empty stock: the 14 lentil meals need 14 x 300 g, computed rather than guessed by the model.
    expected["items"] = [
        {"label": "lentilles", "quantity_text": "4200 g", "reason": "Pour : Repas 0-déjeuner, Repas 0-dîner, Repas 1-déjeuner, Repas 1-dîner, Repas 2-déjeuner, Repas 2-dîner, Repas 3-déjeuner, Repas 3-dîner, Repas 4-déjeuner, Repas 4-dîner, Repas 5-déjeuner, Repas 5-dîner, Repas 6-déjeuner, Repas 6-dîner"[:160]},
        {"label": "lait", "quantity_text": "2 L", "category": "Frais", "reason": "menus"},
    ]
    assert proposals[0].details == expected


def test_worker_drops_ingredients_the_family_already_holds_from_the_shopping_list(tmp_path) -> None:
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    proposals: list[Proposal] = []
    jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))

    class Client:
        def generate_weekly_meal_plan(self, *, request_body: dict[str, object]) -> dict[str, object]:
            return valid_weekly_proposal()

    worker = WeeklyPlanningJobWorker(
        jobs=jobs,
        proposal_save=proposals.append,
        reasoning_client_factory=lambda: Client(),
        family_context=lambda _parent_id, _week_start: {
            "inventory": [
                {"label": "lentilles", "quantity_text": None, "status": "confirmed"},
                {"label": "lait", "quantity_text": None, "status": "confirmed"},
            ],
            "confirmed_menu": [],
        },
    )
    assert worker.process_one() is True

    # Everything planned is in stock, so the model's own list stands (a proposal cannot be empty).
    assert proposals[0].details["items"] == valid_weekly_proposal()["items"]


def test_worker_keeps_only_what_is_missing_from_the_stock(tmp_path) -> None:
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    proposals: list[Proposal] = []
    jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))

    class Client:
        def generate_weekly_meal_plan(self, *, request_body: dict[str, object]) -> dict[str, object]:
            return valid_weekly_proposal()

    worker = WeeklyPlanningJobWorker(
        jobs=jobs,
        proposal_save=proposals.append,
        reasoning_client_factory=lambda: Client(),
        family_context=lambda _parent_id, _week_start: {
            "inventory": [{"label": "lentilles", "quantity_text": None, "status": "out"}, {"label": "lait", "quantity_text": None, "status": "confirmed"}],
            "confirmed_menu": [],
        },
    )
    assert worker.process_one() is True

    assert [item["label"] for item in proposals[0].details["items"]] == ["lentilles"]


def test_worker_failure_is_generic_and_never_creates_proposal(tmp_path) -> None:
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    job = jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))
    proposals: list[Proposal] = []
    worker = WeeklyPlanningJobWorker(
        jobs=jobs,
        proposal_save=proposals.append,
        reasoning_client_factory=lambda: (_ for _ in ()).throw(RuntimeError("private source text")),
        family_context=lambda _parent_id, _week_start: {},
    )

    assert worker.process_one() is True
    failed = jobs.get_for_parent(job.job_id, parent_id="parent-a")
    assert failed is not None and failed.status == "failed"
    assert failed.error_code == "weekly_planning_unavailable"
    assert failed.error_message == "Weekly planning is unavailable. Please try again."
    assert proposals == []


def test_worker_tells_the_failure_hook_which_job_failed_after_marking_it(tmp_path) -> None:
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    job = jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))
    failed_jobs: list[str] = []

    worker = WeeklyPlanningJobWorker(
        jobs=jobs,
        proposal_save=lambda proposal: proposal,
        reasoning_client_factory=lambda: (_ for _ in ()).throw(RuntimeError("hermes down")),
        family_context=lambda _parent_id, _week_start: {},
        on_failure=lambda failed_job: failed_jobs.append(failed_job.job_id),
    )

    assert worker.process_one() is True
    assert failed_jobs == [job.job_id]
    assert jobs.get_for_parent(job.job_id, parent_id="parent-a").status == "failed"


def test_worker_survives_a_raising_failure_hook(tmp_path) -> None:
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    job = jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))

    worker = WeeklyPlanningJobWorker(
        jobs=jobs,
        proposal_save=lambda proposal: proposal,
        reasoning_client_factory=lambda: (_ for _ in ()).throw(RuntimeError("hermes down")),
        family_context=lambda _parent_id, _week_start: {},
        on_failure=lambda _job: (_ for _ in ()).throw(RuntimeError("push blew up")),
    )

    assert worker.process_one() is True
    assert jobs.get_for_parent(job.job_id, parent_id="parent-a").status == "failed"


def test_worker_asks_the_family_context_for_the_job_week(tmp_path) -> None:
    """Without the week, the context cannot be bounded to the contract's 14 slots."""
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))
    asked: list[tuple[str, date]] = []

    class Client:
        def generate_weekly_meal_plan(self, *, request_body: dict[str, object]) -> dict[str, object]:
            raise RuntimeError("the request body is not what this test checks")

    worker = WeeklyPlanningJobWorker(
        jobs=jobs,
        proposal_save=lambda proposal: proposal,
        reasoning_client_factory=lambda: Client(),
        family_context=lambda parent_id, week_start: asked.append((parent_id, week_start)) or {},
    )
    worker.process_one()

    assert asked == [("parent-a", date(2026, 8, 31))]


def test_worker_logs_the_rejected_contract_fields_without_family_content(tmp_path, caplog) -> None:
    """A 422 used to be swallowed, leaving only a generic failure to diagnose from."""
    jobs = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    job = jobs.enqueue(parent_id="parent-a", week_start=date(2026, 8, 31))

    class Client:
        def generate_weekly_meal_plan(self, *, request_body: dict[str, object]) -> dict[str, object]:
            raise WeeklyContractRejected(["confirmed_menu", "confirmed_menu.0.meal_type"])

    worker = WeeklyPlanningJobWorker(
        jobs=jobs,
        proposal_save=lambda proposal: proposal,
        reasoning_client_factory=lambda: Client(),
        family_context=lambda _parent_id, _week_start: {"inventory": [], "confirmed_menu": []},
    )
    assert worker.process_one() is True

    assert "confirmed_menu" in caplog.text
    assert "confirmed_menu.0.meal_type" in caplog.text
    # The rejected value is family content and must never reach the logs.
    assert "Gratin de courgettes" not in caplog.text

    failed = jobs.get_for_parent(job.job_id, parent_id="parent-a")
    assert failed is not None and failed.status == "failed"
    assert failed.error_message == "Weekly planning is unavailable. Please try again."


def _freeze_planning_clock(monkeypatch, on: date = date(2026, 8, 31)) -> None:
    import gaston.services.family_context as family_context
    from gaston.api import weekly_planning_jobs as weekly_api

    class FixedDateTime:
        @classmethod
        def now(cls, _zone):
            from datetime import datetime

            return datetime(on.year, on.month, on.day, 9, 0)

    monkeypatch.setattr(weekly_api, "datetime", FixedDateTime)
    monkeypatch.setattr(family_context, "datetime", FixedDateTime)


def _stub_menu(monkeypatch, dates: list[str]) -> None:
    from gaston.api import weekly_planning_jobs as weekly_api
    from gaston.domain.today import TodayView, WeekMeal

    view = TodayView(meals=[], week_meals=[WeekMeal(date=d, meal_type="déjeuner", recipe_name="x", technical_sheet=None) for d in dates])
    monkeypatch.setattr(weekly_api, "menu_for_family", lambda: (view, {}, set()))


def test_weekly_job_api_is_parent_scoped_and_returns_202(parent_client, monkeypatch, tmp_path) -> None:
    from gaston.api import weekly_planning_jobs as weekly_api

    store = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    monkeypatch.setattr(weekly_api, "weekly_planning_job_store", store)
    _freeze_planning_clock(monkeypatch)
    created = parent_client.post("/api/gaston/weekly-planning-jobs", json={"week_start": "2026-08-31"})
    job_id = created.json()["job_id"]

    assert created.status_code == 202
    assert created.json()["status"] == "queued"
    assert created.json()["owner_parent_id"] == "test-parent"
    assert "context" not in created.json()
    assert parent_client.get(f"/api/gaston/weekly-planning-jobs/{job_id}").status_code == 200

    # A non-owner cannot discover the job.
    other = store.get_for_parent(job_id, parent_id="test-parent")
    assert other is not None
    assert store.get_for_parent(job_id, parent_id="different-parent") is None


def test_weekly_job_without_a_week_targets_the_first_free_iso_week(parent_client, monkeypatch, tmp_path) -> None:
    from gaston.api import weekly_planning_jobs as weekly_api

    store = SQLiteWeeklyPlanningJobStore(tmp_path / "state.db")
    monkeypatch.setattr(weekly_api, "weekly_planning_job_store", store)
    _freeze_planning_clock(monkeypatch, on=date(2026, 9, 2))
    # This ISO week already has a meal; the next one is free.
    _stub_menu(monkeypatch, ["2026-09-02"])

    created = parent_client.post("/api/gaston/weekly-planning-jobs")

    assert created.status_code == 202
    assert created.json()["week_start"] == "2026-09-07"


def test_weekly_job_is_refused_when_the_whole_horizon_is_planned(parent_client, monkeypatch, tmp_path) -> None:
    from gaston.api import weekly_planning_jobs as weekly_api

    monkeypatch.setattr(weekly_api, "weekly_planning_job_store", SQLiteWeeklyPlanningJobStore(tmp_path / "state.db"))
    _freeze_planning_clock(monkeypatch, on=date(2026, 8, 31))
    _stub_menu(monkeypatch, ["2026-08-31", "2026-09-07", "2026-09-14", "2026-09-21"])

    refused = parent_client.post("/api/gaston/weekly-planning-jobs")

    assert refused.status_code == 409
    assert "regenerate" in refused.json()["detail"].lower()


def test_weekly_job_rejects_a_week_outside_the_horizon(parent_client, monkeypatch, tmp_path) -> None:
    from gaston.api import weekly_planning_jobs as weekly_api

    monkeypatch.setattr(weekly_api, "weekly_planning_job_store", SQLiteWeeklyPlanningJobStore(tmp_path / "state.db"))
    _freeze_planning_clock(monkeypatch, on=date(2026, 8, 31))

    assert parent_client.post("/api/gaston/weekly-planning-jobs", json={"week_start": "2026-08-24"}).status_code == 409
    assert parent_client.post("/api/gaston/weekly-planning-jobs", json={"week_start": "2026-10-05"}).status_code == 409
