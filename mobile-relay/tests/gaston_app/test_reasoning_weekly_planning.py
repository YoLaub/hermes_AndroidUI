import json

import pytest
from gaston.reasoning.hermes import HermesResponsesClient, HermesSettings, WeeklyPlanningOutputError
from gaston.reasoning.weekly_planning_models import WeeklyPlanningProduceRequest


def _output(text: str) -> dict[str, object]:
    return {"output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]}


def _technical_sheet() -> dict[str, object]:
    return {
        "contract": "family.recipe-technical-sheet/v1", "portions": 4,
        "preparation_active": "15 min", "cooking_or_waiting": "20 min", "duration_total": "35 min", "difficulty": "facile",
        "essential_equipment": ["casserole"], "ingredients": [{"name": "lentilles", "quantity": "300", "unit": "g", "note": ""}],
        "preparation": ["Cuire les lentilles."], "attention_points": "Vérifier la cuisson.",
    }


def _meal_plan() -> list[dict[str, object]]:
    return [
        {
            "date": f"2026-09-{1 + index // 2:02d}",
            "meal_type": "déjeuner" if index % 2 == 0 else "dîner",
            "recipe_name": "Soupe confirmée" if index == 1 else f"Repas {index + 1}",
            "technical_sheet": _technical_sheet(),
        }
        for index in range(14)
    ]


def _proposal(**overrides: object) -> dict[str, object]:
    proposal: dict[str, object] = {
        "contract": "family.shopping-proposal/v2",
        "type": "shopping_list",
        "title": "Courses de la semaine",
        "items": [{"label": "Lentilles", "quantity_text": "500 g", "category": "Épicerie", "reason": "2 repas"}],
        "meal_plan": _meal_plan(),
    }
    proposal.update(overrides)
    return proposal


def _request_body() -> dict[str, object]:
    return {
        "contract": "family.weekly-planning-request/v1",
        "week_start": "2026-09-01",
        "inventory": [{"label": "Lentilles", "quantity_text": "250 g", "status": "confirmed"}],
        "confirmed_menu": [{"date": "2026-09-01", "meal_type": "dîner", "recipe_name": "Soupe confirmée"}],
    }


def test_weekly_planning_client_uses_one_long_structured_request() -> None:
    calls: list[dict[str, object]] = []

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        return _output(json.dumps(_proposal()))

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))

    assert result.contract == "family.shopping-proposal/v2"
    assert len(result.meal_plan) == 14
    assert len(calls) == 1
    assert calls[0]["timeout"] == 280.0  # a full 14-recipe plan needs the room
    payload = calls[0]["json"]
    assert payload["store"] is False
    assert "exactement 14" in payload["instructions"]
    assert "unique objet JSON" in payload["instructions"]
    # The household food rules must reach the model — the wiki does not.
    assert "règles alimentaires du foyer inscrites dans ton profil" in payload["instructions"]
    assert "Compose les repas à partir du stock" in payload["instructions"]
    assert "message" not in payload["input"][0]["content"][0]["text"]


def test_weekly_planning_client_repairs_non_conforming_output_once() -> None:
    calls: list[dict[str, object]] = []

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        if len(calls) == 1:
            return _output(json.dumps(_proposal(meal_plan=_meal_plan()[:-1])))
        return _output(json.dumps(_proposal()))

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))

    assert result.contract == "family.shopping-proposal/v2"
    assert len(calls) == 2
    assert calls[1]["timeout"] == 170.0
    repair_instructions = calls[1]["json"]["instructions"]
    assert "2026-09-01 déjeuner" in repair_instructions
    assert "2026-09-07 dîner" in repair_instructions
    assert "Soupe confirmée" in repair_instructions
    assert "family.shopping-proposal/v2" in repair_instructions
    assert "uniquement" in repair_instructions
    assert calls[1]["json"]["store"] is False


def test_weekly_planning_client_rejects_three_non_conforming_model_outputs() -> None:
    calls: list[dict[str, object]] = []

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        return _output(json.dumps(_proposal(meal_plan=_meal_plan()[:-1])))

    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    )

    with pytest.raises(WeeklyPlanningOutputError):
        client.produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))

    # First attempt plus two bounded repairs — the same budget as single-meal regen.
    assert len(calls) == 3


def test_weekly_planning_coerces_a_numeric_quantity_and_ignores_an_extra_key() -> None:
    sheet = _technical_sheet()
    sheet["ingredients"] = [{"name": "lentilles", "quantity": 300, "unit": "g", "note": None, "bonus": "x"}]
    plan = _meal_plan()
    for meal in plan:
        meal["technical_sheet"] = sheet
    proposal = _proposal(meal_plan=plan, surprise_key="ignored")

    def request(*_args, **_kwargs) -> dict[str, object]:
        return _output(json.dumps(proposal))

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))

    assert result.meal_plan[0].technical_sheet.ingredients[0].quantity == "300"


def test_weekly_planning_accepts_json_wrapped_in_a_markdown_fence() -> None:
    fenced = "Voici le plan :\n```json\n" + json.dumps(_proposal()) + "\n```\n"

    def request(*_args, **_kwargs) -> dict[str, object]:
        return _output(fenced)

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))

    assert len(result.meal_plan) == 14


def test_weekly_planning_repair_names_the_broken_field_without_values(caplog) -> None:
    calls: list[dict[str, object]] = []

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        if len(calls) == 1:
            broken = _meal_plan()
            broken[6]["technical_sheet"] = {**_technical_sheet(), "attention_points": ""}
            return _output(json.dumps(_proposal(meal_plan=broken)))
        return _output(json.dumps(_proposal()))

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))

    assert len(result.meal_plan) == 14
    assert "meal_plan.6.technical_sheet.attention_points" in caplog.text
    assert "meal_plan.6.technical_sheet.attention_points" in calls[1]["json"]["instructions"]


def test_weekly_planning_client_repair_timeout_propagates_for_503_mapping() -> None:
    calls = 0

    def request(*_args, **_kwargs) -> dict[str, object]:
        nonlocal calls
        calls += 1
        if calls == 1:
            return _output(json.dumps(_proposal(meal_plan=_meal_plan()[:-1])))
        raise TimeoutError("model timed out")

    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    )

    with pytest.raises(TimeoutError):
        client.produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))

    assert calls == 2


def test_weekly_planning_repair_logs_only_safe_classification(caplog) -> None:
    raw_model_output = "do not log this model output"

    def request(*_args, **_kwargs) -> dict[str, object]:
        return _output(raw_model_output)

    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    )

    with pytest.raises(WeeklyPlanningOutputError):
        client.produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))

    assert "weekly_planning_repair_attempt" in caplog.text
    assert "weekly_planning_repair_failed" in caplog.text
    assert raw_model_output not in caplog.text


def test_weekly_planning_client_rejects_meals_outside_the_requested_week() -> None:
    invalid_meals = _meal_plan()
    invalid_meals[-1]["date"] = "2026-09-08"

    def request(*_args, **_kwargs) -> dict[str, object]:
        return _output(json.dumps(_proposal(meal_plan=invalid_meals)))

    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    )

    try:
        client.produce_weekly_planning(WeeklyPlanningProduceRequest.model_validate(_request_body()))
    except WeeklyPlanningOutputError:
        pass
    else:
        raise AssertionError("Meals outside the requested week must be rejected")








