from datetime import date, timedelta

from gaston.domain.intents import Proposal
from gaston.services.family_context import (
    MAX_EXCLUDED_RECIPE_NAMES,
    bounded_excluded_recipe_names,
)

WEEK_START = date(2026, 8, 31)


def _weekly_plan(proposal_id: str, *names: str, start: str = "2026-08-31") -> Proposal:
    """A weekly plan whose fourteen slots cycle through the given recipe names."""
    day = date.fromisoformat(start)
    return Proposal(
        proposal_id=proposal_id,
        status="pending_confirmation",
        effect="Retenir la proposition de Gaston pour examen parental",
        durable_change_applied=False,
        owner_parent_id="parent",
        details={
            "type": "shopping_list",
            "contract": "family.shopping-proposal/v1",
            "title": "Courses",
            "items": [{"label": "lait"}],
            "meal_plan": [
                {
                    "date": (day + timedelta(days=index // 2)).isoformat(),
                    "meal_type": "déjeuner" if index % 2 == 0 else "dîner",
                    "recipe_name": names[index % len(names)],
                }
                for index in range(14)
            ],
        },
    )


def test_the_recipes_of_a_plan_for_that_week_are_excluded() -> None:
    plan = _weekly_plan("plan", "Gratin", "Blanquette")

    assert sorted(bounded_excluded_recipe_names([plan], week_start=WEEK_START)) == ["Blanquette", "Gratin"]


def test_every_name_is_listed_once() -> None:
    plan = _weekly_plan("plan", "Gratin")

    assert bounded_excluded_recipe_names([plan], week_start=WEEK_START) == ["Gratin"]


def test_several_plans_for_the_same_week_are_all_excluded() -> None:
    first = _weekly_plan("first", "Gratin")
    second = _weekly_plan("second", "Blanquette")

    assert sorted(bounded_excluded_recipe_names([first, second], week_start=WEEK_START)) == [
        "Blanquette",
        "Gratin",
    ]


def test_a_plan_for_another_week_is_left_alone() -> None:
    plan = _weekly_plan("plan", "Gratin", start="2026-09-14")

    assert bounded_excluded_recipe_names([plan], week_start=WEEK_START) == []


def test_a_proposal_that_is_not_a_weekly_plan_is_ignored() -> None:
    recipe_proposal = Proposal(
        proposal_id="recipe",
        status="pending_confirmation",
        effect="Ajouter au menu",
        durable_change_applied=False,
        owner_parent_id="parent",
        details={"recipe": {"name": "Sarrasin"}, "menu_slot": {"date": "2026-08-31", "meal_type": "dîner"}},
    )

    assert bounded_excluded_recipe_names([recipe_proposal], week_start=WEEK_START) == []


def test_the_list_is_bounded_so_the_private_contract_never_rejects_it() -> None:
    plans = [_weekly_plan(f"plan-{index}", f"Recette {index}") for index in range(MAX_EXCLUDED_RECIPE_NAMES + 20)]

    assert len(bounded_excluded_recipe_names(plans, week_start=WEEK_START)) == MAX_EXCLUDED_RECIPE_NAMES


def test_a_blank_recipe_name_is_dropped() -> None:
    plan = _weekly_plan("plan", "   ", "Gratin")

    assert bounded_excluded_recipe_names([plan], week_start=WEEK_START) == ["Gratin"]
