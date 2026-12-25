from datetime import date as calendar_date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from gaston.domain.today import RecipeTechnicalSheet

SHOPPING_PROPOSAL_CONTRACT_V1 = "family.shopping-proposal/v1"
SHOPPING_PROPOSAL_CONTRACT_V2 = "family.shopping-proposal/v2"
SHOPPING_PROPOSAL_CONTRACT = SHOPPING_PROPOSAL_CONTRACT_V1


class ShoppingListItemDraft(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    label: str = Field(max_length=160)
    quantity_text: str | None = Field(default=None, max_length=80)
    category: str | None = Field(default=None, max_length=80)
    reason: str | None = Field(default=None, max_length=160)

    @field_validator("label")
    @classmethod
    def label_must_not_be_blank(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("shopping item label must not be blank")
        return normalized

    @field_validator("quantity_text", "category", "reason")
    @classmethod
    def normalize_optional_text(cls, value: str | None) -> str | None:
        if value is None:
            return None
        return value.strip() or None


class MealPlanItem(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    date: str
    meal_type: Literal["déjeuner", "dîner"]
    recipe_name: str = Field(max_length=160)
    technical_sheet: RecipeTechnicalSheet | None = None

    @field_validator("date")
    @classmethod
    def date_must_be_an_iso_calendar_date(cls, value: str) -> str:
        calendar_date.fromisoformat(value)
        return value

    @field_validator("recipe_name")
    @classmethod
    def recipe_name_must_not_be_blank(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("meal plan recipe name must not be blank")
        return normalized


class ShoppingListProposal(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    type: Literal["shopping_list"]
    contract: Literal[SHOPPING_PROPOSAL_CONTRACT_V1, SHOPPING_PROPOSAL_CONTRACT_V2]
    title: str = Field(max_length=120)
    items: list[ShoppingListItemDraft] = Field(min_length=1, max_length=100)
    meal_plan: list[MealPlanItem] | None = None

    @field_validator("meal_plan")
    @classmethod
    def weekly_plan_must_have_fourteen_meals(cls, value: list[MealPlanItem] | None) -> list[MealPlanItem] | None:
        if value is not None and len(value) != 14:
            raise ValueError("weekly meal plan must contain exactly 14 meals")
        return value

    @model_validator(mode="after")
    def v2_weekly_plan_requires_one_technical_sheet_per_meal(self) -> "ShoppingListProposal":
        if self.contract == SHOPPING_PROPOSAL_CONTRACT_V2:
            if self.meal_plan is None or any(meal.technical_sheet is None for meal in self.meal_plan):
                raise ValueError("weekly shopping proposal v2 requires a technical sheet for every meal")
            if len({(meal.date, meal.meal_type) for meal in self.meal_plan}) != 14:
                raise ValueError("weekly shopping proposal v2 requires fourteen distinct meal slots")
        return self

    @field_validator("title")
    @classmethod
    def title_must_not_be_blank(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("shopping list title must not be blank")
        return normalized


class ShoppingListItem(BaseModel):
    item_id: str
    label: str
    quantity_text: str | None = None
    category: str | None = None
    reason: str | None = None
    aisle: str = "Autres"
    checked: bool


class ShoppingSuggestion(BaseModel):
    label: str
    quantity_text: str | None = None
    aisle: str


class ShoppingList(BaseModel):
    list_id: str
    title: str
    status: Literal["active", "completed"]
    items: list[ShoppingListItem]
