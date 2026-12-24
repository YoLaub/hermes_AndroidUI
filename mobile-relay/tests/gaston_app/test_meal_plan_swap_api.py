"""API + integration regression coverage for issue #35: swapping two meal-plan
slots while a weekly-plan proposal is pending, then confirming it, must produce
exactly the swapped order in the family's menu — never the original one.
"""

from datetime import date, timedelta
from pathlib import Path
from uuid import uuid4

import pytest
from gaston.api import today as today_api

CONTRACT = "family.shopping-proposal/v1"


@pytest.fixture(autouse=True)
def isolated_proposal_store(monkeypatch, tmp_path: Path) -> None:
    """Confirming a real 14-meal weekly plan writes a `confirmations` row that
    `GET /v1/today` reads back for as long as its week is current or ahead — on
    the shared default `proposal_store` (used unmodified by most of this test
    suite) that would permanently leak a fake confirmed menu into every other
    test anchored at "today" (this one included, deliberately). `proposal_store`
    is one singleton object imported by reference into every API module, so
    redirecting its own `_database_path` and re-running its schema setup here
    redirects every module's view of it at once — no per-module patching needed.
    """
    from gaston.api import proposals as proposals_api
    from gaston.services.proposals import proposal_store
    from gaston.services.shopping_lists import SQLiteShoppingListStore

    database_path = tmp_path / "family.db"
    monkeypatch.setattr(proposal_store, "_database_path", database_path)
    proposal_store._initialize()  # noqa: SLF001 - intentional: (re)create schema at the new path
    # Confirming a shopping_list-type proposal also writes a real shopping list —
    # isolate that too, so this test never touches the shared default database.
    monkeypatch.setattr(proposals_api, "shopping_list_store", SQLiteShoppingListStore(database_path))


def _meal(day: date, meal_type: str) -> dict[str, object]:
    return {"date": day.isoformat(), "meal_type": meal_type, "recipe_name": f"Recette {day.isoformat()} {meal_type}"}


def _weekly_plan_body(week_start: date) -> dict[str, object]:
    meals = [_meal(week_start + timedelta(days=day), meal_type) for day in range(7) for meal_type in ("déjeuner", "dîner")]
    return {
        "type": "shopping_list",
        "contract": CONTRACT,
        "title": "Courses de la semaine",
        "items": [{"label": "riz"}],
        "meal_plan": meals,
    }


@pytest.fixture
def pending_weekly_plan(parent_client) -> tuple[str, date]:
    """A pending weekly-plan proposal, created the same way a real one would
    arrive (via /v1/intents is not the actual path for weekly plans — those are
    produced by the planning worker — so this fixture inserts directly through
    the same store the API reads, mirroring test_menu_slot_swaps.py's approach)."""
    from gaston.domain.intents import Proposal
    from gaston.services.proposals import proposal_store

    week_start = date(2026, 9, 14)  # a Monday
    proposal = Proposal(
        proposal_id=f"weekly-plan-{uuid4()}",
        status="pending_confirmation",
        effect="Retenir la proposition de Gaston pour examen parental",
        durable_change_applied=False,
        owner_parent_id="test-parent",
        details=_weekly_plan_body(week_start),
    )
    proposal_store.save(proposal)
    return proposal.proposal_id, week_start


