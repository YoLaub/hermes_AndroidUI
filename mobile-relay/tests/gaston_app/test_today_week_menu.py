from copy import deepcopy

import pytest
from gaston.api.today import get_today
from gaston.domain.intents import Proposal
from gaston.domain.principals import ParentPrincipal
from gaston.domain.today import RecipeTechnicalSheet


def _freeze_at_week_start(monkeypatch) -> None:
    import gaston.api.today as today_module

    class FixedDateTime:
        @classmethod
        def now(cls, _zone):
            from datetime import datetime
            return datetime(2026, 8, 31, 10, 0)

        @classmethod
        def fromisoformat(cls, value):
            from datetime import datetime
            return datetime.fromisoformat(value)

    monkeypatch.setattr(today_module, "datetime", FixedDateTime)


def _complete_recipe() -> dict[str, object]:
    return {
        "name": "Poulet rôti, légumes et sarrasin", "status": "proposée", "type_repas": "dîner", "portions": 4,
        "objective": "repas familial", "source": "proposition Gaston", "description": "Un dîner simple.",
        "planning": {"preparation_active": "15 min", "cooking_or_waiting": "35 min", "duration_total": "50 min", "difficulty": "facile", "essential_equipment": ["four", "plaque"]},
        "compatibility": {}, "ingredients": [{"name": "poulet", "quantity": 800, "unit": "g", "status": "à vérifier", "note": "morceaux"}],
        "shopping_impact": {}, "preparation": ["Préchauffer le four.", "Cuire le poulet à cœur."], "attention_points": "Vérifier la cuisson complète du poulet.",
        "service_and_variants": {}, "conservation": {}, "traceability": {},
    }


def _weekly_plan_details() -> dict[str, object]:
    return {
        "type": "shopping_list", "contract": "family.shopping-proposal/v1", "title": "Courses de la semaine",
        "items": [{"label": "lait"}],
        "meal_plan": [
            {"date": f"2026-09-{day:02}", "meal_type": meal_type, "recipe_name": f"Repas {day}-{meal_type}"}
            for day in range(1, 8)
            for meal_type in ("déjeuner", "dîner")
        ],
    }


def _weekly_plan_for(dates: list[str], *, proposal_id: str) -> Proposal:
    return Proposal(
        proposal_id=proposal_id, status="pending_confirmation", effect="Créer les courses",
        durable_change_applied=False, owner_parent_id="parent",
        details={
            "type": "shopping_list", "contract": "family.shopping-proposal/v1",
            "title": "Courses de la semaine", "items": [{"label": "lait"}],
            "meal_plan": [
                {"date": day, "meal_type": meal_type, "recipe_name": f"{day}-{meal_type}"}
                for day in dates for meal_type in ("déjeuner", "dîner")
            ],
        },
    )


def test_today_stacks_every_confirmed_plan_from_the_current_iso_week_onward(monkeypatch) -> None:
    this_week = _weekly_plan_for(["2026-08-31"] + [f"2026-09-0{d}" for d in range(1, 7)], proposal_id="w0")
    next_week = _weekly_plan_for([f"2026-09-{d:02}" for d in range(7, 14)], proposal_id="w1")
    _freeze_at_week_start(monkeypatch)
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_k: [(this_week, "parent"), (next_week, "parent")])
    view = get_today(ParentPrincipal("parent"))
    assert len(view.week_meals) == 28
    assert view.week_meals[0].date == "2026-08-31"
    assert view.week_meals[-1].date == "2026-09-13"


def test_upcoming_meal_is_the_next_one_by_start_time_not_by_date(monkeypatch) -> None:
    import gaston.api.today as today_module

    class LateNightFriday:
        @classmethod
        def now(cls, _zone):
            from datetime import datetime

            return datetime(2026, 9, 4, 1, 0)  # 1 h du matin le vendredi

        @classmethod
        def fromisoformat(cls, value):
            from datetime import datetime

            return datetime.fromisoformat(value)

    monkeypatch.setattr(today_module, "datetime", LateNightFriday)
    plan = _weekly_plan_for(["2026-08-31"] + [f"2026-09-0{d}" for d in range(1, 7)], proposal_id="w")
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_k: [(plan, "parent")])

    view = get_today(ParentPrincipal("parent"))

    assert view.meals == ["2026-09-04-déjeuner"]  # vendredi midi, pas jeudi


def test_today_drops_a_weekly_plan_whose_iso_week_is_entirely_past(monkeypatch) -> None:
    last_week = _weekly_plan_for([f"2026-08-{d}" for d in range(24, 31)], proposal_id="past")
    this_week = _weekly_plan_for(["2026-08-31"] + [f"2026-09-0{d}" for d in range(1, 7)], proposal_id="now")
    _freeze_at_week_start(monkeypatch)
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_k: [(last_week, "parent"), (this_week, "parent")])
    view = get_today(ParentPrincipal("parent"))
    assert len(view.week_meals) == 14
    assert {meal.date for meal in view.week_meals} == {"2026-08-31", *(f"2026-09-0{d}" for d in range(1, 7))}


def test_today_exposes_confirmed_week_menu_for_parent(monkeypatch) -> None:
    proposal = Proposal(
        proposal_id="week-menu", status="pending_confirmation", effect="Ajouter au menu", durable_change_applied=False,
        owner_parent_id="parent", details={"recipe": {"name": "Sarrasin"}, "menu_slot": {"date": "2026-08-31", "meal_type": "dîner", "timezone": "Europe/Paris"}},
    )
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_kwargs: [(proposal, "parent")])
    _freeze_at_week_start(monkeypatch)
    view = get_today(ParentPrincipal("parent"))
    assert view.meals == ["Sarrasin"]
    assert view.week_meals[0].model_dump() == {"date": "2026-08-31", "meal_type": "dîner", "recipe_name": "Sarrasin", "technical_sheet": None,
                                                "drawing_id": None}


