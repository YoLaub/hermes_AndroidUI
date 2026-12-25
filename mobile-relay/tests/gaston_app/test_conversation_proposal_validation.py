from gaston.api.conversations import (
    _is_displayable_pending_proposal,
    _validate_conversation_proposal,
)


def _shopping_details() -> dict[str, object]:
    return {
        "type": "shopping_list",
        "contract": "family.shopping-proposal/v1",
        "title": "Courses de la semaine",
        "items": [{"label": "lait", "quantity_text": None, "category": "Frais", "reason": None}],
    }


def test_explicit_shopping_request_rejects_a_generic_proposal() -> None:
    try:
        _validate_conversation_proposal({"summary": "texte libre"}, requested_output="shopping_list")
    except ValueError as error:
        assert "shopping" in str(error)
    else:
        raise AssertionError("A generic proposal must not be persisted for a shopping request")


def test_explicit_weekly_request_requires_fourteen_meals() -> None:
    details = _shopping_details()
    details["meal_plan"] = [{"date": "2026-09-01", "meal_type": "déjeuner", "recipe_name": "Repas"}]
    try:
        _validate_conversation_proposal(details, requested_output="weekly_meal_plan_with_shopping_list")
    except ValueError as error:
        assert "14" in str(error)
    else:
        raise AssertionError("A weekly plan without fourteen meals must not be persisted")


def _fourteen_meals() -> list[dict[str, object]]:
    from datetime import date, timedelta

    start = date(2026, 9, 7)
    return [
        {
            "date": (start + timedelta(days=day)).isoformat(),
            "meal_type": meal_type,
            "recipe_name": f"Repas {day}-{meal_type}",
            "technical_sheet": {
                "contract": "family.recipe-technical-sheet/v1",
                "portions": 4, "preparation_active": "15 min", "cooking_or_waiting": "20 min",
                "duration_total": "35 min", "difficulty": "facile", "essential_equipment": ["four"],
                "ingredients": [{"name": "x", "quantity": "1", "unit": "u", "note": ""}],
                "preparation": ["Cuire."], "attention_points": "Rien.",
            },
        }
        for day in range(7)
        for meal_type in ("déjeuner", "dîner")
    ]


def test_a_weekly_plan_on_the_v2_contract_is_accepted() -> None:
    details = _shopping_details()
    details["contract"] = "family.shopping-proposal/v2"
    details["meal_plan"] = _fourteen_meals()

    result = _validate_conversation_proposal(details, requested_output="weekly_meal_plan_with_shopping_list")

    assert result["contract"] == "family.shopping-proposal/v2"
    assert len(result["meal_plan"]) == 14


def test_displayable_pending_proposal_excludes_generic_brouillons() -> None:
    assert not _is_displayable_pending_proposal({"summary": "texte libre"})
    assert _is_displayable_pending_proposal(_shopping_details())
    assert _is_displayable_pending_proposal({"recipe": {"name": "Soupe"}})
    assert _is_displayable_pending_proposal({"type": "report_stock", "label": "œufs"})


def test_a_shopping_request_drops_items_the_family_already_holds() -> None:
    details = _shopping_details()
    details["items"] = [
        {"label": "lait", "quantity_text": None, "category": None, "reason": None},
        {"label": "pain", "quantity_text": None, "category": None, "reason": None},
    ]

    validated = _validate_conversation_proposal(
        details,
        requested_output="shopping_list",
        stock=[{"label": "lait", "availability": "confirmed"}, {"label": "pain", "availability": "out"}],
    )

    assert [item["label"] for item in validated["items"]] == ["pain"]


def test_a_weekly_plan_lists_the_recipe_ingredients_missing_from_the_stock() -> None:
    details = _shopping_details()
    details["contract"] = "family.shopping-proposal/v2"
    details["meal_plan"] = _fourteen_meals()

    validated = _validate_conversation_proposal(
        details, requested_output="weekly_meal_plan_with_shopping_list", stock=[]
    )

    assert [item["label"] for item in validated["items"]] == ["x", "lait"]
    assert validated["items"][0]["quantity_text"] == "14 u"
