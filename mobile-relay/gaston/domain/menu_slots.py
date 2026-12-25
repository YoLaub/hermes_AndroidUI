from datetime import date as calendar_date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator


class MenuSlotRef(BaseModel):
    """One addressable position in the weekly menu."""

    model_config = ConfigDict(extra="forbid")

    date: str = Field(pattern=r"^\d{4}-\d{2}-\d{2}$")
    meal_type: Literal["déjeuner", "dîner"]

    @field_validator("date")
    @classmethod
    def date_is_a_real_calendar_day(cls, value: str) -> str:
        calendar_date.fromisoformat(value)
        return value

    @property
    def key(self) -> tuple[str, str]:
        return (self.date, self.meal_type)


class MenuSwapRequest(BaseModel):
    """A parent moving a meal by exchanging it with the meal already in the target slot.

    Exchanging rather than moving keeps the week complete: every slot the confirmed
    plan filled stays filled, so a drag never leaves a hole in the menu.
    """

    model_config = ConfigDict(extra="forbid")

    first: MenuSlotRef
    second: MenuSlotRef

    @model_validator(mode="after")
    def the_two_slots_must_differ(self) -> "MenuSwapRequest":
        if self.first.key == self.second.key:
            raise ValueError("a slot cannot be swapped with itself")
        return self
