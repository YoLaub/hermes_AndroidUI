from io import BytesIO
from pathlib import Path
from urllib.error import HTTPError, URLError

import pytest
from gaston.api import recipe_book as recipe_book_api
from gaston.reasoning.hermes import RecipeOutputError
from gaston.services.recipe_book import SQLiteRecipeBookStore


def _internal_draft(**overrides: object) -> dict[str, object]:
    draft: dict[str, object] = {
        "name": "Gratin de courgettes",
        "categories": ["dîner"],
        "portions": 4,
        "planning": {
            "preparation_active": "15 min", "cooking_or_waiting": "40 min", "duration_total": "55 min",
            "difficulty": "facile", "essential_equipment": ["plat à gratin"],
        },
        "ingredients": [{"name": "courgettes", "quantity": "800", "unit": "g", "note": ""}],
        "preparation": ["Couper les courgettes.", "Enfourner 40 minutes."],
        "attention_points": "",
        "estimated_fields": ["difficulty"],
    }
    draft.update(overrides)
    return draft


class FakeGaston:
    answer: object = None
    error: Exception | None = None
    seen: list[str] = []

    def __init__(self, **_kwargs) -> None:
        pass

    def structure_recipe(self, text: str) -> object:
        FakeGaston.seen.append(text)
        if FakeGaston.error is not None:
            raise FakeGaston.error
        return FakeGaston.answer


@pytest.fixture(autouse=True)
def isolated(monkeypatch, tmp_path: Path):
    book = SQLiteRecipeBookStore(tmp_path / "family.db")
    monkeypatch.setattr(recipe_book_api, "recipe_book_store", book)
    monkeypatch.setattr(recipe_book_api, "GastonReasoningClient", FakeGaston)
    FakeGaston.answer, FakeGaston.error, FakeGaston.seen = _internal_draft(), None, []
    return book


def test_a_parents_text_comes_back_as_a_draft_and_nothing_is_saved(parent_client, isolated) -> None:
    response = parent_client.post("/api/gaston/recipe-book/drafts", json={"text": "  Mon gratin de courgettes  "})

    assert response.status_code == 200
    body = response.json()
    assert body["name"] == "Gratin de courgettes"
    assert body["estimated_fields"] == ["difficulty"]
    assert "recipe_id" not in body
    assert FakeGaston.seen == ["Mon gratin de courgettes"]
    assert isolated.list(category=None) == []  # a draft is never a write


def test_an_answer_that_is_not_a_recipe_is_a_bad_gateway(parent_client) -> None:
    for broken in (None, "texte", _internal_draft(name=""), _internal_draft(categories=["apéro"]), _internal_draft(portions=0)):
        FakeGaston.answer = broken
        assert parent_client.post("/api/gaston/recipe-book/drafts", json={"text": "gratin"}).status_code == 502


def test_gaston_unable_to_read_the_recipe_is_a_422_and_an_outage_a_503(parent_client) -> None:
    FakeGaston.error = RecipeOutputError("unreadable")
    unreadable = parent_client.post("/api/gaston/recipe-book/drafts", json={"text": "gratin"})
    assert unreadable.status_code == 422
    assert unreadable.json()["detail"] == "recipe could not be read"

    for outage in (URLError("down"), TimeoutError(), RuntimeError("not configured"), HTTPError("http://internal", 500, "boom", {}, BytesIO(b""))):
        FakeGaston.error = outage
        assert parent_client.post("/api/gaston/recipe-book/drafts", json={"text": "gratin"}).status_code == 503


def test_the_request_is_bounded_and_strict(parent_client) -> None:
    for body in ({"text": ""}, {"text": "   "}, {"text": "x" * 4001}, {"text": "ok", "extra": 1}, {}):
        assert parent_client.post("/api/gaston/recipe-book/drafts", json=body).status_code == 422
    assert FakeGaston.seen == []


def test_every_draft_leaves_one_content_free_trace_with_its_outcome_and_duration(parent_client, caplog) -> None:
    import logging

    secret = "ma recette secrète de gratin"
    with caplog.at_level(logging.INFO, logger="gaston"):
        parent_client.post("/api/gaston/recipe-book/drafts", json={"text": secret})
        FakeGaston.error = RecipeOutputError("unreadable")
        parent_client.post("/api/gaston/recipe-book/drafts", json={"text": secret})
        FakeGaston.error = TimeoutError()
        parent_client.post("/api/gaston/recipe-book/drafts", json={"text": secret})
        FakeGaston.error, FakeGaston.answer = None, "pas une recette"
        parent_client.post("/api/gaston/recipe-book/drafts", json={"text": secret})

    lines = [r.getMessage() for r in caplog.records if "event=recipe_draft" in r.getMessage()]
    assert [line.split("outcome=")[1].split()[0] for line in lines] == ["ok", "unreadable", "unavailable:TimeoutError", "invalid"]
    assert all("duration_ms=" in line for line in lines)
    assert "ingredients=1" in lines[0]
    assert secret not in caplog.text and "Gratin de courgettes" not in caplog.text
