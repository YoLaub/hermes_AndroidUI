import pytest
from gaston.domain.recipe_book import RecipeBookEntry
from pydantic import ValidationError


def entry(**overrides: object) -> RecipeBookEntry:
    fields: dict[str, object] = {
        "recipe_id": "recipe-1",
        "name": "Poulet rôti aux légumes",
        "categories": ["dîner"],
        "portions": 4,
        "planning": {
            "preparation_active": "15 min",
            "cooking_or_waiting": "35 min",
            "duration_total": "50 min",
            "difficulty": "facile",
            "essential_equipment": ["four"],
        },
        "ingredients": [{"name": "poulet", "quantity": "800", "unit": "g", "note": "morceaux"}],
        "preparation": ["Préchauffer le four."],
        "attention_points": "Vérifier la cuisson complète.",
    }
    fields.update(overrides)
    return RecipeBookEntry.model_validate(fields)


def test_valid_entry_round_trips() -> None:
    saved = entry()
    assert saved.name == "Poulet rôti aux légumes"
    assert saved.categories == ["dîner"]


def test_a_recipe_can_belong_to_several_categories() -> None:
    saved = entry(categories=["déjeuner", "dîner"])
    assert saved.categories == ["déjeuner", "dîner"]


def test_at_least_one_category_is_required() -> None:
    with pytest.raises(ValidationError):
        entry(categories=[])


def test_duplicate_categories_are_collapsed() -> None:
    saved = entry(categories=["dîner", "dîner", "déjeuner"])
    assert saved.categories == ["dîner", "déjeuner"]


def test_category_is_restricted_to_the_closed_list() -> None:
    with pytest.raises(ValidationError):
        entry(categories=["brunch"])


def test_name_must_not_be_blank() -> None:
    with pytest.raises(ValidationError):
        entry(name="   ")


def test_to_recipe_dict_matches_the_shape_gaston_produces() -> None:
    from gaston.domain.today import RecipeTechnicalSheet

    recipe = entry().to_recipe_dict()
    assert recipe["name"] == "Poulet rôti aux légumes"
    assert RecipeTechnicalSheet.from_confirmed_recipe(recipe) is not None


def test_to_recipe_dict_carries_every_category() -> None:
    recipe = entry(categories=["déjeuner", "dîner"]).to_recipe_dict()
    assert recipe["type_repas"] == "déjeuner, dîner"


def test_to_recipe_dict_is_complete_enough_to_confirm_into_the_menu() -> None:
    """A book-swap proposal must be confirmable exactly like a Gaston one: the wiki
    writer requires the full recipe shape (status, type_repas, objective, source,
    description, compatibility, shopping_impact, service_and_variants, conservation,
    traceability), not just the technical-sheet subset."""
    from gaston.domain.intents import Proposal
    from gaston.domain.menu_effects import ConfirmedMenuEntry

    recipe = entry().to_recipe_dict()
    proposal = Proposal(
        proposal_id="proposal-1",
        status="pending_confirmation",
        effect="Retenir la recette du book pour examen parental",
        durable_change_applied=False,
        owner_parent_id="parent",
        details={"recipe": recipe, "menu_slot": {"date": "2026-09-03", "meal_type": "dîner", "timezone": "Europe/Paris"}},
    )

    confirmed = ConfirmedMenuEntry.from_proposal(proposal)

    assert confirmed.recipe_name == "Poulet rôti aux légumes"
