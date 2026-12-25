from datetime import datetime
from typing import Literal
from zoneinfo import ZoneInfo

from pydantic import BaseModel, ConfigDict, Field


class MenuSlotSelection(BaseModel):
    """A parent-selected menu placement, restricted to the displayed week."""

    model_config = ConfigDict(extra="forbid", strict=True)

    date: str
    meal_type: Literal["déjeuner", "dîner"]
    timezone: Literal["Europe/Paris"]

    def validate_for_week(self, *, now: datetime | None = None) -> "MenuSlotSelection":
        paris = ZoneInfo("Europe/Paris")
        current = (now or datetime.now(paris)).astimezone(paris).date()
        try:
            selected = datetime.fromisoformat(self.date).date()
        except ValueError as error:
            raise ValueError("menu slot date must be an ISO date") from error
        if not current <= selected <= current.fromordinal(current.toordinal() + 6):
            raise ValueError("menu slot must be within the next 7 days")
        return self


class ConfirmationRequest(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    menu_slot: MenuSlotSelection | None = None
    kept_items: list[int] | None = Field(default=None, min_length=1, max_length=100)
    """Receipt only: positions of the lines the parent ticked. Absent: every line."""


class ConfirmationResult(BaseModel):
    proposal_id: str
    status: Literal["confirmed"]
    confirmed_by: str
    effect: str
    details: dict[str, object] = Field(default_factory=dict)
    durable_change_applied: bool = False


class AppliedGesture(ConfirmationResult):
    """What a parent decided themselves: in force already, undoable with `POST /undo/{change_id}`."""

    change_id: str
