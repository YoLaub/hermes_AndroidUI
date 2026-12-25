"""A parent's recipe, structured by the model as a non-durable draft.

The shape mirrors gaston-family-api's recipe book entry, but every field is optional with a
safe default; the model is asked to fill every field and to name the ones it had to estimate, and
the draft goes back to the parent, who reviews it before saving.
What the model returns is cleaned rather than refused (unknown categories dropped, text
clipped to the API's limits, numbers coerced) so a usable transcription is never lost over a
stray key or a long sentence; only a draft without a name is rejected.
"""

from typing import Annotated, Any

from pydantic import BaseModel, BeforeValidator, ConfigDict, Field, field_validator

RECIPE_CATEGORIES = ("petit-déjeuner", "déjeuner", "dîner", "collation", "accompagnement", "dessert", "batch-cooking")
MAX_RECIPE_TEXT = 4000
ESTIMABLE_FIELDS = (
    "categories", "portions", "preparation_active", "cooking_or_waiting", "duration_total", "difficulty", "essential_equipment",
)


def _clip(limit: int) -> BeforeValidator:
    def clip(value: Any) -> Any:
        if isinstance(value, bool):
            return value
        if isinstance(value, (int, float)):
            value = str(value)
        return value.strip()[:limit] if isinstance(value, str) else value

    return BeforeValidator(clip)


def _texts(value: Any, *, limit: int, max_items: int) -> list[str]:
    if not isinstance(value, list):
        return []
    cleaned = [item.strip()[:limit] for item in value if isinstance(item, str) and item.strip()]
    return cleaned[:max_items]


class _Lenient(BaseModel):
    model_config = ConfigDict(extra="ignore", coerce_numbers_to_str=True)


class RecipeStructureRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    text: str = Field(min_length=1, max_length=MAX_RECIPE_TEXT)


class RecipeIngredientDraft(_Lenient):
    name: Annotated[str, _clip(200), Field(min_length=1)]
    quantity: Annotated[str, _clip(80)] = ""
    unit: Annotated[str, _clip(40)] = ""
    note: Annotated[str, _clip(200)] = ""


class RecipePlanningDraft(_Lenient):
    preparation_active: Annotated[str, _clip(80)] = ""
    cooking_or_waiting: Annotated[str, _clip(80)] = ""
    duration_total: Annotated[str, _clip(80)] = ""
    difficulty: Annotated[str, _clip(40)] = ""
    essential_equipment: list[str] = Field(default_factory=list)

    @field_validator("essential_equipment", mode="before")
    @classmethod
    def clean_equipment(cls, value: Any) -> list[str]:
        return _texts(value, limit=80, max_items=20)


class RecipeDraft(_Lenient):
    name: Annotated[str, _clip(120), Field(min_length=1)]
    categories: list[str] = Field(default_factory=list)
    portions: int = 4
    planning: RecipePlanningDraft = Field(default_factory=RecipePlanningDraft)
    ingredients: list[RecipeIngredientDraft] = Field(default_factory=list)
    preparation: list[str] = Field(default_factory=list)
    attention_points: Annotated[str, _clip(1000)] = ""
    # What the parent did not say and the model had to estimate, so the app can ask for a second look.
    estimated_fields: list[str] = Field(default_factory=list)

    @field_validator("estimated_fields", mode="before")
    @classmethod
    def keep_known_estimated_fields(cls, value: Any) -> list[str]:
        known = [item for item in (value if isinstance(value, list) else []) if item in ESTIMABLE_FIELDS]
        return list(dict.fromkeys(known))

    @field_validator("categories", mode="before")
    @classmethod
    def keep_known_categories(cls, value: Any) -> list[str]:
        known = [item for item in (value if isinstance(value, list) else []) if item in RECIPE_CATEGORIES]
        return list(dict.fromkeys(known))

    @field_validator("portions", mode="before")
    @classmethod
    def clamp_portions(cls, value: Any) -> int:
        try:
            return min(20, max(1, int(value)))
        except (TypeError, ValueError):
            return 4

    @field_validator("ingredients", mode="before")
    @classmethod
    def keep_named_ingredients(cls, value: Any) -> list[Any]:
        if not isinstance(value, list):
            return []
        return [item for item in value if isinstance(item, dict) and str(item.get("name") or "").strip()][:100]

    @field_validator("preparation", mode="before")
    @classmethod
    def clean_steps(cls, value: Any) -> list[str]:
        return _texts(value, limit=1000, max_items=30)

    @field_validator("planning", mode="before")
    @classmethod
    def planning_may_be_missing(cls, value: Any) -> Any:
        return value if isinstance(value, dict) else {}
