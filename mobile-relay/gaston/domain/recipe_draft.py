"""A recipe read from a parent's own words, returned to the app to review before it is saved.

It has the shape of a recipe book entry minus the server-managed fields, but is lenient where
the entry is strict: Gaston may leave a field blank and the editor then says what is missing.
Nothing here is stored; saving still goes through `POST /api/gaston/recipe-book` on the parent's tap.
"""

from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from gaston.domain.recipe_book import RecipeBookCategory

MAX_RECIPE_TEXT = 4000


class RecipeDraftRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")

    text: str = Field(min_length=1, max_length=MAX_RECIPE_TEXT)

    @field_validator("text")
    @classmethod
    def text_must_say_something(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("text must not be blank")
        return value.strip()


class RecipeDraftIngredient(BaseModel):
    model_config = ConfigDict(extra="ignore")

    name: str = Field(min_length=1, max_length=200)
    quantity: str = Field(default="", max_length=80)
    unit: str = Field(default="", max_length=40)
    note: str = Field(default="", max_length=200)


class RecipeDraftPlanning(BaseModel):
    model_config = ConfigDict(extra="ignore")

    preparation_active: str = Field(default="", max_length=80)
    cooking_or_waiting: str = Field(default="", max_length=80)
    duration_total: str = Field(default="", max_length=80)
    difficulty: str = Field(default="", max_length=40)
    essential_equipment: list[str] = Field(default_factory=list, max_length=20)


EstimatedField = Literal[
    "categories", "portions", "preparation_active", "cooking_or_waiting", "duration_total", "difficulty", "essential_equipment"
]


class RecipeBookDraft(BaseModel):
    model_config = ConfigDict(extra="ignore")

    name: str = Field(min_length=1, max_length=120)
    categories: list[RecipeBookCategory] = Field(default_factory=list, max_length=7)
    portions: int = Field(default=4, ge=1, le=20)
    planning: RecipeDraftPlanning = Field(default_factory=RecipeDraftPlanning)
    ingredients: list[RecipeDraftIngredient] = Field(default_factory=list, max_length=100)
    preparation: list[str] = Field(default_factory=list, max_length=30)
    attention_points: str = Field(default="", max_length=1000)
    estimated_fields: list[EstimatedField] = Field(default_factory=list)
    """What the parent did not say and Gaston estimated, so the app can ask for a second look."""
