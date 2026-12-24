import json
from copy import deepcopy

import pytest
from gaston.api.today import get_today
from gaston.domain.intents import Proposal
from gaston.domain.principals import ParentPrincipal
from gaston.domain.today import (
    RecipeTechnicalSheet,
    RecipeTechnicalSheetV2,
    parse_technical_sheet,
)

V1 = "family.recipe-technical-sheet/v1"
V2 = "family.recipe-technical-sheet/v2"


def _recipe(step_details: object = "absent") -> dict[str, object]:
    recipe: dict[str, object] = {
        "name": "Pâtes bolognaise", "status": "proposée", "type_repas": "dîner", "portions": 4,
        "objective": "repas familial", "source": "proposition Gaston", "description": "Un dîner simple.",
        "planning": {"preparation_active": "15 min", "cooking_or_waiting": "25 min", "duration_total": "40 min", "difficulty": "facile", "essential_equipment": ["poêle", "grande casserole"]},
        "compatibility": {},
        "ingredients": [
            {"name": "bœuf haché", "quantity": 400, "unit": "g", "status": "à vérifier", "note": ""},
            {"name": "oignon", "quantity": 1, "unit": "", "status": "à vérifier", "note": ""},
        ],
        "shopping_impact": {}, "preparation": ["Émincez l'oignon et faites-le revenir.", "Ajoutez le bœuf et laissez cuire 8 minutes."],
        "attention_points": "", "service_and_variants": {}, "conservation": {}, "traceability": {},
    }
    if step_details != "absent":
        recipe["step_details"] = step_details
    return recipe


def _details() -> list[dict[str, object]]:
    return [
        {"ingredients": ["oignon"], "equipment": ["poêle", "couteau"], "timer_seconds": None},
        {"ingredients": ["bœuf haché"], "equipment": ["poêle"], "timer_seconds": 480},
    ]


def test_a_recipe_with_valid_step_details_becomes_a_v2_sheet_that_keeps_every_v1_field() -> None:
    sheet = RecipeTechnicalSheet.from_confirmed_recipe(_recipe(_details()))
    v1 = RecipeTechnicalSheet.from_confirmed_recipe(_recipe())
    assert isinstance(sheet, RecipeTechnicalSheetV2)
    assert sheet.contract == V2
    assert sheet.step_details[1].timer_seconds == 480
    assert {key: value for key, value in sheet.model_dump().items() if key not in {"contract", "step_details"}} == {
        key: value for key, value in v1.model_dump().items() if key != "contract"
    }


def test_a_recipe_without_step_details_stays_a_v1_sheet_with_no_step_details_key() -> None:
    sheet = RecipeTechnicalSheet.from_confirmed_recipe(_recipe())
    assert type(sheet) is RecipeTechnicalSheet
    assert sheet.contract == V1
    assert "step_details" not in sheet.model_dump()
    assert RecipeTechnicalSheet.from_confirmed_recipe(_recipe(None)) == sheet


def _with(index: int, **changes: object):
    def mutate(details: list[dict[str, object]]) -> object:
        details[index].update(changes)
        return details
    return mutate


@pytest.mark.parametrize("bad", [
    lambda d: d[:1],                                             # fewer details than steps
    lambda d: d + [{"ingredients": [], "equipment": [], "timer_seconds": None}],
    lambda d: [],                                                # empty list
    lambda d: "oignon",                                          # not a list
    lambda d: [d[0], "poêle"],                                   # a step that is not an object
    _with(0, extra="chemin/interne"),                            # nothing else crosses the public API
    _with(0, timer_seconds=True),                                # a boolean is not a duration
    _with(0, timer_seconds=0),
    _with(0, timer_seconds=86_401),
    _with(0, timer_seconds=1.5),
    _with(0, timer_seconds="480"),
    _with(0, ingredients=["   "]),
    _with(0, ingredients=["x" * 121]),
    _with(0, ingredients=[f"i{n}" for n in range(21)]),
    _with(0, equipment=["x" * 81]),
    _with(0, equipment=[f"e{n}" for n in range(11)]),
    _with(0, ingredients="oignon"),
])
def test_invalid_step_details_degrade_to_the_valid_v1_sheet_instead_of_dropping_it(bad) -> None:
    sheet = RecipeTechnicalSheet.from_confirmed_recipe(_recipe(bad(deepcopy(_details()))))
    assert type(sheet) is RecipeTechnicalSheet
    assert sheet == RecipeTechnicalSheet.from_confirmed_recipe(_recipe())


