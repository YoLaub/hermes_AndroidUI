from datetime import date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

WEEKLY_PLANNING_JOB_CONTRACT = "family.weekly-planning-job/v1"
# Private request contract sent to gaston/reasoning; v2 adds the recipes to avoid.
WEEKLY_PLANNING_REQUEST_CONTRACT_V2 = "family.weekly-planning-request/v2"
WEEKLY_PLANNING_TIMEZONE = "Europe/Paris"


class WeeklyPlanningJobCreate(BaseModel):
    """Regeneration metadata only; no free-form source material is retained."""

    model_config = ConfigDict(extra="forbid")
    week_start: date | None = None


class WeeklyPlanningJob(BaseModel):
    model_config = ConfigDict(extra="forbid")

    job_id: str
    contract: Literal[WEEKLY_PLANNING_JOB_CONTRACT]
    status: Literal["queued", "running", "completed", "failed"]
    owner_parent_id: str
    week_start: date
    timezone: Literal[WEEKLY_PLANNING_TIMEZONE]
    created_at: str
    updated_at: str
    started_at: str | None = None
    completed_at: str | None = None
    proposal_id: str | None = None
    error_code: str | None = None
    error_message: str | None = Field(default=None, max_length=160)
