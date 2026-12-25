import pytest
from gaston.domain.shopping import ShoppingListProposal
from gaston.domain.today import RecipeTechnicalSheet
from pydantic import ValidationError

V1 = "family.shopping-proposal/v1"
V2 = "family.shopping-proposal/v2"


def _sheet() -> dict[str, object]:
    return {
        "contract": "family.recipe-technical-sheet/v1", "portions": 4,
        "preparation_active": "15 min", "cooking_or_waiting": "20 min", "duration_total": "35 min", "difficulty": "facile",
        "essential_equipment": ["casserole"], "ingredients": [{"name": "lentilles", "quantity": "300", "unit": "g", "note": ""}],
        "preparation": ["Cuire les lentilles."], "attention_points": "Vérifier la cuisson.",
    }


def _weekly_plan(*, include_sheets: bool) -> list[dict[str, object]]:
    return [
        {"date": f"2026-09-{day:02d}", "meal_type": meal_type, "recipe_name": f"Repas {day}-{meal_type}", **({"technical_sheet": _sheet()} if include_sheets else {})}
        for day in range(1, 8) for meal_type in ("déjeuner", "dîner")
    ]


def test_shopping_list_proposal_accepts_parent_facing_items() -> None:
    proposal = ShoppingListProposal.model_validate({"type": "shopping_list", "contract": V1, "title": "Courses de la semaine", "items": [{"label": "tomates", "quantity_text": "6", "category": "Fruits et légumes", "reason": "repas prévus"}]})
    assert proposal.items[0].label == "tomates"


@pytest.mark.parametrize("contract", [None, "unversioned"])
def test_shopping_list_proposal_requires_a_supported_contract(contract: str | None) -> None:
    payload: dict[str, object] = {"type": "shopping_list", "title": "Courses", "items": [{"label": "tomates"}]}
    if contract is not None:
        payload["contract"] = contract
    with pytest.raises(ValidationError):
        ShoppingListProposal.model_validate(payload)


@pytest.mark.parametrize("payload", [
    {"type": "shopping_list", "contract": V1, "title": "Courses", "items": []},
    {"type": "shopping_list", "contract": V1, "title": "  ", "items": [{"label": "tomates"}]},
    {"type": "shopping_list", "contract": V1, "title": "Courses", "items": [{"label": "  "}]},
])
def test_shopping_list_proposal_rejects_empty_parent_visible_content(payload: dict[str, object]) -> None:
    with pytest.raises(ValidationError):
        ShoppingListProposal.model_validate(payload)


def test_legacy_v1_weekly_plan_remains_readable_with_titles_only() -> None:
    proposal = ShoppingListProposal.model_validate({"type": "shopping_list", "contract": V1, "title": "Semaine", "items": [{"label": "tomates"}], "meal_plan": _weekly_plan(include_sheets=False)})
    assert len(proposal.meal_plan or []) == 14
    assert proposal.meal_plan[0].technical_sheet is None


def test_v2_weekly_plan_requires_a_valid_technical_sheet_for_every_meal() -> None:
    payload = {"type": "shopping_list", "contract": V2, "title": "Semaine", "items": [{"label": "tomates"}], "meal_plan": _weekly_plan(include_sheets=True)}
    proposal = ShoppingListProposal.model_validate(payload)
    assert isinstance(proposal.meal_plan[0].technical_sheet, RecipeTechnicalSheet)
    del payload["meal_plan"][0]["technical_sheet"]
    with pytest.raises(ValidationError):
        ShoppingListProposal.model_validate(payload)


def test_weekly_shopping_proposal_requires_fourteen_named_meal_slots() -> None:
    payload = {"type": "shopping_list", "contract": V1, "title": "Semaine", "items": [{"label": "tomates"}], "meal_plan": _weekly_plan(include_sheets=False)}
    assert len(ShoppingListProposal.model_validate(payload).meal_plan or []) == 14
    payload["meal_plan"] = payload["meal_plan"][:-1]
    with pytest.raises(ValidationError):
        ShoppingListProposal.model_validate(payload)
