"""Store-level regression coverage for issue #35: swapping two meal-plan slots
while a weekly-plan proposal is still pending confirmation.

Design decision (see docs/android-parent-integration.md, "Échanger deux repas
d'un plan hebdomadaire en attente"): the swap mutates the draft proposal's own
`details.meal_plan` in place — it does not create a derived proposal. The
proposal keeps its `proposal_id`; only its still-pending draft content changes,
exactly like `replace_menu_slot` already does for a single-meal proposal's
`menu_slot`. Nothing durable changes until the (already-swapped) proposal is
confirmed.
"""

from pathlib import Path

import pytest
from gaston.domain.intents import Proposal
from gaston.services.proposals import MealPlanSlotNotFound, SQLiteProposalStore

CONTRACT = "family.shopping-proposal/v1"


def _meal(date: str, meal_type: str, recipe_name: str) -> dict[str, object]:
    return {"date": date, "meal_type": meal_type, "recipe_name": recipe_name}


def _weekly_plan_details(meals: list[dict[str, object]]) -> dict[str, object]:
    return {
        "type": "shopping_list",
        "contract": CONTRACT,
        "title": "Courses de la semaine",
        "items": [{"label": "riz"}],
        "meal_plan": meals,
    }


def _fourteen_meals(week_start: str = "2026-09-14") -> list[dict[str, object]]:
    from datetime import date, timedelta

    start = date.fromisoformat(week_start)
    meals = []
    for day in range(7):
        current = start + timedelta(days=day)
        for meal_type in ("déjeuner", "dîner"):
            meals.append(_meal(current.isoformat(), meal_type, f"Recette {current.isoformat()} {meal_type}"))
    return meals


def weekly_plan_proposal(proposal_id: str = "plan-1") -> Proposal:
    return Proposal(
        proposal_id=proposal_id,
        status="pending_confirmation",
        effect="Retenir la proposition de Gaston pour examen parental",
        durable_change_applied=False,
        details=_weekly_plan_details(_fourteen_meals()),
        owner_parent_id="parent-a",
    )


class TestSwapWhilePending:
    def test_swapping_two_slots_exchanges_their_recipes(self, tmp_path: Path) -> None:
        store = SQLiteProposalStore(tmp_path / "family.db")
        store.save(weekly_plan_proposal())

        updated = store.swap_meal_plan_slots(
            "plan-1", first=("2026-09-14", "déjeuner"), second=("2026-09-15", "dîner")
        )

        assert updated is not None
        meals = {(meal["date"], meal["meal_type"]): meal["recipe_name"] for meal in updated.details["meal_plan"]}
        assert meals[("2026-09-14", "déjeuner")] == "Recette 2026-09-15 dîner"
        assert meals[("2026-09-15", "dîner")] == "Recette 2026-09-14 déjeuner"
        # every other slot is untouched
        assert meals[("2026-09-16", "déjeuner")] == "Recette 2026-09-16 déjeuner"

    def test_swap_persists_and_survives_a_reread(self, tmp_path: Path) -> None:
        database_path = tmp_path / "family.db"
        store = SQLiteProposalStore(database_path)
        store.save(weekly_plan_proposal())
        store.swap_meal_plan_slots("plan-1", first=("2026-09-14", "déjeuner"), second=("2026-09-15", "dîner"))

        reopened = SQLiteProposalStore(database_path)
        reread = reopened.get("plan-1")

        meals = {(meal["date"], meal["meal_type"]): meal["recipe_name"] for meal in reread.details["meal_plan"]}
        assert meals[("2026-09-14", "déjeuner")] == "Recette 2026-09-15 dîner"

    def test_swapping_two_consecutive_slots_twice_returns_to_the_original(self, tmp_path: Path) -> None:
        """Sanity check that the swap is a pure exchange, not a one-way copy."""
        store = SQLiteProposalStore(tmp_path / "family.db")
        store.save(weekly_plan_proposal())

        store.swap_meal_plan_slots("plan-1", first=("2026-09-14", "déjeuner"), second=("2026-09-15", "dîner"))
        twice = store.swap_meal_plan_slots("plan-1", first=("2026-09-14", "déjeuner"), second=("2026-09-15", "dîner"))

        meals = {(meal["date"], meal["meal_type"]): meal["recipe_name"] for meal in twice.details["meal_plan"]}
        assert meals[("2026-09-14", "déjeuner")] == "Recette 2026-09-14 déjeuner"
        assert meals[("2026-09-15", "dîner")] == "Recette 2026-09-15 dîner"

    def test_a_missing_slot_raises_and_changes_nothing(self, tmp_path: Path) -> None:
        store = SQLiteProposalStore(tmp_path / "family.db")
        store.save(weekly_plan_proposal())

        with pytest.raises(MealPlanSlotNotFound):
            store.swap_meal_plan_slots("plan-1", first=("2026-09-14", "déjeuner"), second=("2099-01-01", "dîner"))

        survivor = store.get("plan-1")
        meals = {(meal["date"], meal["meal_type"]): meal["recipe_name"] for meal in survivor.details["meal_plan"]}
        assert meals[("2026-09-14", "déjeuner")] == "Recette 2026-09-14 déjeuner"

    def test_a_proposal_without_a_meal_plan_raises_slot_not_found(self, tmp_path: Path) -> None:
        store = SQLiteProposalStore(tmp_path / "family.db")
        store.save(
            Proposal(
                proposal_id="single-1", status="pending_confirmation", effect="x", durable_change_applied=False,
                details={"recipe": {"name": "Poulet"}}, owner_parent_id="parent-a",
            )
        )

        with pytest.raises(MealPlanSlotNotFound):
            store.swap_meal_plan_slots("single-1", first=("2026-09-14", "déjeuner"), second=("2026-09-15", "dîner"))

    def test_an_unknown_proposal_returns_none(self, tmp_path: Path) -> None:
        store = SQLiteProposalStore(tmp_path / "family.db")
        assert store.swap_meal_plan_slots("missing", first=("2026-09-14", "déjeuner"), second=("2026-09-15", "dîner")) is None

    def test_a_confirmed_proposal_can_no_longer_be_swapped(self, tmp_path: Path) -> None:
        """Expired: once confirmed, the plan is durable — a swap must not silently
        change what a parent already validated."""
        store = SQLiteProposalStore(tmp_path / "family.db")
        store.save(weekly_plan_proposal())
        store.confirm("plan-1", parent_id="parent-a")

        assert store.swap_meal_plan_slots("plan-1", first=("2026-09-14", "déjeuner"), second=("2026-09-15", "dîner")) is None

        confirmed = store.get("plan-1")
        meals = {(meal["date"], meal["meal_type"]): meal["recipe_name"] for meal in confirmed.details["meal_plan"]}
        assert meals[("2026-09-14", "déjeuner")] == "Recette 2026-09-14 déjeuner"

    def test_a_rejected_proposal_can_no_longer_be_swapped(self, tmp_path: Path) -> None:
        store = SQLiteProposalStore(tmp_path / "family.db")
        store.save(weekly_plan_proposal())
        store.reject_by("plan-1", rejected_by="parent-a")

        assert store.swap_meal_plan_slots("plan-1", first=("2026-09-14", "déjeuner"), second=("2026-09-15", "dîner")) is None
