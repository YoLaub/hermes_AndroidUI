from datetime import datetime
from zoneinfo import ZoneInfo

from fastapi import APIRouter, Depends, HTTPException, status

from gaston.api.today import menu_for_family
from gaston.domain.principals import ParentPrincipal
from gaston.domain.weekly_planning_jobs import WeeklyPlanningJob, WeeklyPlanningJobCreate
from gaston.security.dependencies import require_parent
from gaston.services.family_context import (
    PLANNING_TIMEZONE,
    next_plannable_week_start,
    week_within_planning_horizon,
)
from gaston.services.weekly_planning_jobs import weekly_planning_job_store

router = APIRouter(prefix="/weekly-planning-jobs", tags=["family"], dependencies=[Depends(require_parent)])

_HORIZON_FULL = "The next four weeks are already planned; regenerate a meal or a week to plan more."
_OUT_OF_HORIZON = "That week is outside the planning horizon (this ISO week and the next three)."


@router.post("", response_model=WeeklyPlanningJob, status_code=status.HTTP_202_ACCEPTED)
def create_weekly_planning_job(
    body: WeeklyPlanningJobCreate | None = None,
    parent: ParentPrincipal = Depends(require_parent),
) -> WeeklyPlanningJob:
    """Queue a weekly plan for the first free ISO week, or the one the parent named.

    Gaston never overwrites a week that already holds a meal: filling or replacing an
    existing week is what meal / week regeneration is for.
    """
    today = datetime.now(ZoneInfo(PLANNING_TIMEZONE)).date()
    if body is not None and body.week_start is not None:
        if not week_within_planning_horizon(body.week_start, today=today):
            raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=_OUT_OF_HORIZON)
        week_start = body.week_start
    else:
        view, _slot_to_plan, _slots = menu_for_family()
        week_start = next_plannable_week_start((meal.date for meal in view.week_meals), today=today)
        if week_start is None:
            raise HTTPException(status_code=status.HTTP_409_CONFLICT, detail=_HORIZON_FULL)
    return weekly_planning_job_store.enqueue(parent_id=parent.parent_id, week_start=week_start)


@router.get("/active", response_model=WeeklyPlanningJob | None)
def get_plan_in_progress() -> WeeklyPlanningJob | None:
    return weekly_planning_job_store.in_progress()


@router.get("/{job_id}", response_model=WeeklyPlanningJob)
def get_weekly_planning_job(job_id: str, parent: ParentPrincipal = Depends(require_parent)) -> WeeklyPlanningJob:
    job = weekly_planning_job_store.get_for_parent(job_id, parent_id=parent.parent_id)
    if job is None:
        raise HTTPException(status_code=404, detail="weekly planning job not found")
    return job
