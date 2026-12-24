import json

import pytest
from gaston.reasoning.hermes import HermesResponsesClient, HermesSettings, RecipeOutputError


def _output(text: str) -> dict[str, object]:
    return {"output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]}


def _draft(**overrides: object) -> dict[str, object]:
    draft: dict[str, object] = {
        "name": "Gratin de courgettes",
        "categories": ["dîner"],
        "portions": 4,
        "planning": {
            "preparation_active": "15 min", "cooking_or_waiting": "40 min", "duration_total": "55 min",
            "difficulty": "facile", "essential_equipment": ["plat à gratin"],
        },
        "ingredients": [{"name": "courgettes", "quantity": "800", "unit": "g", "note": ""}],
        "preparation": ["Couper les courgettes.", "Enfourner 40 minutes."],
        "attention_points": "",
    }
    draft.update(overrides)
    return draft


def _client(output: str, calls: list[dict[str, object]] | None = None) -> HermesResponsesClient:
    def request(*_args, **kwargs) -> dict[str, object]:
        if calls is not None:
            calls.append(kwargs)
        return _output(output)

    return HermesResponsesClient(settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request)


def test_the_parents_text_is_transcribed_not_invented() -> None:
    calls: list[dict[str, object]] = []

    draft = _client(json.dumps(_draft()), calls).structure_recipe("Mon gratin de courgettes, 800 g, 40 minutes au four")

    assert draft.name == "Gratin de courgettes"
    assert draft.planning.essential_equipment == ["plat à gratin"]
    payload = calls[0]["json"]
    assert payload["store"] is False
    assert "N’invente" in payload["instructions"]
    assert "estimated_fields" in payload["instructions"]  # missing values are estimated and named, never silent
    assert "Mon gratin de courgettes" in payload["input"][0]["content"][0]["text"]


def test_estimated_fields_are_kept_when_known_and_dropped_otherwise() -> None:
    draft = _client(json.dumps(_draft(estimated_fields=["difficulty", "duration_total", "mood", "difficulty"]))).structure_recipe("gratin")

    assert draft.estimated_fields == ["difficulty", "duration_total"]


def test_a_model_that_leaves_fields_blank_still_gives_a_usable_draft() -> None:
    sparse = {"name": "Crêpes", "ingredients": [{"name": "farine", "quantity": 250, "unit": "g"}], "preparation": ["Mélanger."]}

    draft = _client(json.dumps(sparse)).structure_recipe("crêpes")

    assert draft.categories == []
    assert draft.portions == 4
    assert draft.planning.difficulty == ""
    assert draft.planning.essential_equipment == []
    assert draft.ingredients[0].quantity == "250"  # a numeric quantity is coerced, not refused


def test_unknown_categories_extra_keys_and_overlong_values_are_cleaned() -> None:
    messy = _draft(categories=["dîner", "apéro", "dessert"], portions=99, mood="festif", name="x" * 300)

    draft = _client("Voici : ```json\n" + json.dumps(messy) + "\n```").structure_recipe("recette")

    assert draft.categories == ["dîner", "dessert"]
    assert draft.portions == 20
    assert len(draft.name) == 120


def test_a_nameless_or_unparseable_answer_is_refused() -> None:
    with pytest.raises(RecipeOutputError):
        _client("je ne sais pas").structure_recipe("recette")
    with pytest.raises(RecipeOutputError):
        _client(json.dumps(_draft(name=""))).structure_recipe("recette")








def test_each_structuring_call_leaves_a_content_free_trace(caplog) -> None:
    import logging

    secret = "recette de famille très secrète"
    with caplog.at_level(logging.INFO):
        _client(json.dumps(_draft())).structure_recipe(secret)
        with pytest.raises(RecipeOutputError):
            _client("n'importe quoi").structure_recipe(secret)

        def timeout(*_args, **_kwargs):
            raise TimeoutError("model timed out")

        with pytest.raises(TimeoutError):
            HermesResponsesClient(
                settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=timeout
            ).structure_recipe(secret)

    lines = [r.getMessage() for r in caplog.records if "event=recipe_structure" in r.getMessage()]
    assert [line.split("outcome=")[1].split()[0] for line in lines] == ["ok", "invalid_output", "error:TimeoutError"]
    assert all("duration_ms=" in line for line in lines)
    assert secret not in caplog.text and "Gratin de courgettes" not in caplog.text
