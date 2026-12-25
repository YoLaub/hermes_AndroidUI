from gaston.domain.intents import Proposal
from gaston.domain.menu_effects import ConfirmedMenuEntry, MenuEffectValidationError


def complete_recipe() -> dict[str, object]:
    return {
        "name": "Sarrasin et légumes",
        "status": "proposée",
        "type_repas": "dîner",
        "portions": 4,
        "objective": "repas familial",
        "source": "proposition Gaston",
        "description": "Repas proposé.",
        "planning": {"preparation_active": "à vérifier", "cooking_or_waiting": "non applicable", "duration_total": "à vérifier", "difficulty": "à vérifier", "essential_equipment": ["à vérifier"], "ideal_moment": "à vérifier"},
        "compatibility": {"gluten": {"status": "à vérifier", "detail": "à vérifier"}, "allergens": {"status": "à vérifier", "detail": "à vérifier"}, "preferences": {"status": "à vérifier", "detail": "à vérifier"}, "meal_balance": "à vérifier"},
        "ingredients": [{"name": "sarrasin", "quantity": "à vérifier", "unit": "", "status": "à vérifier", "note": "à vérifier"}],
        "shopping_impact": {"add_after_parent_confirmation": "à déterminer", "prioritize_from_stock": "aucun identifié"},
        "preparation": ["À vérifier avant préparation."],
        "attention_points": "à vérifier",
        "service_and_variants": {"serve_with": "non applicable", "quick_variant": "non applicable", "low_gluten_variant": "à vérifier", "leftovers": "non applicable"},
        "conservation": {"storage": "à vérifier", "indicative_duration": "à vérifier", "reheating": "non applicable", "planned_leftovers": "non applicable"},
        "traceability": {"proposed_by": "Gaston", "validated_by": "en attente", "last_try": "jamais", "family_feedback": "à tester", "revision_requested": "aucune"},
    }


def proposal(details: dict[str, object]) -> Proposal:
    return Proposal(proposal_id="proposal-1", status="pending_confirmation", effect="Ajouter au menu", durable_change_applied=False, details=details, owner_parent_id="parent")


def test_complete_recipe_with_paris_menu_slot_is_accepted() -> None:
    entry = ConfirmedMenuEntry.from_proposal(proposal({"recipe": complete_recipe(), "menu_slot": {"date": "2026-08-28", "meal_type": "dîner", "timezone": "Europe/Paris"}}))

    assert entry.date == "2026-08-28"
    assert entry.meal_type == "dîner"
    assert entry.recipe_name == "Sarrasin et légumes"


def test_recipe_without_explicit_menu_slot_is_rejected() -> None:
    try:
        ConfirmedMenuEntry.from_proposal(proposal({"recipe": complete_recipe()}))
    except MenuEffectValidationError as error:
        assert "menu_slot" in str(error)
    else:
        raise AssertionError("a menu effect must require an explicit slot")


def test_recipe_with_missing_required_section_is_rejected() -> None:
    recipe = complete_recipe()
    del recipe["ingredients"]

    try:
        ConfirmedMenuEntry.from_proposal(proposal({"recipe": recipe, "menu_slot": {"date": "2026-08-28", "meal_type": "dîner", "timezone": "Europe/Paris"}}))
    except MenuEffectValidationError as error:
        assert "ingredients" in str(error)
    else:
        raise AssertionError("an incomplete recipe must not alter the menu")
