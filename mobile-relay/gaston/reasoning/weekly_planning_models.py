from datetime import date as calendar_date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

SHOPPING_PROPOSAL_CONTRACT = "family.shopping-proposal/v2"
WEEKLY_PLANNING_REQUEST_CONTRACT = "family.weekly-planning-request/v1"
WEEKLY_PLANNING_REQUEST_CONTRACT_V2 = "family.weekly-planning-request/v2"
TECHNICAL_SHEET_CONTRACT = "family.recipe-technical-sheet/v1"

# Additive on both v1 and v2 (issue #16): a family-api not yet sending them keeps
# validating unchanged. `inventory_freshness` is an explicit indicator computed by
# the family API, never guessed here from a raw timestamp — deciding a staleness
# threshold is a product decision that belongs upstream, not in this service.
Season = Literal["hiver", "printemps", "été", "automne"]
InventoryFreshness = Literal["fresh", "stale"]


def fold_recipe_name(value: str) -> str:
    """Fold one recipe name so "  rePas   3 " and "Repas 3" are the same dish."""
    return " ".join(value.split()).casefold()


class _StrictModel(BaseModel):
    """For what we send/control: the request contract with the family API."""

    model_config = ConfigDict(strict=True, extra="forbid")


class _LenientOutput(BaseModel):
    """For what the model returns: coerce types, drop unknown keys, trim whitespace.

    The shape is forgiving on purpose — a numeric quantity or a stray key must not
    sink an otherwise usable 14-meal plan. What stays required is the content that
    makes a meal cookable (see the `min_length` floors below).
    """

    model_config = ConfigDict(extra="ignore", str_strip_whitespace=True, coerce_numbers_to_str=True)


class InventoryContextItem(_StrictModel):
    label: str = Field(min_length=1, max_length=200)
    quantity_text: str | None = Field(default=None, max_length=80)
    status: Literal["confirmed", "estimated", "low", "out", "use_soon"]


class ConfirmedMealContext(_StrictModel):
    date: str = Field(pattern=r"^\d{4}-\d{2}-\d{2}$")
    meal_type: Literal["déjeuner", "dîner"]
    recipe_name: str = Field(min_length=1, max_length=200)

    @field_validator("date")
    @classmethod
    def date_is_valid(cls, value: str) -> str:
        calendar_date.fromisoformat(value)
        return value


class WeeklyPlanningProduceRequest(_StrictModel):
    contract: Literal[WEEKLY_PLANNING_REQUEST_CONTRACT, WEEKLY_PLANNING_REQUEST_CONTRACT_V2]
    week_start: str = Field(pattern=r"^\d{4}-\d{2}-\d{2}$")
    inventory: list[InventoryContextItem] = Field(default_factory=list, max_length=300)
    confirmed_menu: list[ConfirmedMealContext] = Field(default_factory=list, max_length=14)
    # Dishes already put to the parent, so a regeneration proposes something else.
    # Names only: no reason, no rejection history, nothing about who asked.
    excluded_recipe_names: list[str] = Field(default_factory=list, max_length=200)
    # Explicit, minimal, dated stock context (issue #16). All optional for now so an
    # older family-api payload keeps validating; see the module docstring above.
    season: Season | None = None
    inventory_as_of: str | None = Field(default=None, pattern=r"^\d{4}-\d{2}-\d{2}$")
    inventory_freshness: InventoryFreshness | None = None

    @field_validator("week_start")
    @classmethod
    def week_start_is_valid(cls, value: str) -> str:
        calendar_date.fromisoformat(value)
        return value

    @field_validator("inventory_as_of")
    @classmethod
    def inventory_as_of_is_valid(cls, value: str | None) -> str | None:
        if value is not None:
            calendar_date.fromisoformat(value)
        return value

    @model_validator(mode="after")
    def freshness_and_date_travel_together(self) -> "WeeklyPlanningProduceRequest":
        if (self.inventory_freshness is None) != (self.inventory_as_of is None):
            raise ValueError("inventory_freshness and inventory_as_of must be provided together")
        return self

    @field_validator("excluded_recipe_names")
    @classmethod
    def excluded_names_must_name_a_dish(cls, value: list[str]) -> list[str]:
        for name in value:
            if not fold_recipe_name(name):
                raise ValueError("an excluded recipe name must not be blank")
        return value

    @model_validator(mode="after")
    def only_v2_carries_exclusions(self) -> "WeeklyPlanningProduceRequest":
        if self.excluded_recipe_names and self.contract != WEEKLY_PLANNING_REQUEST_CONTRACT_V2:
            raise ValueError(f"excluded_recipe_names requires {WEEKLY_PLANNING_REQUEST_CONTRACT_V2}")
        return self

    def excludes(self, recipe_name: str) -> bool:
        return fold_recipe_name(recipe_name) in {fold_recipe_name(name) for name in self.excluded_recipe_names}


class ShoppingListItem(_LenientOutput):
    label: str = Field(min_length=1, max_length=200)
    quantity_text: str | None = Field(default=None, max_length=80)
    category: str | None = Field(default=None, max_length=80)
    reason: str | None = Field(default=None, max_length=200)


class TechnicalSheetIngredient(_LenientOutput):
    name: str = Field(min_length=1, max_length=200)
    # An ingredient with no stated quantity ("à discrétion", "selon goût") is still
    # useful; a missing name is not.
    quantity: str = Field(default="", max_length=80)
    unit: str = Field(default="", max_length=40)
    note: str = Field(default="", max_length=200)

    @field_validator("quantity", "unit", "note", mode="before")
    @classmethod
    def none_becomes_empty(cls, value: object) -> object:
        return "" if value is None else value


class TechnicalSheet(_LenientOutput):
    contract: Literal[TECHNICAL_SHEET_CONTRACT]
    portions: int = Field(ge=1, le=20)
    preparation_active: str = Field(min_length=1, max_length=80)
    cooking_or_waiting: str = Field(min_length=1, max_length=80)
    duration_total: str = Field(min_length=1, max_length=80)
    difficulty: str = Field(min_length=1, max_length=40)
    essential_equipment: list[str] = Field(min_length=1, max_length=20)
    ingredients: list[TechnicalSheetIngredient] = Field(min_length=1, max_length=100)
    preparation: list[str] = Field(min_length=1, max_length=30)
    attention_points: str = Field(min_length=1, max_length=1000)


class MealPlanEntry(_LenientOutput):
    date: str = Field(pattern=r"^\d{4}-\d{2}-\d{2}$")
    meal_type: Literal["déjeuner", "dîner"]
    recipe_name: str = Field(min_length=1, max_length=200)
    technical_sheet: TechnicalSheet

    @field_validator("date")
    @classmethod
    def date_is_valid(cls, value: str) -> str:
        calendar_date.fromisoformat(value)
        return value


class ShoppingListProposal(_LenientOutput):
    """The sole non-durable output returned by weekly planning."""
    contract: Literal[SHOPPING_PROPOSAL_CONTRACT]
    type: Literal["shopping_list"]
    title: str = Field(min_length=1, max_length=200)
    items: list[ShoppingListItem] = Field(min_length=1, max_length=300)
    meal_plan: list[MealPlanEntry] = Field(min_length=14, max_length=14)

    @model_validator(mode="after")
    def has_exactly_one_lunch_and_dinner_for_each_of_seven_days(self) -> "ShoppingListProposal":
        slots = {(entry.date, entry.meal_type) for entry in self.meal_plan}
        if len(slots) != 14:
            raise ValueError("meal_plan must contain 14 distinct date and meal_type slots")
        return self
