from dataclasses import dataclass
from datetime import date
from typing import Any

from gaston.domain.intents import Proposal


class MenuEffectValidationError(ValueError):
    pass


@dataclass(frozen=True)
class ConfirmedMenuEntry:
    proposal_id: str
    date: str
    meal_type: str
    recipe_name: str
    recipe: dict[str, Any]

    @classmethod
    def from_proposal(cls, proposal: Proposal) -> "ConfirmedMenuEntry":
        details = proposal.details
        recipe = details.get("recipe")
        slot = details.get("menu_slot")
        if not isinstance(recipe, dict):
            raise MenuEffectValidationError("recipe is required for a menu effect")
        if not isinstance(slot, dict):
            raise MenuEffectValidationError("menu_slot is required for a menu effect")
        if slot.get("timezone") != "Europe/Paris":
            raise MenuEffectValidationError("menu_slot.timezone must be Europe/Paris")
        raw_date = slot.get("date")
        if not isinstance(raw_date, str):
            raise MenuEffectValidationError("menu_slot.date must be an ISO date")
        try:
            date.fromisoformat(raw_date)
        except ValueError as error:
            raise MenuEffectValidationError("menu_slot.date must be an ISO date") from error
        meal_type = slot.get("meal_type")
        if meal_type not in {"déjeuner", "dîner"}:
            raise MenuEffectValidationError("menu_slot.meal_type must be déjeuner or dîner")

        required_recipe_fields = {
            "name",
            "status",
            "type_repas",
            "portions",
            "objective",
            "source",
            "description",
            "planning",
            "compatibility",
            "ingredients",
            "shopping_impact",
            "preparation",
            "attention_points",
            "service_and_variants",
            "conservation",
            "traceability",
        }
        missing = sorted(field for field in required_recipe_fields if field not in recipe)
        if missing:
            raise MenuEffectValidationError(f"recipe is missing required fields: {', '.join(missing)}")
        recipe_name = recipe.get("name")
        if not isinstance(recipe_name, str) or not recipe_name.strip():
            raise MenuEffectValidationError("recipe.name must not be blank")
        return cls(
            proposal_id=proposal.proposal_id,
            date=raw_date,
            meal_type=meal_type,
            recipe_name=recipe_name.strip(),
            recipe=recipe,
        )
