"""The family's own recipe library — an alternative to what Gaston proposes.

An entry mirrors `family.recipe-technical-sheet/v1` field for field (same names,
same bounds) so the editing card and the reading card are identical to Gaston's,
and so `to_recipe_dict()` produces exactly the shape `/api/gaston/menu/regenerations`
already validates with `RecipeTechnicalSheet.from_confirmed_recipe`.
"""

from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator

from gaston.domain.today import RecipeIngredient

RecipeBookCategory = Literal[
    "petit-déjeuner", "déjeuner", "dîner", "collation", "accompagnement", "dessert", "batch-cooking"
]


class RecipeBookPlanning(BaseModel):
    model_config = ConfigDict(strict=True)

    preparation_active: str = Field(min_length=1, max_length=80)
    cooking_or_waiting: str = Field(min_length=1, max_length=80)
    duration_total: str = Field(min_length=1, max_length=80)
    difficulty: str = Field(min_length=1, max_length=40)
    essential_equipment: list[str] = Field(min_length=1, max_length=20)

    @field_validator("preparation_active", "cooking_or_waiting", "duration_total", "difficulty")
    @classmethod
    def has_nonblank_scalar_text(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("required planning text must not be blank")
        return value.strip()

    @field_validator("essential_equipment")
    @classmethod
    def has_only_bounded_equipment(cls, values: list[str]) -> list[str]:
        if any(not value.strip() or len(value) > 80 for value in values):
            raise ValueError("equipment entries must be nonblank and bounded")
        return [value.strip() for value in values]


class RecipeBookEntry(BaseModel):
    model_config = ConfigDict(strict=True)

    recipe_id: str = Field(min_length=1, max_length=64)
    name: str = Field(min_length=1, max_length=120)
    categories: list[RecipeBookCategory] = Field(min_length=1, max_length=7)
    portions: int = Field(ge=1, le=20)
    planning: RecipeBookPlanning
    ingredients: list[RecipeIngredient] = Field(min_length=1, max_length=100)
    preparation: list[str] = Field(min_length=1, max_length=30)
    attention_points: str = Field(default="", max_length=1000)
    """Optional — a parent building the family's own book may have nothing worth
    flagging (unlike Gaston's own generated technical sheet, this one is filled by
    hand and blank is a legitimate, common answer, not a missing one)."""
    revision: int = Field(default=1, ge=1)
    """Server-managed optimistic-concurrency counter, starting at 1 on creation and
    incremented by one on every successful update. See
    app-gaston-hermes/SPEC-gaston-hermes.md §5, "Family state consistency (v1)": a client
    that read a recipe at revision N and wants to guard its own edit against a
    concurrent one from the other parent sends that N back as `expected_revision`
    on the PUT body; a mismatch is a 409, never a silent overwrite."""
    updated_at: str | None = Field(default=None)
    """ISO 8601 UTC timestamp of the last write, set server-side. `None` only for
    an entry created before this field existed."""

    @field_validator("name")
    @classmethod
    def has_nonblank_scalar_text(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("required text must not be blank")
        return value.strip()

    @field_validator("attention_points")
    @classmethod
    def strip_optional_attention_points(cls, value: str) -> str:
        return value.strip()

    @field_validator("preparation")
    @classmethod
    def has_only_bounded_preparation_steps(cls, values: list[str]) -> list[str]:
        if any(not value.strip() or len(value) > 1000 for value in values):
            raise ValueError("preparation steps must be nonblank and bounded")
        return [value.strip() for value in values]

    @field_validator("categories")
    @classmethod
    def has_no_duplicate_categories(cls, values: list[str]) -> list[str]:
        """A gratin is déjeuner and dîner alike — several categories are a normal
        answer, but the same one twice is just noise."""
        deduplicated: list[str] = []
        for value in values:
            if value not in deduplicated:
                deduplicated.append(value)
        return deduplicated

    def to_recipe_dict(self) -> dict[str, object]:
        """The full shape a confirmed menu entry needs, not just the technical-sheet
        subset: `ConfirmedMenuEntry.from_proposal` requires every one of these keys
        to be present before a book-swap proposal can be stored as a menu entry
        menu, exactly like a Gaston-generated recipe already carries them. The book
        editor itself only asks for the technical-sheet fields — the rest are filled
        with defaults appropriate to an already-curated family recipe."""
        return {
            "name": self.name,
            "status": "approuvée",
            "type_repas": ", ".join(self.categories),
            "portions": self.portions,
            "objective": "repas familial",
            "source": "famille",
            "description": self.name,
            "planning": self.planning.model_dump(),
            "compatibility": {},
            "ingredients": [ingredient.model_dump() for ingredient in self.ingredients],
            "shopping_impact": {},
            "preparation": self.preparation,
            "attention_points": self.attention_points,
            "service_and_variants": {},
            "conservation": {},
            "traceability": {"proposed_by": "parent"},
        }
