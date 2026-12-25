import json

import pytest
from gaston.reasoning.hermes import ConversationOutputError, HermesResponsesClient, HermesSettings


def _output(text: str) -> dict[str, object]:
    return {"output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]}


def test_conversation_client_sends_contract_as_hermes_instructions() -> None:
    calls: list[dict[str, object]] = []

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        return _output('{"kind":"answer","message":"Bonjour","suggested_domains":[]}')

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).respond(message="Bonjour", context={})

    assert result.kind == "answer"
    payload = calls[0]["json"]
    assert "durable_change_applied doit être false" in payload["instructions"]
    assert "kind=proposal est obligatoire" in payload["instructions"]
    assert "proposal.recipe" in payload["instructions"]
    assert "proposal.menu_slot" in payload["instructions"]
    assert "type=shopping_list" in payload["instructions"]
    assert "family.shopping-proposal/v1" in payload["instructions"]
    assert "14 repas" in payload["instructions"]
    assert "règles alimentaires du foyer inscrites dans ton profil" in payload["instructions"]
    # Recipes must be built from the family stock, not just checked against it afterwards.
    assert "Compose les repas à partir du stock" in payload["instructions"]
    assert "family_state.inventory" in payload["instructions"]
    assert len(payload["input"]) == 1
    assert calls[0]["timeout"] == 70.0
    assert payload["input"][0]["role"] == "user"


def test_shopping_action_repairs_narrative_answer_into_proposal() -> None:
    calls: list[dict[str, object]] = []
    answers = iter([
        _output('{"kind":"answer","message":"Une liste indicative.","suggested_domains":["shopping"]}'),
        _output('{"kind":"proposal","message":"Voici la liste à valider.","proposal":{"contract":"family.shopping-proposal/v1","type":"shopping_list","title":"Courses","items":[{"label":"lait","quantity_text":null,"category":"Frais","reason":null}]},"suggested_domains":["shopping"],"durable_change_applied":false}'),
    ])

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        return next(answers)

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).respond(message="Fais la liste de courses", context={"requested_output": "shopping_list"})

    assert result.kind == "proposal"
    assert len(calls) == 2
    assert calls[0]["timeout"] == 70.0
    assert calls[1]["timeout"] == 40.0
    assert "précédente réponse narrative est refusée" in calls[1]["json"]["instructions"]




def test_shopping_action_repairs_a_generic_proposal_into_a_real_list() -> None:
    calls: list[dict[str, object]] = []
    answers = iter([
        _output('{"kind":"proposal","message":"Brouillon.","proposal":{},"suggested_domains":["shopping"],"durable_change_applied":false}'),
        _output('{"kind":"proposal","message":"Voici la liste.","proposal":{"contract":"family.shopping-proposal/v1","type":"shopping_list","title":"Courses","items":[{"label":"lait","quantity_text":null,"category":"Frais","reason":null}]},"suggested_domains":["shopping"],"durable_change_applied":false}'),
    ])

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        return next(answers)

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).respond(message="Fais la liste de courses", context={"requested_output": "shopping_list"})

    assert result.kind == "proposal"
    assert result.proposal["items"][0]["label"] == "lait"
    assert len(calls) == 2


@pytest.mark.parametrize(
    ("requested_output", "proposal"),
    [
        (
            "shopping_list",
            {"type": "shopping_list", "title": "Courses", "items": [{"label": "lait"}]},
        ),
        (
            "weekly_meal_plan_with_shopping_list",
            {
                "type": "shopping_list",
                "title": "Semaine",
                "items": [{"label": "lait"}],
                "meal_plan": [
                    {
                        "date": f"2026-09-{1 + index // 2:02d}",
                        "meal_type": "déjeuner" if index % 2 == 0 else "dîner",
                        "recipe_name": f"Repas {index + 1}",
                    }
                    for index in range(14)
                ],
            },
        ),
    ],
)
def test_shopping_actions_repair_proposals_missing_the_versioned_contract(
    requested_output: str, proposal: dict[str, object]
) -> None:
    calls: list[dict[str, object]] = []
    answers = iter([
        _output(json.dumps({"kind": "proposal", "message": "Brouillon.", "proposal": proposal, "suggested_domains": ["shopping"], "durable_change_applied": False})),
        _output(json.dumps({"kind": "proposal", "message": "Courses.", "proposal": {**proposal, "contract": "family.shopping-proposal/v1"}, "suggested_domains": ["shopping"], "durable_change_applied": False})),
    ])

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        return next(answers)

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).respond(message="Fais les courses", context={"requested_output": requested_output})

    assert result.proposal["contract"] == "family.shopping-proposal/v1"
    assert len(calls) == 2
    assert "family.shopping-proposal/v1" in calls[1]["json"]["instructions"]


def test_weekly_action_repairs_a_proposal_without_fourteen_meals() -> None:
    calls: list[dict[str, object]] = []
    meals = [
        {"date": f"2026-09-{1 + index // 2:02d}", "meal_type": "déjeuner" if index % 2 == 0 else "dîner", "recipe_name": f"Repas {index + 1}"}
        for index in range(14)
    ]
    answers = iter([
        _output('{"kind":"proposal","message":"Brouillon.","proposal":{"type":"shopping_list","title":"Courses","items":[{"label":"lait"}]},"suggested_domains":["shopping"],"durable_change_applied":false}'),
        _output(__import__("json").dumps({"kind":"proposal", "message":"Planning.", "proposal":{"contract":"family.shopping-proposal/v1", "type":"shopping_list", "title":"Semaine", "items":[{"label":"lait"}], "meal_plan":meals}, "suggested_domains":["shopping"], "durable_change_applied":False})),
    ])

    def request(*_args, **kwargs) -> dict[str, object]:
        calls.append(kwargs)
        return next(answers)

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).respond(message="Planifie la semaine", context={"requested_output": "weekly_meal_plan_with_shopping_list"})

    assert result.kind == "proposal"
    assert len(result.proposal["meal_plan"]) == 14
    assert len(calls) == 2

def test_shopping_action_that_stays_narrative_returns_a_safe_answer() -> None:
    answers = iter([
        _output('{"kind":"answer","message":"Une liste indicative.","suggested_domains":["shopping"]}'),
        _output('{"kind":"answer","message":"Toujours narratif.","suggested_domains":["shopping"]}'),
    ])

    def request(*_args, **_kwargs) -> dict[str, object]:
        return next(answers)

    try:
        HermesResponsesClient(
            settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
        ).respond(message="Fais la liste de courses", context={"requested_output": "shopping_list"})
    except ConversationOutputError:
        pass
    else:
        raise AssertionError("Narrative repair must be classified as output failure")


def test_gaston_speaks_to_the_parents_formally():
    from gaston.reasoning.hermes import _INSTRUCTIONS
    from gaston.services.reasoning import _UNUSABLE_ANSWER

    assert "vouvoie toujours le parent" in _INSTRUCTIONS
    assert "réessayez" in _UNUSABLE_ANSWER