def test_today_exposes_a_bounded_technical_sheet_for_a_complete_confirmed_recipe(monkeypatch) -> None:
    recipe = _complete_recipe()
    proposal = Proposal(proposal_id="technical-sheet", status="pending_confirmation", effect="Ajouter au menu", durable_change_applied=False, owner_parent_id="parent", details={"recipe": recipe, "menu_slot": {"date": "2026-08-31", "meal_type": "dîner", "timezone": "Europe/Paris"}})
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_kwargs: [(proposal, "parent")])
    _freeze_at_week_start(monkeypatch)
    view = get_today(ParentPrincipal("parent"))
    assert view.week_meals[0].technical_sheet.model_dump() == {
        "contract": "family.recipe-technical-sheet/v1", "portions": 4, "preparation_active": "15 min", "cooking_or_waiting": "35 min", "duration_total": "50 min", "difficulty": "facile", "essential_equipment": ["four", "plaque"], "ingredients": [{"name": "poulet", "quantity": "800", "unit": "g", "note": "morceaux"}], "preparation": ["Préchauffer le four.", "Cuire le poulet à cœur."], "attention_points": "Vérifier la cuisson complète du poulet.",
    }


def test_today_keeps_a_confirmed_meal_visible_but_omits_an_incomplete_technical_sheet(monkeypatch) -> None:
    proposal = Proposal(proposal_id="incomplete-sheet", status="pending_confirmation", effect="Ajouter au menu", durable_change_applied=False, owner_parent_id="parent", details={"recipe": {"name": "Soupe", "portions": 4}, "menu_slot": {"date": "2026-08-31", "meal_type": "dîner", "timezone": "Europe/Paris"}})
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_kwargs: [(proposal, "parent")])
    _freeze_at_week_start(monkeypatch)
    assert get_today(ParentPrincipal("parent")).week_meals[0].technical_sheet is None


def test_today_exposes_all_fourteen_slots_from_a_confirmed_weekly_plan(monkeypatch) -> None:
    weekly_plan = Proposal(proposal_id="weekly-plan", status="pending_confirmation", effect="Créer les courses", durable_change_applied=False, owner_parent_id="parent", details=_weekly_plan_details())
    _freeze_at_week_start(monkeypatch)
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_kwargs: [(weekly_plan, "parent")])
    view = get_today(ParentPrincipal("parent"))
    assert len(view.week_meals) == 14
    assert [(meal.date, meal.meal_type, meal.recipe_name, meal.technical_sheet) for meal in view.week_meals] == [(f"2026-09-{day:02}", meal_type, f"Repas {day}-{meal_type}", None) for day in range(1, 8) for meal_type in ("déjeuner", "dîner")]


def test_today_keeps_the_detailed_individual_recipe_when_it_overrides_a_weekly_slot(monkeypatch) -> None:
    weekly_plan = Proposal(proposal_id="weekly-plan", status="pending_confirmation", effect="Créer les courses", durable_change_applied=False, owner_parent_id="parent", details=_weekly_plan_details())
    recipe = _complete_recipe()
    individual_recipe = Proposal(proposal_id="individual-recipe", status="pending_confirmation", effect="Ajouter au menu", durable_change_applied=False, owner_parent_id="parent", details={"recipe": recipe, "menu_slot": {"date": "2026-09-02", "meal_type": "dîner", "timezone": "Europe/Paris"}})
    _freeze_at_week_start(monkeypatch)
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_kwargs: [(weekly_plan, "parent"), (individual_recipe, "parent")])
    view = get_today(ParentPrincipal("parent"))
    assert len(view.week_meals) == 14
    overridden = next(meal for meal in view.week_meals if (meal.date, meal.meal_type) == ("2026-09-02", "dîner"))
    assert overridden.recipe_name == recipe["name"]
    assert overridden.technical_sheet is not None


def test_today_exposes_a_technical_sheet_persisted_with_a_v2_weekly_plan(monkeypatch) -> None:
    details = _weekly_plan_details()
    details["contract"] = "family.shopping-proposal/v2"
    sheet = RecipeTechnicalSheet.from_confirmed_recipe(_complete_recipe())
    assert sheet is not None
    for entry in details["meal_plan"]:
        entry["technical_sheet"] = sheet.model_dump()
    weekly_plan = Proposal(proposal_id="weekly-plan-v2", status="pending_confirmation", effect="Créer les courses", durable_change_applied=False, owner_parent_id="parent", details=details)
    _freeze_at_week_start(monkeypatch)
    monkeypatch.setattr("gaston.api.today.proposal_store.list_confirmations", lambda **_kwargs: [(weekly_plan, "parent")])
    view = get_today(ParentPrincipal("parent"))
    assert len(view.week_meals) == 14
    assert all(meal.technical_sheet == sheet for meal in view.week_meals)


@pytest.mark.parametrize("mutate", [
    lambda recipe: recipe.update(portions=True), lambda recipe: recipe["planning"].update(difficulty="   "), lambda recipe: recipe["planning"].update(essential_equipment=["x" * 81]), lambda recipe: recipe["ingredients"][0].update(name="   "), lambda recipe: recipe["ingredients"][0].update(quantity=float("nan")), lambda recipe: recipe.update(preparation=["x" * 1001]),
])
def test_technical_sheet_rejects_malformed_or_unbounded_confirmed_recipe_fields(mutate) -> None:
    recipe = deepcopy(_complete_recipe())
    mutate(recipe)
    assert RecipeTechnicalSheet.from_confirmed_recipe(recipe) is None
