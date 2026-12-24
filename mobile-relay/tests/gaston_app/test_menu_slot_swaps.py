from pathlib import Path

import pytest
from gaston.api import today as today_api
from gaston.domain.intents import Proposal
from gaston.services.menu_slots import SQLiteMenuSlotStore


def _freeze_at_week_start(monkeypatch) -> None:
    class FixedDateTime:
        @classmethod
        def now(cls, _zone):
            from datetime import datetime

            return datetime(2026, 8, 31, 10, 0)

        @classmethod
        def fromisoformat(cls, value):
            from datetime import datetime

            return datetime.fromisoformat(value)

    monkeypatch.setattr(today_api, "datetime", FixedDateTime)


def _weekly_plan_proposal(proposal_id: str = "week-plan") -> Proposal:
    return Proposal(
        proposal_id=proposal_id,
        status="pending_confirmation",
        effect="Retenir la proposition de Gaston pour examen parental",
        durable_change_applied=False,
        owner_parent_id="test-parent",
        details={
            "type": "shopping_list",
            "contract": "family.shopping-proposal/v1",
            "title": "Courses de la semaine",
            "items": [{"label": "lait"}],
            "meal_plan": [
                {"date": f"2026-08-{day:02}" if day == 31 else f"2026-09-{day:02}", "meal_type": meal_type, "recipe_name": f"Repas {day}-{meal_type}"}
                for day in [31, 1, 2, 3, 4, 5, 6]
                for meal_type in ("déjeuner", "dîner")
            ],
        },
    )


@pytest.fixture
def menu_week(monkeypatch, tmp_path: Path) -> SQLiteMenuSlotStore:
    store = SQLiteMenuSlotStore(tmp_path / "menu.db")
    monkeypatch.setattr(today_api, "menu_slot_store", store)
    monkeypatch.setattr(
        today_api.proposal_store,
        "list_confirmations",
        lambda **_kwargs: [(_weekly_plan_proposal(), "test-parent")],
    )
    _freeze_at_week_start(monkeypatch)
    return store


def _recipe_at(client, date: str, meal_type: str) -> str:
    meals = client.get("/api/gaston/today").json()["week_meals"]
    return next(meal["recipe_name"] for meal in meals if meal["date"] == date and meal["meal_type"] == meal_type)


class TestSwap:
    def test_swapping_two_slots_exchanges_their_recipes(self, parent_client, menu_week) -> None:
        before_first = _recipe_at(parent_client, "2026-08-31", "déjeuner")
        before_second = _recipe_at(parent_client, "2026-09-03", "dîner")

        response = parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-08-31", "meal_type": "déjeuner"},
                "second": {"date": "2026-09-03", "meal_type": "dîner"},
            },
        )

        assert response.status_code == 200
        assert _recipe_at(parent_client, "2026-08-31", "déjeuner") == before_second
        assert _recipe_at(parent_client, "2026-09-03", "dîner") == before_first

    def test_the_swap_response_is_the_updated_menu(self, parent_client, menu_week) -> None:
        response = parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-08-31", "meal_type": "déjeuner"},
                "second": {"date": "2026-09-03", "meal_type": "dîner"},
            },
        )

        assert response.json() == parent_client.get("/api/gaston/today").json()

    def test_the_week_still_holds_exactly_its_fourteen_slots_after_a_swap(self, parent_client, menu_week) -> None:
        parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-08-31", "meal_type": "déjeuner"},
                "second": {"date": "2026-09-03", "meal_type": "dîner"},
            },
        )

        meals = parent_client.get("/api/gaston/today").json()["week_meals"]
        assert len(meals) == 14
        assert len({(meal["date"], meal["meal_type"]) for meal in meals}) == 14
        assert len({meal["recipe_name"] for meal in meals}) == 14

    def test_a_swap_survives_a_later_read(self, parent_client, menu_week) -> None:
        parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-09-01", "meal_type": "déjeuner"},
                "second": {"date": "2026-09-02", "meal_type": "déjeuner"},
            },
        )
        first_read = _recipe_at(parent_client, "2026-09-01", "déjeuner")

        assert _recipe_at(parent_client, "2026-09-01", "déjeuner") == first_read
        assert first_read == "Repas 2-déjeuner"

    def test_swapping_the_same_pair_twice_restores_the_original_order(self, parent_client, menu_week) -> None:
        original = _recipe_at(parent_client, "2026-09-01", "déjeuner")
        payload = {
            "first": {"date": "2026-09-01", "meal_type": "déjeuner"},
            "second": {"date": "2026-09-02", "meal_type": "dîner"},
        }

        parent_client.post("/api/gaston/menu/swaps", json=payload)
        parent_client.post("/api/gaston/menu/swaps", json=payload)

        assert _recipe_at(parent_client, "2026-09-01", "déjeuner") == original

    def test_chained_swaps_compose(self, parent_client, menu_week) -> None:
        parent_client.post(
            "/api/gaston/menu/swaps",
            json={"first": {"date": "2026-09-01", "meal_type": "déjeuner"}, "second": {"date": "2026-09-02", "meal_type": "déjeuner"}},
        )
        parent_client.post(
            "/api/gaston/menu/swaps",
            json={"first": {"date": "2026-09-02", "meal_type": "déjeuner"}, "second": {"date": "2026-09-03", "meal_type": "déjeuner"}},
        )

        assert _recipe_at(parent_client, "2026-09-01", "déjeuner") == "Repas 2-déjeuner"
        assert _recipe_at(parent_client, "2026-09-02", "déjeuner") == "Repas 3-déjeuner"
        assert _recipe_at(parent_client, "2026-09-03", "déjeuner") == "Repas 1-déjeuner"