def test_step_details_never_rescue_a_recipe_whose_v1_fields_are_invalid() -> None:
    recipe = _recipe(_details())
    recipe["portions"] = True
    assert RecipeTechnicalSheet.from_confirmed_recipe(recipe) is None


def test_step_details_are_trimmed() -> None:
    sheet = RecipeTechnicalSheet.from_confirmed_recipe(_recipe([
        {"ingredients": ["  oignon "], "equipment": [" poêle"], "timer_seconds": None},
        {"ingredients": [], "equipment": [], "timer_seconds": 60},
    ]))
    assert sheet.step_details[0].ingredients == ["oignon"]
    assert sheet.step_details[0].equipment == ["poêle"]


def test_a_step_may_carry_nothing() -> None:
    sheet = RecipeTechnicalSheet.from_confirmed_recipe(_recipe([{}, {}]))
    assert isinstance(sheet, RecipeTechnicalSheetV2)
    assert sheet.step_details[0].model_dump() == {"ingredients": [], "equipment": [], "timer_seconds": None}


def test_parse_reads_a_persisted_v2_sheet_and_degrades_a_broken_one() -> None:
    sheet = RecipeTechnicalSheet.from_confirmed_recipe(_recipe(_details()))
    assert parse_technical_sheet(sheet.model_dump()) == sheet
    broken = sheet.model_dump()
    broken["step_details"] = broken["step_details"][:1]
    degraded = parse_technical_sheet(broken)
    assert type(degraded) is RecipeTechnicalSheet and degraded.contract == V1
    assert parse_technical_sheet(RecipeTechnicalSheet.from_confirmed_recipe(_recipe()).model_dump()).contract == V1


@pytest.mark.parametrize("raw", [None, "x", [], {}, {"contract": V2}, {"contract": "family.recipe-technical-sheet/v9"}])
def test_parse_refuses_anything_that_is_not_a_known_sheet(raw) -> None:
    assert parse_technical_sheet(raw) is None


def _today(monkeypatch, recipe: dict[str, object]):
    from datetime import datetime

    import gaston.api.today as today_module

    class FixedDateTime:
        @classmethod
        def now(cls, _zone):
            return datetime(2026, 8, 31, 10, 0)

        @classmethod
        def fromisoformat(cls, value):
            return datetime.fromisoformat(value)

    proposal = Proposal(
        proposal_id="sheet-v2", status="pending_confirmation", effect="Ajouter au menu", durable_change_applied=False,
        owner_parent_id="parent", details={"recipe": recipe, "menu_slot": {"date": "2026-08-31", "meal_type": "dîner", "timezone": "Europe/Paris"}},
    )
    monkeypatch.setattr(today_module.proposal_store, "list_confirmations", lambda **_kwargs: [(proposal, "parent")])
    monkeypatch.setattr(today_module, "datetime", FixedDateTime)
    return get_today(ParentPrincipal("parent"))


def test_today_serialises_the_step_details_of_a_v2_sheet(monkeypatch) -> None:
    view = _today(monkeypatch, _recipe(_details()))
    sheet = json.loads(view.model_dump_json())["week_meals"][0]["technical_sheet"]
    assert sheet["contract"] == V2
    assert sheet["step_details"] == _details()
    assert sheet["preparation"] == ["Émincez l'oignon et faites-le revenir.", "Ajoutez le bœuf et laissez cuire 8 minutes."]


def test_today_serialises_a_v1_sheet_exactly_as_before(monkeypatch) -> None:
    sheet = json.loads(_today(monkeypatch, _recipe()).model_dump_json())["week_meals"][0]["technical_sheet"]
    assert sheet["contract"] == V1
    assert "step_details" not in sheet


def test_today_keeps_the_meal_and_its_v1_sheet_when_step_details_are_invalid(monkeypatch) -> None:
    view = _today(monkeypatch, _recipe(_details()[:1]))
    assert json.loads(view.model_dump_json())["week_meals"][0]["technical_sheet"]["contract"] == V1
