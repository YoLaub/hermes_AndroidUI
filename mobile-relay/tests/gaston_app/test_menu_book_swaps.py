from pathlib import Path

import pytest
from gaston.api import menu_regenerations as regenerations_api
from gaston.api import recipe_book as recipe_book_api
from gaston.api import today as today_api
from gaston.services.recipe_book import SQLiteRecipeBookStore
from test_meal_regeneration import _freeze_at_week_start, _weekly_plan


def _entry_payload(**overrides: object) -> dict[str, object]:
    payload: dict[str, object] = {
        "recipe_id": "book-1",
        "name": "Poulet rôti aux légumes",
        "categories": ["dîner"],
        "portions": 4,
        "planning": {
            "preparation_active": "15 min",
            "cooking_or_waiting": "35 min",
            "duration_total": "50 min",
            "difficulty": "facile",
            "essential_equipment": ["four"],
        },
        "ingredients": [{"name": "poulet", "quantity": "800", "unit": "g", "note": "morceaux"}],
        "preparation": ["Préchauffer le four."],
        "attention_points": "Vérifier la cuisson complète.",
    }
    payload.update(overrides)
    return payload


@pytest.fixture
def book(monkeypatch, tmp_path: Path) -> SQLiteRecipeBookStore:
    from gaston.domain.recipe_book import RecipeBookEntry

    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    store.save(RecipeBookEntry.model_validate(_entry_payload()))
    monkeypatch.setattr(recipe_book_api, "recipe_book_store", store)
    monkeypatch.setattr(regenerations_api, "recipe_book_store", store)
    return store


@pytest.fixture
def week(monkeypatch) -> None:
    monkeypatch.setattr(
        regenerations_api.proposal_store, "list_confirmations", lambda **_kwargs: [(_weekly_plan(), "test-parent")]
    )
    monkeypatch.setattr(regenerations_api.proposal_store, "list_pending", lambda **_kwargs: [])
    _freeze_at_week_start(monkeypatch)


class TestBookSwap:
    def test_swapping_a_slot_with_a_book_recipe_applies_at_once(
        self, parent_client, book, week
    ) -> None:
        response = parent_client.post(
            "/api/gaston/menu/book-swaps",
            json={"date": "2026-09-03", "meal_type": "dîner", "recipe_id": "book-1"},
        )

        assert response.status_code == 201
        body = response.json()
        assert body["status"] == "confirmed"
        assert body["durable_change_applied"] is True
        assert body["details"]["recipe"]["name"] == "Poulet rôti aux légumes"
        assert body["details"]["menu_slot"] == {"date": "2026-09-03", "meal_type": "dîner", "timezone": "Europe/Paris"}

    def test_what_is_stored_is_a_complete_menu_entry(self, parent_client, book, week) -> None:
        """Regression: a book-swap recipe missing the full wiki shape, or a menu_slot
        missing its timezone, makes /confirm fail 409 for every retry — not just for
        a past date, since neither field depends on the date at all."""
        from gaston.domain.menu_effects import ConfirmedMenuEntry

        response = parent_client.post(
            "/api/gaston/menu/book-swaps",
            json={"date": "2026-09-03", "meal_type": "dîner", "recipe_id": "book-1"},
        )
        proposal_id = response.json()["proposal_id"]
        stored = regenerations_api.proposal_store.get(proposal_id)

        # Exercises exactly what /confirm relies on to write the menu — without needing
        # a configured wiki writer or a real GitHub call.
        confirmed = ConfirmedMenuEntry.from_proposal(stored)
        assert confirmed.recipe_name == "Poulet rôti aux légumes"

    def test_an_unknown_slot_is_404(self, parent_client, book, week) -> None:
        response = parent_client.post(
            "/api/gaston/menu/book-swaps",
            json={"date": "2099-01-01", "meal_type": "dîner", "recipe_id": "book-1"},
        )
        assert response.status_code == 404

    def test_an_unknown_recipe_is_404(self, parent_client, book, week) -> None:
        response = parent_client.post(
            "/api/gaston/menu/book-swaps",
            json={"date": "2026-09-03", "meal_type": "dîner", "recipe_id": "missing"},
        )
        assert response.status_code == 404

    def test_swapping_a_slot_for_a_date_already_past_is_rejected(self, parent_client, book, monkeypatch) -> None:
        class FixedDateTime:
            @classmethod
            def now(cls, _zone):
                from datetime import datetime

                return datetime(2026, 9, 4, 10, 0)

            @classmethod
            def fromisoformat(cls, value):
                from datetime import datetime

                return datetime.fromisoformat(value)

        monkeypatch.setattr(
            regenerations_api.proposal_store, "list_confirmations", lambda **_kwargs: [(_weekly_plan(), "test-parent")]
        )
        monkeypatch.setattr(regenerations_api.proposal_store, "list_pending", lambda **_kwargs: [])
        monkeypatch.setattr(regenerations_api, "datetime", FixedDateTime)
        monkeypatch.setattr(today_api, "datetime", FixedDateTime)

        response = parent_client.post(
            "/api/gaston/menu/book-swaps",
            json={"date": "2026-09-03", "meal_type": "dîner", "recipe_id": "book-1"},
        )

        assert response.status_code == 409

    def test_it_never_calls_gaston(self, parent_client, book, week, monkeypatch) -> None:
        def _must_not_be_called() -> None:
            raise AssertionError("book-swaps must never call Gaston")

        monkeypatch.setattr(regenerations_api, "_reasoning_client", _must_not_be_called)

        response = parent_client.post(
            "/api/gaston/menu/book-swaps",
            json={"date": "2026-09-03", "meal_type": "dîner", "recipe_id": "book-1"},
        )

        assert response.status_code == 201