class TestSwapRejection:
    def test_swapping_a_slot_with_itself_is_rejected(self, parent_client, menu_week) -> None:
        response = parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-08-31", "meal_type": "déjeuner"},
                "second": {"date": "2026-08-31", "meal_type": "déjeuner"},
            },
        )

        assert response.status_code == 422

    def test_swapping_a_slot_outside_the_menu_is_not_found(self, parent_client, menu_week) -> None:
        response = parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-08-31", "meal_type": "déjeuner"},
                "second": {"date": "2026-12-25", "meal_type": "dîner"},
            },
        )

        assert response.status_code == 404
        assert response.json() == {"detail": "menu slot not found"}

    def test_an_unknown_meal_type_is_rejected(self, parent_client, menu_week) -> None:
        response = parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-08-31", "meal_type": "brunch"},
                "second": {"date": "2026-09-01", "meal_type": "dîner"},
            },
        )

        assert response.status_code == 422

    def test_a_malformed_date_is_rejected(self, parent_client, menu_week) -> None:
        response = parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "31/08/2026", "meal_type": "déjeuner"},
                "second": {"date": "2026-09-01", "meal_type": "dîner"},
            },
        )

        assert response.status_code == 422

    def test_swapping_across_two_stacked_weeks_is_rejected(self, parent_client, monkeypatch, tmp_path: Path) -> None:
        monkeypatch.setattr(today_api, "menu_slot_store", SQLiteMenuSlotStore(tmp_path / "m.db"))
        next_week = Proposal(
            proposal_id="week-plan-next", status="pending_confirmation",
            effect="Retenir la proposition de Gaston pour examen parental",
            durable_change_applied=False, owner_parent_id="test-parent",
            details={
                "type": "shopping_list", "contract": "family.shopping-proposal/v1",
                "title": "Courses S+1", "items": [{"label": "lait"}],
                "meal_plan": [
                    {"date": f"2026-09-{d:02}", "meal_type": mt, "recipe_name": f"S1 {d}-{mt}"}
                    for d in range(7, 14) for mt in ("déjeuner", "dîner")
                ],
            },
        )
        monkeypatch.setattr(
            today_api.proposal_store, "list_confirmations",
            lambda **_k: [(_weekly_plan_proposal(), "test-parent"), (next_week, "test-parent")],
        )
        _freeze_at_week_start(monkeypatch)

        response = parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-09-01", "meal_type": "déjeuner"},
                "second": {"date": "2026-09-08", "meal_type": "déjeuner"},
            },
        )

        assert response.status_code == 409
        # A swap within the second week is still fine.
        assert parent_client.post(
            "/api/gaston/menu/swaps",
            json={
                "first": {"date": "2026-09-08", "meal_type": "déjeuner"},
                "second": {"date": "2026-09-09", "meal_type": "déjeuner"},
            },
        ).status_code == 200


class TestIsolation:
    def test_a_swap_is_shared_by_both_parents(self, parent_client, menu_week) -> None:
        parent_client.post(
            "/api/gaston/menu/swaps",
            json={"first": {"date": "2026-09-01", "meal_type": "déjeuner"}, "second": {"date": "2026-09-02", "meal_type": "déjeuner"}},
        )

        # The family menu arrangement, not one per parent.
        assert menu_week.assignments(plan_signature="week-plan") == {
            ("2026-09-01", "déjeuner"): ("2026-09-02", "déjeuner"),
            ("2026-09-02", "déjeuner"): ("2026-09-01", "déjeuner"),
        }

    def test_confirming_a_new_weekly_plan_drops_the_previous_swaps(self, monkeypatch, parent_client, menu_week) -> None:
        parent_client.post(
            "/api/gaston/menu/swaps",
            json={"first": {"date": "2026-09-01", "meal_type": "déjeuner"}, "second": {"date": "2026-09-02", "meal_type": "déjeuner"}},
        )
        assert _recipe_at(parent_client, "2026-09-01", "déjeuner") == "Repas 2-déjeuner"

        monkeypatch.setattr(
            today_api.proposal_store,
            "list_confirmations",
            lambda **_kwargs: [(_weekly_plan_proposal("later-plan"), "test-parent")],
        )

        assert _recipe_at(parent_client, "2026-09-01", "déjeuner") == "Repas 1-déjeuner"
