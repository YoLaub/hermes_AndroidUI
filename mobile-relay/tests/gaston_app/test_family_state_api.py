from pathlib import Path

import pytest
from family_app import app
from fastapi.testclient import TestClient
from gaston.api import family_state as family_state_api
from gaston.api import recipe_book as recipe_book_api
from gaston.services.family_state import KNOWN_FAMILY_DOMAINS, SQLiteFamilyStateStore
from gaston.services.recipe_book import SQLiteRecipeBookStore


@pytest.fixture(autouse=True)
def isolated_store(monkeypatch, tmp_path: Path) -> SQLiteFamilyStateStore:
    """Every API module keeps its own store handle onto the same underlying
    database file (in production, that file is what actually shares state — see
    docs/android-parent-integration.md). In tests, isolating that shared file
    means pointing every module's handle at the same tmp path."""
    database_path = tmp_path / "family.db"
    store = SQLiteFamilyStateStore(database_path)
    monkeypatch.setattr(family_state_api, "family_state_store", store)
    monkeypatch.setattr(recipe_book_api, "family_state_store", store)
    monkeypatch.setattr(recipe_book_api, "recipe_book_store", SQLiteRecipeBookStore(database_path))
    return store


def test_an_unauthenticated_request_is_rejected() -> None:
    response = TestClient(app).get("/api/gaston/family-state")
    assert response.status_code in (401, 503)


def test_a_fresh_family_has_every_domain_at_revision_zero(parent_client) -> None:
    response = parent_client.get("/api/gaston/family-state")

    assert response.status_code == 200
    body = response.json()
    assert body["revision"] == 0
    assert set(body["domains"]) == set(KNOWN_FAMILY_DOMAINS)
    for domain in KNOWN_FAMILY_DOMAINS:
        assert body["domains"][domain]["revision"] == 0
        assert body["domains"][domain]["updated_at"] is None


def test_a_shared_mutation_is_visible_to_the_other_parent_via_the_revision(parent_client) -> None:
    baseline = parent_client.get("/api/gaston/family-state").json()

    parent_client.post(
        "/api/gaston/recipe-book",
        json={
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
        },
    )

    after = parent_client.get("/api/gaston/family-state").json()

    assert after["domains"]["recipe_book"]["revision"] == baseline["domains"]["recipe_book"]["revision"] + 1
    assert after["domains"]["recipe_book"]["updated_at"] is not None
    assert after["revision"] > baseline["revision"]
    # An unrelated domain does not move.
    assert after["domains"]["inventory"]["revision"] == baseline["domains"]["inventory"]["revision"]
