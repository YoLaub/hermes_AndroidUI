"""Integration coverage for issue #34: two parents editing the same Book recipe
must get a deterministic, documented outcome instead of one silently clobbering
the other's edit.
"""

import sqlite3
import threading
from pathlib import Path

import pytest
from gaston.api import recipe_book as recipe_book_api
from gaston.services.recipe_book import RecipeBookConflict, SQLiteRecipeBookStore

ORIGINAL_NAME = "Poulet rôti aux légumes"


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


@pytest.fixture(autouse=True)
def isolated_store(monkeypatch, tmp_path: Path) -> SQLiteRecipeBookStore:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    monkeypatch.setattr(recipe_book_api, "recipe_book_store", store)
    return store


class TestConcurrentEditByBothParents:
    def test_both_parents_read_then_one_edits_first_and_wins(self, parent_client) -> None:
        created = parent_client.post("/api/gaston/recipe-book", json=_entry_payload()).json()
        assert created["revision"] == 1

        # Both parents open the recipe at revision 1.
        parent_a_view = parent_client.get(f"/api/gaston/recipe-book/{created['recipe_id']}").json()
        parent_b_view = parent_client.get(f"/api/gaston/recipe-book/{created['recipe_id']}").json()
        assert parent_a_view["revision"] == parent_b_view["revision"] == 1

        # Parent A saves first, guarding the write with the revision they read.
        a_response = parent_client.put(
            f"/api/gaston/recipe-book/{created['recipe_id']}",
            json=_entry_payload(name="Version de Papa", expected_revision=parent_a_view["revision"]),
        )
        assert a_response.status_code == 200
        assert a_response.json()["revision"] == 2

        # Parent B saves against the now-stale revision they originally read.
        b_response = parent_client.put(
            f"/api/gaston/recipe-book/{created['recipe_id']}",
            json=_entry_payload(name="Version de Maman", expected_revision=parent_b_view["revision"]),
        )

        assert b_response.status_code == 409
        conflict_body = b_response.json()["detail"]
        assert conflict_body["current"]["name"] == "Version de Papa"
        assert conflict_body["current"]["revision"] == 2

        # Nothing was silently overwritten: the persisted recipe is exactly
        # parent A's edit, and parent B can retry against the current revision.
        final = parent_client.get(f"/api/gaston/recipe-book/{created['recipe_id']}").json()
        assert final["name"] == "Version de Papa"

        retry = parent_client.put(
            f"/api/gaston/recipe-book/{created['recipe_id']}",
            json=_entry_payload(name="Version de Maman, fusionnée", expected_revision=final["revision"]),
        )
        assert retry.status_code == 200
        assert retry.json()["name"] == "Version de Maman, fusionnée"
        assert retry.json()["revision"] == 3

    def test_an_edit_without_expected_revision_still_works_unguarded(self, parent_client) -> None:
        """Backward compatible: a client that does not opt into concurrency
        guarding still gets a plain full replacement, as before this feature."""
        created = parent_client.post("/api/gaston/recipe-book", json=_entry_payload()).json()

        response = parent_client.put(
            f"/api/gaston/recipe-book/{created['recipe_id']}", json=_entry_payload(name="Édition sans garde")
        )

        assert response.status_code == 200
        assert response.json()["name"] == "Édition sans garde"
        assert response.json()["revision"] == 2

    def test_a_second_writer_is_blocked_not_interleaved_at_the_storage_layer(
        self, isolated_store: SQLiteRecipeBookStore
    ) -> None:
        """`BEGIN IMMEDIATE` in `update()` means a real concurrent writer against
        the same row is serialized by SQLite rather than racing the read-check
        inside this process — this is the guarantee `expected_revision` relies on."""
        from gaston.domain.recipe_book import RecipeBookEntry

        original = RecipeBookEntry.model_validate({**_entry_payload(), "recipe_id": "recipe-1"})
        isolated_store.save(original)

        entered_transaction = threading.Event()
        release_writer_a = threading.Event()
        results: dict[str, object] = {}

        def writer_a() -> None:
            connection = sqlite3.connect(isolated_store._database_path)  # noqa: SLF001 - test needs a raw hold
            connection.execute("BEGIN IMMEDIATE")
            connection.execute("UPDATE recipe_book SET name = name WHERE recipe_id = 'recipe-1'")
            entered_transaction.set()
            release_writer_a.wait(timeout=2)
            connection.commit()
            connection.close()

        thread = threading.Thread(target=writer_a)
        thread.start()
        entered_transaction.wait(timeout=2)

        def writer_b() -> None:
            edited = RecipeBookEntry.model_validate({**_entry_payload(name="Version B"), "recipe_id": "recipe-1"})
            try:
                results["value"] = isolated_store.update("recipe-1", edited, expected_revision=1)
            except sqlite3.OperationalError as error:
                results["error"] = error

        b_thread = threading.Thread(target=writer_b)
        b_thread.start()
        # Give writer B a moment to attempt (and block on) the lock.
        b_thread.join(timeout=0.3)
        assert b_thread.is_alive(), "writer B should be blocked while writer A holds the write lock"

        release_writer_a.set()
        thread.join(timeout=2)
        b_thread.join(timeout=2)

        assert "error" not in results
        assert results["value"].name == "Version B"

    def test_a_conflict_raised_by_the_store_does_not_touch_the_stored_row(
        self, isolated_store: SQLiteRecipeBookStore
    ) -> None:
        from gaston.domain.recipe_book import RecipeBookEntry

        original = RecipeBookEntry.model_validate({**_entry_payload(), "recipe_id": "recipe-1"})
        isolated_store.save(original)
        isolated_store.update("recipe-1", RecipeBookEntry.model_validate({**_entry_payload(name="A"), "recipe_id": "recipe-1"}))

        stale_edit = RecipeBookEntry.model_validate({**_entry_payload(name="B"), "recipe_id": "recipe-1"})
        with pytest.raises(RecipeBookConflict) as excinfo:
            isolated_store.update("recipe-1", stale_edit, expected_revision=1)

        assert excinfo.value.current.name == "A"
        assert isolated_store.get("recipe-1").name == "A"
