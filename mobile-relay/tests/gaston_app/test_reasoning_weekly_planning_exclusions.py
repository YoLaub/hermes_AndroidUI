import json

import pytest
from gaston.reasoning.hermes import HermesResponsesClient, HermesSettings, WeeklyPlanningOutputError
from gaston.reasoning.weekly_planning_models import WeeklyPlanningProduceRequest
from pydantic import ValidationError
from test_reasoning_weekly_planning import _output, _proposal, _technical_sheet


def _v2_body(**overrides: object) -> dict[str, object]:
    body: dict[str, object] = {
        "contract": "family.weekly-planning-request/v2",
        "week_start": "2026-09-01",
        "inventory": [],
        "confirmed_menu": [],
        "excluded_recipe_names": ["Repas 3"],
    }
    body.update(overrides)
    return body


def _client(request) -> HermesResponsesClient:
    return HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    )


class TestContract:
    def test_the_v2_contract_carries_the_recipes_to_avoid(self) -> None:
        request = WeeklyPlanningProduceRequest.model_validate(_v2_body())

        assert request.excluded_recipe_names == ["Repas 3"]

    def test_the_v1_contract_is_still_accepted_without_exclusions(self) -> None:
        request = WeeklyPlanningProduceRequest.model_validate(
            {"contract": "family.weekly-planning-request/v1", "week_start": "2026-09-01"}
        )

        assert request.excluded_recipe_names == []

    def test_the_v1_contract_may_not_carry_exclusions(self) -> None:
        with pytest.raises(ValidationError):
            WeeklyPlanningProduceRequest.model_validate(
                _v2_body(contract="family.weekly-planning-request/v1")
            )

    def test_an_unknown_contract_version_is_refused(self) -> None:
        with pytest.raises(ValidationError):
            WeeklyPlanningProduceRequest.model_validate(_v2_body(contract="family.weekly-planning-request/v3"))

    def test_a_blank_excluded_name_is_refused(self) -> None:
        with pytest.raises(ValidationError):
            WeeklyPlanningProduceRequest.model_validate(_v2_body(excluded_recipe_names=["  "]))


class TestGeneration:
    def test_the_recipes_to_avoid_reach_the_model(self) -> None:
        calls: list[dict[str, object]] = []

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(_proposal()))

        _client(request).produce_weekly_planning(
            WeeklyPlanningProduceRequest.model_validate(_v2_body(excluded_recipe_names=["Gratin de courgettes"]))
        )

        sent = json.dumps(calls[0]["json"], ensure_ascii=False)
        assert "Gratin de courgettes" in sent

    def test_a_plan_reusing_an_excluded_recipe_is_refused(self) -> None:
        attempts: list[object] = []

        def request(*_args, **kwargs):
            attempts.append(kwargs)
            return _output(json.dumps(_proposal()))

        with pytest.raises(WeeklyPlanningOutputError):
            _client(request).produce_weekly_planning(
                WeeklyPlanningProduceRequest.model_validate(_v2_body(excluded_recipe_names=["Repas 3"]))
            )
        # First attempt plus two bounded repairs.
        assert len(attempts) == 3

    def test_an_excluded_recipe_is_matched_regardless_of_case_and_spacing(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_proposal()))

        with pytest.raises(WeeklyPlanningOutputError):
            _client(request).produce_weekly_planning(
                WeeklyPlanningProduceRequest.model_validate(_v2_body(excluded_recipe_names=["  rePas   3 "]))
            )

    def test_a_plan_avoiding_every_excluded_recipe_is_accepted(self) -> None:
        def request(*_args, **_kwargs):
            return _output(json.dumps(_proposal()))

        result = _client(request).produce_weekly_planning(
            WeeklyPlanningProduceRequest.model_validate(_v2_body(excluded_recipe_names=["Blanquette"]))
        )

        assert len(result.meal_plan) == 14

    def test_the_repair_attempt_names_the_recipes_to_avoid(self) -> None:
        calls: list[dict[str, object]] = []
        plans = [_proposal(), _proposal(meal_plan=[
            {**meal, "recipe_name": f"Nouveau {index}", "technical_sheet": _technical_sheet()}
            for index, meal in enumerate(_proposal()["meal_plan"])
        ])]

        def request(*_args, **kwargs):
            calls.append(kwargs)
            return _output(json.dumps(plans[len(calls) - 1]))

        result = _client(request).produce_weekly_planning(
            WeeklyPlanningProduceRequest.model_validate(_v2_body(excluded_recipe_names=["Repas 3"]))
        )

        assert len(result.meal_plan) == 14
        assert "Repas 3" in json.dumps(calls[1]["json"], ensure_ascii=False)

    def test_a_confirmed_meal_is_never_treated_as_excluded(self) -> None:
        """A parent's own confirmed choice outranks the "propose something else" hint."""

        def request(*_args, **_kwargs):
            return _output(json.dumps(_proposal()))

        result = _client(request).produce_weekly_planning(
            WeeklyPlanningProduceRequest.model_validate(
                _v2_body(
                    confirmed_menu=[{"date": "2026-09-01", "meal_type": "dîner", "recipe_name": "Soupe confirmée"}],
                    excluded_recipe_names=["Soupe confirmée"],
                )
            )
        )

        assert any(meal.recipe_name == "Soupe confirmée" for meal in result.meal_plan)
