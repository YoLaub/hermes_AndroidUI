"""Gaston draws each dish; only plain shapes ever reach a phone (SPEC-gaston-hermes §7)."""
import pytest
from gaston.domain.dish_drawing import DrawingRejected, clean_drawing, drawing_id
from gaston.domain.recipe_book import RecipeBookEntry
from gaston.services.dish_drawings import draw_next_dish
from gaston.services.lazy import database_path
from gaston.services.recipe_book import SQLiteRecipeBookStore
from test_menu_book_swaps import _entry_payload

G = "/api/gaston"
SHAPES = '<g transform="translate(50 50)"><circle cx="0" cy="0" r="40" fill="#E9C46A"/><path d="M0 0L10 10Z" stroke="#fff" stroke-width="2"/></g>'


def _svg(body: str = SHAPES, root: str = 'viewBox="0 0 100 100"') -> str:
    return f'<svg xmlns="http://www.w3.org/2000/svg" {root}>{body}</svg>'


def test_plain_shapes_are_kept_and_the_text_around_dropped() -> None:
    assert clean_drawing(f"Voici :\n```svg\n{_svg()}\n```") == _svg()


@pytest.mark.parametrize("bad", [
    "", "pas de dessin", _svg(""), _svg("<script>alert(1)</script>"), _svg('<image href="https://x.y/z.png"/>'),
    _svg('<use href="#a"/>'), _svg('<circle r="4" onclick="x()"/>'), _svg('<circle r="4" style="fill:url(https://x.y)"/>'),
    _svg('<circle r="4" fill="url(#a)"/>'), _svg("<text>Marie</text>"), _svg("<g>texte</g>"), _svg('<circle r="1e9"/>'),
    _svg('<foreignObject><div/></foreignObject>'), _svg('<circle r="4"/>', 'viewBox="0 0 5 5"'),
    _svg('<circle r="4"/>' * 151), _svg("<g>" * 9 + '<circle r="4"/>' + "</g>" * 9), _svg('<path d="' + "M0 0" * 2000 + '"/>'),
    '<!DOCTYPE svg [<!ENTITY a "b">]>' + _svg("&a;"), _svg('<!ENTITY a "b"><circle r="4"/>'),
    _svg('<x:circle xmlns:x="http://evil" r="4"/>')])
def test_anything_else_is_refused(bad) -> None:
    with pytest.raises(DrawingRejected):
        clean_drawing(bad)


class _Gaston:
    def __init__(self, *answers) -> None:
        self.answers, self.asked = list(answers), []

    def draw_dish(self, name: str, ingredients: list[str]) -> str:
        self.asked.append((name, ingredients))
        answer = self.answers.pop(0)
        if isinstance(answer, Exception):
            raise answer
        return answer


@pytest.fixture
def book() -> SQLiteRecipeBookStore:
    store = SQLiteRecipeBookStore(database_path())
    store.save(RecipeBookEntry.model_validate(_entry_payload()))
    return store


def test_a_recipe_gets_its_drawing_once_and_the_phones_are_told(parent_client, book) -> None:
    entry = parent_client.get(f"{G}/recipe-book").json()[0]
    assert entry["drawing_id"] is None
    before = parent_client.get(f"{G}/family-state").json()["revision"]
    gaston = _Gaston(_svg())

    assert draw_next_dish(gaston) is True and draw_next_dish(gaston) is False

    assert gaston.asked[0][0] == entry["name"] and gaston.asked[0][1]
    ready = parent_client.get(f"{G}/recipe-book/{entry['recipe_id']}").json()["drawing_id"]
    assert ready == drawing_id(entry["name"].upper() + " ")
    assert parent_client.get(f"{G}/dish-drawings/{ready}").json() == {"svg": _svg()}
    assert parent_client.get(f"{G}/family-state").json()["revision"] > before
    assert parent_client.get(f"{G}/dish-drawings/unknown").status_code == 404


def test_a_bad_drawing_is_retried_later_then_given_up(book) -> None:
    from datetime import UTC, datetime, timedelta

    gaston = _Gaston(*["non"] * 5)
    now = datetime.now(UTC)
    assert draw_next_dish(gaston, now=now) is True
    assert draw_next_dish(gaston, now=now) is False, "not at once"
    for day in range(1, 5):
        draw_next_dish(gaston, now=now + timedelta(days=day))
    assert len(gaston.asked) == 3


def test_an_unreachable_gaston_does_not_use_up_the_tries(book) -> None:
    from datetime import UTC, datetime, timedelta

    gaston = _Gaston(*[TimeoutError()] * 4, _svg())
    now = datetime.now(UTC)
    for day in range(5):
        draw_next_dish(gaston, now=now + timedelta(days=day))
    assert len(gaston.asked) == 5
    assert draw_next_dish(gaston, now=now + timedelta(days=9)) is False


def test_the_menu_shows_the_drawing(parent_client, monkeypatch) -> None:
    from gaston.services.proposals import proposal_store
    from test_meal_regeneration import _freeze_at_week_start, _weekly_plan

    _freeze_at_week_start(monkeypatch)
    proposal_store.save(_weekly_plan())
    assert draw_next_dish(_Gaston()) is False, "a plan nobody confirmed is not drawn"
    proposal_store.confirm_by("week-plan", confirmed_by="test-parent")

    draw_next_dish(_Gaston(_svg()))

    drawn = [m for m in parent_client.get(f"{G}/today").json()["week_meals"] if m["drawing_id"]]
    assert [m["date"] for m in drawn] == ["2026-08-31"]
