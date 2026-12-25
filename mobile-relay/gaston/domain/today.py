from math import isfinite
from typing import Literal

from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    ValidationError,
    field_validator,
    model_validator,
)

RECIPE_TECHNICAL_SHEET_CONTRACT = "family.recipe-technical-sheet/v1"
RECIPE_TECHNICAL_SHEET_V2_CONTRACT = "family.recipe-technical-sheet/v2"


class RecipeIngredient(BaseModel):
    model_config = ConfigDict(strict=True)

    name: str = Field(min_length=1, max_length=200)
    quantity: str = Field(min_length=1, max_length=80)
    unit: str = Field(default="", max_length=40)
    note: str = Field(default="", max_length=200)

    @field_validator("name", "quantity")
    @classmethod
    def has_nonblank_required_text(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("required ingredient text must not be blank")
        return value.strip()

    @classmethod
    def from_recipe_ingredient(cls, ingredient: object) -> "RecipeIngredient":
        if not isinstance(ingredient, dict):
            raise ValueError("ingredient must be an object")
        quantity = ingredient.get("quantity")
        if (
            not isinstance(quantity, (str, int, float))
            or isinstance(quantity, bool)
            or isinstance(quantity, float) and not isfinite(quantity)
        ):
            raise ValueError("ingredient quantity is invalid")
        return cls(
            name=ingredient.get("name"),
            quantity=str(quantity),
            unit=ingredient.get("unit", ""),
            note=ingredient.get("note", ""),
        )


class RecipeTechnicalSheet(BaseModel):
    model_config = ConfigDict(strict=True)

    contract: Literal[RECIPE_TECHNICAL_SHEET_CONTRACT] = RECIPE_TECHNICAL_SHEET_CONTRACT
    portions: int = Field(ge=1, le=20)
    preparation_active: str = Field(min_length=1, max_length=80)
    cooking_or_waiting: str = Field(min_length=1, max_length=80)
    duration_total: str = Field(min_length=1, max_length=80)
    difficulty: str = Field(min_length=1, max_length=40)
    essential_equipment: list[str] = Field(min_length=1, max_length=20)
    ingredients: list[RecipeIngredient] = Field(min_length=1, max_length=100)
    preparation: list[str] = Field(min_length=1, max_length=30)
    attention_points: str = Field(default="", max_length=1000)
    """Optional — a parent's own book entry may legitimately have nothing to flag;
    see app-gaston-hermes/SPEC-gaston-hermes.md."""

    @field_validator("preparation_active", "cooking_or_waiting", "duration_total", "difficulty")
    @classmethod
    def has_nonblank_scalar_text(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("required technical sheet text must not be blank")
        return value.strip()

    @field_validator("attention_points")
    @classmethod
    def strip_optional_attention_points(cls, value: str) -> str:
        return value.strip()

    @field_validator("essential_equipment")
    @classmethod
    def has_only_bounded_equipment(cls, values: list[str]) -> list[str]:
        if any(not value.strip() or len(value) > 80 for value in values):
            raise ValueError("equipment entries must be nonblank and bounded")
        return [value.strip() for value in values]

    @field_validator("preparation")
    @classmethod
    def has_only_bounded_preparation_steps(cls, values: list[str]) -> list[str]:
        if any(not value.strip() or len(value) > 1000 for value in values):
            raise ValueError("preparation steps must be nonblank and bounded")
        return [value.strip() for value in values]

    @classmethod
    def from_confirmed_recipe(cls, recipe: object) -> "RecipeTechnicalSheetV2 | RecipeTechnicalSheet | None":
        """The v1 sheet of a confirmed recipe, or the v2 sheet when the recipe also carries
        valid `step_details`. Step details only enrich a sheet that is already valid on its own:
        broken ones are dropped (the v1 sheet stays), and they never rescue an invalid recipe."""
        if not isinstance(recipe, dict):
            return None
        planning = recipe.get("planning")
        ingredients = recipe.get("ingredients")
        preparation = recipe.get("preparation")
        if not isinstance(planning, dict) or not isinstance(ingredients, list) or not isinstance(preparation, list):
            return None
        try:
            sheet = RecipeTechnicalSheet(
                portions=recipe.get("portions"),
                preparation_active=planning.get("preparation_active"),
                cooking_or_waiting=planning.get("cooking_or_waiting"),
                duration_total=planning.get("duration_total"),
                difficulty=planning.get("difficulty"),
                essential_equipment=planning.get("essential_equipment"),
                ingredients=[RecipeIngredient.from_recipe_ingredient(ingredient) for ingredient in ingredients],
                preparation=preparation,
                attention_points=recipe.get("attention_points"),
            )
        except (TypeError, ValueError, ValidationError):
            return None
        return _with_step_details(sheet, recipe.get("step_details"))


class RecipeStepDetail(BaseModel):
    """What one preparation step needs, so a cooking screen can show it with the step."""

    model_config = ConfigDict(strict=True, extra="forbid")

    ingredients: list[str] = Field(default_factory=list, max_length=20)
    equipment: list[str] = Field(default_factory=list, max_length=10)
    timer_seconds: int | None = Field(default=None, ge=1, le=86_400)

    @field_validator("ingredients", "equipment")
    @classmethod
    def has_only_bounded_text(cls, values: list[str], info) -> list[str]:
        limit = 120 if info.field_name == "ingredients" else 80
        if any(not value.strip() or len(value) > limit for value in values):
            raise ValueError("step detail entries must be nonblank and bounded")
        return [value.strip() for value in values]


class RecipeTechnicalSheetV2(RecipeTechnicalSheet):
    """`family.recipe-technical-sheet/v2`: the v1 sheet plus one `step_details` entry per step."""

    contract: Literal[RECIPE_TECHNICAL_SHEET_V2_CONTRACT] = RECIPE_TECHNICAL_SHEET_V2_CONTRACT
    step_details: list[RecipeStepDetail] = Field(min_length=1, max_length=30)

    @model_validator(mode="after")
    def has_one_detail_per_step(self) -> "RecipeTechnicalSheetV2":
        if len(self.step_details) != len(self.preparation):
            raise ValueError("step_details must have exactly one entry per preparation step")
        return self


def _with_step_details(sheet: RecipeTechnicalSheet, step_details: object) -> RecipeTechnicalSheetV2 | RecipeTechnicalSheet:
    if step_details is None:
        return sheet
    try:
        return RecipeTechnicalSheetV2.model_validate(
            {**sheet.model_dump(exclude={"contract"}), "contract": RECIPE_TECHNICAL_SHEET_V2_CONTRACT, "step_details": step_details}
        )
    except ValidationError:
        return sheet


def parse_technical_sheet(raw: object) -> RecipeTechnicalSheetV2 | RecipeTechnicalSheet | None:
    """A persisted sheet, v1 or v2. A v2 sheet whose `step_details` are broken is read as the v1
    sheet it contains; anything else that is not a valid sheet is None."""
    if not isinstance(raw, dict):
        return None
    if raw.get("contract") == RECIPE_TECHNICAL_SHEET_V2_CONTRACT:
        try:
            return RecipeTechnicalSheetV2.model_validate(raw)
        except ValidationError:
            raw = {**{key: value for key, value in raw.items() if key != "step_details"}, "contract": RECIPE_TECHNICAL_SHEET_CONTRACT}
    try:
        return RecipeTechnicalSheet.model_validate(raw)
    except ValidationError:
        return None


class WeekMeal(BaseModel):
    date: str
    meal_type: str
    recipe_name: str
    technical_sheet: RecipeTechnicalSheetV2 | RecipeTechnicalSheet | None = None
    """V2 listed first: serialising a v2 instance under the v1 type would drop its step details."""
    drawing_id: str | None = None
    """Set once the dish has a drawing, to read with `GET /dish-drawings/{drawing_id}`."""


class TodayView(BaseModel):
    meals: list[str] = Field(default_factory=list)
    week_meals: list[WeekMeal] = Field(default_factory=list)
    tasks: list[str] = Field(default_factory=list)
    alerts: list[str] = Field(default_factory=list)
    pending_confirmations: list[str] = Field(default_factory=list)