class TestSwapWhilePending:
    def test_swapping_two_slots_exchanges_them_in_the_draft(self, parent_client, pending_weekly_plan) -> None:
        proposal_id, week_start = pending_weekly_plan
        first_date = week_start.isoformat()
        second_date = (week_start + timedelta(days=1)).isoformat()

        response = parent_client.post(
            f"/api/gaston/proposals/{proposal_id}/meal-plan-swaps",
            json={
                "first": {"date": first_date, "meal_type": "déjeuner"},
                "second": {"date": second_date, "meal_type": "dîner"},
            },
        )

        assert response.status_code == 200
        meal_plan = response.json()["details"]["meal_plan"]
        meals = {(meal["date"], meal["meal_type"]): meal["recipe_name"] for meal in meal_plan}
        assert meals[(first_date, "déjeuner")] == f"Recette {second_date} dîner"
        assert meals[(second_date, "dîner")] == f"Recette {first_date} déjeuner"

    def test_a_missing_slot_is_rejected_explicitly(self, parent_client, pending_weekly_plan) -> None:
        proposal_id, week_start = pending_weekly_plan

        response = parent_client.post(
            f"/api/gaston/proposals/{proposal_id}/meal-plan-swaps",
            json={
                "first": {"date": week_start.isoformat(), "meal_type": "déjeuner"},
                "second": {"date": "2099-01-01", "meal_type": "dîner"},
            },
        )

        assert response.status_code == 404

    def test_the_same_slot_twice_is_rejected_explicitly(self, parent_client, pending_weekly_plan) -> None:
        proposal_id, week_start = pending_weekly_plan
        first_date = week_start.isoformat()

        response = parent_client.post(
            f"/api/gaston/proposals/{proposal_id}/meal-plan-swaps",
            json={
                "first": {"date": first_date, "meal_type": "déjeuner"},
                "second": {"date": first_date, "meal_type": "déjeuner"},
            },
        )

        assert response.status_code == 422

    def test_an_unknown_proposal_is_404(self, parent_client) -> None:
        response = parent_client.post(
            "/api/gaston/proposals/does-not-exist/meal-plan-swaps",
            json={
                "first": {"date": "2026-09-14", "meal_type": "déjeuner"},
                "second": {"date": "2026-09-15", "meal_type": "dîner"},
            },
        )

        assert response.status_code == 404

    def test_an_expired_already_confirmed_proposal_is_rejected_explicitly(
        self, parent_client, pending_weekly_plan
    ) -> None:
        proposal_id, week_start = pending_weekly_plan
        confirm_response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")
        assert confirm_response.status_code == 200

        response = parent_client.post(
            f"/api/gaston/proposals/{proposal_id}/meal-plan-swaps",
            json={
                "first": {"date": week_start.isoformat(), "meal_type": "déjeuner"},
                "second": {"date": (week_start + timedelta(days=1)).isoformat(), "meal_type": "dîner"},
            },
        )

        assert response.status_code == 409

    def test_an_already_rejected_proposal_is_rejected_explicitly(self, parent_client, pending_weekly_plan) -> None:
        proposal_id, week_start = pending_weekly_plan
        reject_response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/reject")
        assert reject_response.status_code == 204

        response = parent_client.post(
            f"/api/gaston/proposals/{proposal_id}/meal-plan-swaps",
            json={
                "first": {"date": week_start.isoformat(), "meal_type": "déjeuner"},
                "second": {"date": (week_start + timedelta(days=1)).isoformat(), "meal_type": "dîner"},
            },
        )

        assert response.status_code == 409


class TestSwapThenConfirmMatchesTheMenu:
    def test_the_confirmed_menu_reflects_the_swapped_order_not_the_original(
        self, parent_client, pending_weekly_plan, monkeypatch
    ) -> None:
        proposal_id, week_start = pending_weekly_plan
        first_date = week_start.isoformat()
        second_date = (week_start + timedelta(days=1)).isoformat()

        class FixedDateTime:
            @classmethod
            def now(cls, _zone):
                from datetime import datetime

                return datetime.combine(week_start, datetime.min.time())

            @classmethod
            def fromisoformat(cls, value):
                from datetime import datetime

                return datetime.fromisoformat(value)

        monkeypatch.setattr(today_api, "datetime", FixedDateTime)

        original_first = f"Recette {first_date} déjeuner"
        original_second = f"Recette {second_date} dîner"

        swap_response = parent_client.post(
            f"/api/gaston/proposals/{proposal_id}/meal-plan-swaps",
            json={
                "first": {"date": first_date, "meal_type": "déjeuner"},
                "second": {"date": second_date, "meal_type": "dîner"},
            },
        )
        assert swap_response.status_code == 200

        confirm_response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")
        assert confirm_response.status_code == 200

        week_meals = parent_client.get("/api/gaston/today").json()["week_meals"]
        by_slot = {(meal["date"], meal["meal_type"]): meal["recipe_name"] for meal in week_meals}

        # The confirmed menu holds exactly the swapped order the parent validated —
        # never the plan Gaston originally proposed.
        assert by_slot[(first_date, "déjeuner")] == original_second
        assert by_slot[(second_date, "dîner")] == original_first
        assert by_slot[(first_date, "déjeuner")] != original_first
        assert by_slot[(second_date, "dîner")] != original_second

    def test_a_swap_after_confirmation_cannot_retroactively_change_the_menu(
        self, parent_client, pending_weekly_plan, monkeypatch
    ) -> None:
        """No durable change applies without explicit confirmation, and once
        confirmed, a plan is durable: a swap attempt after confirmation is
        rejected (see above) and must never alter the already-confirmed menu."""
        proposal_id, week_start = pending_weekly_plan
        first_date = week_start.isoformat()
        second_date = (week_start + timedelta(days=1)).isoformat()

        class FixedDateTime:
            @classmethod
            def now(cls, _zone):
                from datetime import datetime

                return datetime.combine(week_start, datetime.min.time())

            @classmethod
            def fromisoformat(cls, value):
                from datetime import datetime

                return datetime.fromisoformat(value)

        monkeypatch.setattr(today_api, "datetime", FixedDateTime)

        parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")
        before = parent_client.get("/api/gaston/today").json()["week_meals"]

        rejected_swap = parent_client.post(
            f"/api/gaston/proposals/{proposal_id}/meal-plan-swaps",
            json={
                "first": {"date": first_date, "meal_type": "déjeuner"},
                "second": {"date": second_date, "meal_type": "dîner"},
            },
        )
        assert rejected_swap.status_code == 409

        after = parent_client.get("/api/gaston/today").json()["week_meals"]
        assert after == before
