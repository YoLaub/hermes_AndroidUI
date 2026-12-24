from pathlib import Path

import pytest
from gaston.api import recipe_book as recipe_book_api
from gaston.services.recipe_book import SQLiteRecipeBookStore


def _entry_payload(**overrides: object) -> dict[str, object]:
    payload: dict[str, object] = {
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


@pytest.fixture(autouse=True)
def isolated_store(monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setattr(recipe_book_api, "recipe_book_store", SQLiteRecipeBookStore(tmp_path / "family.db"))


class TestRecipeBookCrud:
    def test_creating_an_entry_returns_it_with_a_generated_id(self, parent_client) -> None:
        response = parent_client.post("/api/gaston/recipe-book", json=_entry_payload())

        assert response.status_code == 201
        body = response.json()
        assert body["recipe_id"]
        assert body["name"] == "Poulet rôti aux légumes"

    def test_attention_points_is_optional(self, parent_client) -> None:
        response = parent_client.post("/api/gaston/recipe-book", json=_entry_payload(attention_points=""))
        assert response.status_code == 201
        assert response.json()["attention_points"] == ""

    def test_an_invalid_category_is_rejected(self, parent_client) -> None:
        response = parent_client.post("/api/gaston/recipe-book", json=_entry_payload(categories=["brunch"]))
        assert response.status_code == 422

    def test_a_recipe_can_be_saved_under_several_categories(self, parent_client) -> None:
        response = parent_client.post("/api/gaston/recipe-book", json=_entry_payload(categories=["déjeuner", "dîner"]))
        assert response.status_code == 201
        assert response.json()["categories"] == ["déjeuner", "dîner"]

    def test_listing_filters_by_category(self, parent_client) -> None:
        parent_client.post("/api/gaston/recipe-book", json=_entry_payload())
        parent_client.post("/api/gaston/recipe-book", json=_entry_payload(name="Tarte aux pommes", categories=["dessert"]))

        response = parent_client.get("/api/gaston/recipe-book", params={"category": "dessert"})

        assert response.status_code == 200
        names = [item["name"] for item in response.json()]
        assert names == ["Tarte aux pommes"]

    def test_getting_a_missing_entry_is_404(self, parent_client) -> None:
        assert parent_client.get("/api/gaston/recipe-book/missing").status_code == 404

    def test_updating_an_entry_replaces_it(self, parent_client) -> None:
        created = parent_client.post("/api/gaston/recipe-book", json=_entry_payload()).json()

        response = parent_client.put(
            f"/api/gaston/recipe-book/{created['recipe_id']}",
            json=_entry_payload(name="Poulet rôti, version rapide"),
        )

        assert response.status_code == 200
        assert response.json()["name"] == "Poulet rôti, version rapide"

    def test_updating_a_missing_entry_is_404(self, parent_client) -> None:
        response = parent_client.put("/api/gaston/recipe-book/missing", json=_entry_payload())
        assert response.status_code == 404

    def test_deleting_an_entry_removes_it(self, parent_client) -> None:
        created = parent_client.post("/api/gaston/recipe-book", json=_entry_payload()).json()

        delete_response = parent_client.delete(f"/api/gaston/recipe-book/{created['recipe_id']}")

        assert delete_response.status_code == 200
        assert parent_client.get(f"/api/gaston/recipe-book/{created['recipe_id']}").status_code == 404

    def test_deleting_a_missing_entry_is_404(self, parent_client) -> None:
        assert parent_client.delete("/api/gaston/recipe-book/missing").status_code == 404
