import json
import logging
import sqlite3
from pathlib import Path

from gaston.domain.recipe_book import RecipeBookEntry
from gaston.services.recipe_book import SQLiteRecipeBookStore


def entry(**overrides: object) -> RecipeBookEntry:
    fields: dict[str, object] = {
        "recipe_id": "recipe-1",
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
    fields.update(overrides)
    return RecipeBookEntry.model_validate(fields)


def test_store_survives_recreation(tmp_path: Path) -> None:
    database_path = tmp_path / "family.db"
    SQLiteRecipeBookStore(database_path).save(entry())

    restarted_store = SQLiteRecipeBookStore(database_path)
    restored = restarted_store.get("recipe-1")

    assert restored is not None
    assert restored.name == "Poulet rôti aux légumes"
    assert restored.categories == ["dîner"]


def test_list_filters_by_category(tmp_path: Path) -> None:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    store.save(entry(recipe_id="recipe-1", categories=["dîner"]))
    store.save(entry(recipe_id="recipe-2", categories=["dessert"], name="Tarte aux pommes"))

    assert [item.recipe_id for item in store.list()] == ["recipe-1", "recipe-2"]  # sorted by name
    assert [item.recipe_id for item in store.list(category="dessert")] == ["recipe-2"]
    assert store.list(category="collation") == []


def test_a_recipe_in_several_categories_is_found_by_any_of_them(tmp_path: Path) -> None:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    store.save(entry(recipe_id="recipe-1", categories=["déjeuner", "dîner"]))

    assert [item.recipe_id for item in store.list(category="déjeuner")] == ["recipe-1"]
    assert [item.recipe_id for item in store.list(category="dîner")] == ["recipe-1"]
    assert store.list(category="dessert") == []


def test_update_replaces_an_existing_entry(tmp_path: Path) -> None:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    store.save(entry())

    updated = store.update("recipe-1", entry(name="Poulet rôti, version rapide"))

    assert updated is not None
    assert store.get("recipe-1").name == "Poulet rôti, version rapide"


def test_update_replaces_the_categories_too(tmp_path: Path) -> None:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    store.save(entry(categories=["dîner"]))

    store.update("recipe-1", entry(categories=["petit-déjeuner"]))

    assert store.list(category="dîner") == []
    assert [item.recipe_id for item in store.list(category="petit-déjeuner")] == ["recipe-1"]


def test_update_a_missing_entry_returns_none(tmp_path: Path) -> None:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    assert store.update("missing", entry()) is None


def test_delete_removes_an_entry_and_reports_whether_it_existed(tmp_path: Path) -> None:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    store.save(entry())

    assert store.delete("recipe-1") is True
    assert store.get("recipe-1") is None
    assert store.delete("recipe-1") is False


def test_delete_removes_the_categories_too(tmp_path: Path) -> None:
    store = SQLiteRecipeBookStore(tmp_path / "family.db")
    store.save(entry(categories=["dîner"]))

    store.delete("recipe-1")

    assert store.list(category="dîner") == []


def _insert_raw_legacy_row(database_path: Path, recipe_id: str, entry_json_without_categories: dict) -> None:
    """Simulate a row written before `categories` existed on `RecipeBookEntry` — its
    stored `entry_json` predates the field entirely, unlike a merely-empty list."""
    connection = sqlite3.connect(database_path)
    try:
        connection.execute(
            "INSERT INTO recipe_book (recipe_id, name, entry_json) VALUES (?, ?, ?)",
            (recipe_id, entry_json_without_categories["name"], json.dumps(entry_json_without_categories)),
        )
        connection.commit()
    finally:
        connection.close()


def _legacy_entry_json(recipe_id: str) -> dict:
    return {
        "recipe_id": recipe_id,
        "name": "Ancienne recette sans catégorie",
        "portions": 4,
        "planning": {
            "preparation_active": "10 min",
            "cooking_or_waiting": "20 min",
            "duration_total": "30 min",
            "difficulty": "facile",
            "essential_equipment": ["poêle"],
        },
        "ingredients": [{"name": "riz", "quantity": "200", "unit": "g", "note": ""}],
        "preparation": ["Cuire le riz."],
        "attention_points": "Surveiller la cuisson.",
        "revision": 1,
        "updated_at": None,
        # No "categories" key at all: this predates that field, unlike `categories: []`
        # which would fail min_length validation the same way but for a different reason.
    }


def test_list_skips_a_legacy_row_missing_categories_instead_of_crashing(tmp_path: Path, caplog) -> None:
    database_path = tmp_path / "family.db"
    store = SQLiteRecipeBookStore(database_path)
    store.save(entry(recipe_id="recipe-1", categories=["dîner"]))
    _insert_raw_legacy_row(database_path, "legacy-1", _legacy_entry_json("legacy-1"))

    with caplog.at_level(logging.WARNING):
        result = store.list()

    assert [item.recipe_id for item in result] == ["recipe-1"]
    assert any("legacy-1" in record.getMessage() for record in caplog.records)
    # Never log the unreadable recipe's own content, only its id.
    assert not any("Ancienne recette" in record.getMessage() for record in caplog.records)


def test_get_returns_none_for_a_legacy_row_missing_categories_instead_of_raising(tmp_path: Path) -> None:
    database_path = tmp_path / "family.db"
    store = SQLiteRecipeBookStore(database_path)
    _insert_raw_legacy_row(database_path, "legacy-1", _legacy_entry_json("legacy-1"))

    assert store.get("legacy-1") is None


def test_list_by_category_also_survives_a_legacy_row(tmp_path: Path) -> None:
    database_path = tmp_path / "family.db"
    store = SQLiteRecipeBookStore(database_path)
    store.save(entry(recipe_id="recipe-1", categories=["dîner"]))
    _insert_raw_legacy_row(database_path, "legacy-1", _legacy_entry_json("legacy-1"))

    assert [item.recipe_id for item in store.list(category="dîner")] == ["recipe-1"]


# -- Migration off the pre-multi-category schema (PR #29, before the join table) ----
# Production still had a physical NOT NULL `category` column directly on `recipe_book`
# from before multi-category support: `CREATE TABLE IF NOT EXISTS` never touches an
# already-existing table, so nothing ever dropped it. Every `save()` since then omitted
# that column entirely, so every *new* recipe creation raised
# `sqlite3.IntegrityError: NOT NULL constraint failed: recipe_book.category` — reads and
# updates of already-existing rows were unaffected, which is why this went unnoticed
# until a parent tried to add a brand new recipe.


def _create_pre_multi_category_schema(database_path: Path) -> None:
    connection = sqlite3.connect(database_path)
    try:
        connection.executescript(
            """
            CREATE TABLE recipe_book (
                recipe_id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                category TEXT NOT NULL,
                entry_json TEXT NOT NULL
            );
            """
        )
        connection.commit()
    finally:
        connection.close()


def _insert_pre_multi_category_row(database_path: Path, recipe_id: str, category: str) -> None:
    connection = sqlite3.connect(database_path)
    try:
        connection.execute(
            "INSERT INTO recipe_book (recipe_id, name, category, entry_json) VALUES (?, ?, ?, ?)",
            (recipe_id, "Ancienne recette à catégorie unique", category, json.dumps(_legacy_entry_json(recipe_id))),
        )
        connection.commit()
    finally:
        connection.close()


def test_opening_a_pre_multi_category_database_heals_its_rows_instead_of_leaving_them_broken(
    tmp_path: Path,
) -> None:
    database_path = tmp_path / "family.db"
    _create_pre_multi_category_schema(database_path)
    _insert_pre_multi_category_row(database_path, "legacy-1", "dîner")

    store = SQLiteRecipeBookStore(database_path)

    # The leftover column's own value becomes the recipe's category — a full repair,
    # not just a skip: it becomes visible again instead of quietly disappearing.
    assert [item.recipe_id for item in store.list()] == ["legacy-1"]
    assert store.get("legacy-1").categories == ["dîner"]
    assert [item.recipe_id for item in store.list(category="dîner")] == ["legacy-1"]


def test_a_new_recipe_can_be_created_after_opening_a_pre_multi_category_database(tmp_path: Path) -> None:
    database_path = tmp_path / "family.db"
    _create_pre_multi_category_schema(database_path)
    _insert_pre_multi_category_row(database_path, "legacy-1", "dîner")
    store = SQLiteRecipeBookStore(database_path)

    # This used to raise sqlite3.IntegrityError: NOT NULL constraint failed:
    # recipe_book.category — save() never supplied a value for the leftover column.
    store.save(entry(recipe_id="new-1", categories=["dessert"]))

    assert [item.recipe_id for item in store.list(category="dessert")] == ["new-1"]


def test_the_pre_multi_category_migration_is_idempotent_across_restarts(tmp_path: Path) -> None:
    database_path = tmp_path / "family.db"
    _create_pre_multi_category_schema(database_path)
    _insert_pre_multi_category_row(database_path, "legacy-1", "dîner")
    SQLiteRecipeBookStore(database_path)

    # A fresh process restart re-opens the same (now-migrated) file.
    restarted_store = SQLiteRecipeBookStore(database_path)

    assert [item.recipe_id for item in restarted_store.list()] == ["legacy-1"]
    assert [item.recipe_id for item in restarted_store.list(category="dîner")] == ["legacy-1"]
