"""Regression coverage for issue #33: a Book recipe edited through
`PUT /v1/recipe-book/{recipe_id}` must actually be persisted.

- A fresh read after a validated edit returns exactly the edited version.
- A failure partway through the write leaves the previous recipe intact
  (atomic save).
- A failure is surfaced to the client as an actionable error, not a bare 500.
- Family recipe content is never written to the application logs, success
  or failure.
"""

import logging
import sqlite3
from pathlib import Path

import pytest
from family_app import app
from fastapi.testclient import TestClient
from gaston.api import recipe_book as recipe_book_api
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent
from gaston.services.recipe_book import SQLiteRecipeBookStore

ORIGINAL_NAME = "Poulet rôti aux légumes"
EDITED_NAME = "Poulet rôti, version rapide"


def _entry_payload(**overrides: object) -> dict[str, object]:
    payload: dict[str, object] = {
        "name": ORIGINAL_NAME,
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
def isolated_store(monkeypatch, tmp_path: Path) -> SQLiteRecipeBookStore:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    monkeypatch.setattr(recipe_book_api, "recipe_book_store", store)
    return store


@pytest.fixture
def parent_client_tolerant() -> TestClient:
    """A client that lets server errors reach the test as HTTP responses
    instead of raising in-process, so the error-handling contract itself can
    be asserted rather than the raw traceback."""
    app.dependency_overrides[require_parent] = lambda: ParentPrincipal("test-parent")
    try:
        yield TestClient(app, raise_server_exceptions=False)
    finally:
        app.dependency_overrides.clear()


class TestReReadAfterUpdate:
    def test_a_fresh_read_after_a_validated_edit_returns_exactly_that_edit(
        self, isolated_store: SQLiteRecipeBookStore, parent_client
    ) -> None:
        created = parent_client.post("/api/gaston/recipe-book", json=_entry_payload()).json()

        put_response = parent_client.put(
            f"/api/gaston/recipe-book/{created['recipe_id']}", json=_entry_payload(name=EDITED_NAME)
        )
        assert put_response.status_code == 200

        reread = parent_client.get(f"/api/gaston/recipe-book/{created['recipe_id']}")
        assert reread.status_code == 200
        assert reread.json() == put_response.json()
        assert reread.json()["name"] == EDITED_NAME

    def test_the_success_response_matches_what_a_brand_new_store_instance_reads(
        self, isolated_store: SQLiteRecipeBookStore, parent_client, tmp_path: Path
    ) -> None:
        """Reflects the actual persisted state rather than the request echoed back:
        a second store instance pointed at the same database file must see it too."""
        created = parent_client.post("/api/gaston/recipe-book", json=_entry_payload()).json()
        put_response = parent_client.put(
            f"/api/gaston/recipe-book/{created['recipe_id']}", json=_entry_payload(name=EDITED_NAME)
        )

        reopened = SQLiteRecipeBookStore(tmp_path / "family.db")
        persisted = reopened.get(created["recipe_id"])

        assert persisted is not None
        assert {**persisted.model_dump(), "drawing_id": None} == put_response.json()


class TestUpdateIsAtomic:
    def test_a_failure_partway_through_the_write_does_not_change_the_stored_entry(
        self, isolated_store: SQLiteRecipeBookStore, monkeypatch
    ) -> None:
        from gaston.domain.recipe_book import RecipeBookEntry

        original = RecipeBookEntry.model_validate({**_entry_payload(), "recipe_id": "recipe-1"})
        isolated_store.save(original)

        def boom(connection: sqlite3.Connection, entry: RecipeBookEntry) -> None:
            raise sqlite3.OperationalError("disk I/O error")

        monkeypatch.setattr(SQLiteRecipeBookStore, "_replace_categories", staticmethod(boom))

        edited = RecipeBookEntry.model_validate({**_entry_payload(name=EDITED_NAME), "recipe_id": "recipe-1"})
        with pytest.raises(sqlite3.OperationalError):
            isolated_store.update("recipe-1", edited)

        survivor = isolated_store.get("recipe-1")
        assert survivor is not None
        assert survivor.name == ORIGINAL_NAME


class TestUpdateFailureIsActionableAndSilentInLogs:
    def test_a_store_failure_returns_an_actionable_error_not_a_bare_500(
        self, isolated_store: SQLiteRecipeBookStore, parent_client_tolerant, monkeypatch
    ) -> None:
        created = parent_client_tolerant.post("/api/gaston/recipe-book", json=_entry_payload()).json()

        def boom(self: SQLiteRecipeBookStore, recipe_id: str, entry: object, *, expected_revision: int | None = None) -> None:
            raise sqlite3.OperationalError("disk I/O error")

        monkeypatch.setattr(SQLiteRecipeBookStore, "update", boom)

        response = parent_client_tolerant.put(
            f"/api/gaston/recipe-book/{created['recipe_id']}", json=_entry_payload(name=EDITED_NAME)
        )

        assert response.status_code == 503
        body = response.json()
        assert "detail" in body and body["detail"]
        assert "disk I/O error" not in body["detail"]

    def test_a_failed_update_never_logs_the_recipe_content(
        self, isolated_store: SQLiteRecipeBookStore, parent_client_tolerant, monkeypatch, caplog
    ) -> None:
        created = parent_client_tolerant.post("/api/gaston/recipe-book", json=_entry_payload()).json()

        def boom(self: SQLiteRecipeBookStore, recipe_id: str, entry: object, *, expected_revision: int | None = None) -> None:
            raise sqlite3.OperationalError("disk I/O error")

        monkeypatch.setattr(SQLiteRecipeBookStore, "update", boom)

        with caplog.at_level(logging.DEBUG):
            parent_client_tolerant.put(
                f"/api/gaston/recipe-book/{created['recipe_id']}", json=_entry_payload(name=EDITED_NAME)
            )

        logged_text = "\n".join(record.getMessage() for record in caplog.records)
        assert ORIGINAL_NAME not in logged_text
        assert EDITED_NAME not in logged_text
        assert "poulet" not in logged_text.lower()

    def test_a_successful_update_never_logs_the_recipe_content(
        self, isolated_store: SQLiteRecipeBookStore, parent_client, caplog
    ) -> None:
        created = parent_client.post("/api/gaston/recipe-book", json=_entry_payload()).json()

        with caplog.at_level(logging.DEBUG):
            parent_client.put(f"/api/gaston/recipe-book/{created['recipe_id']}", json=_entry_payload(name=EDITED_NAME))

        logged_text = "\n".join(record.getMessage() for record in caplog.records)
        assert ORIGINAL_NAME not in logged_text
        assert EDITED_NAME not in logged_text
