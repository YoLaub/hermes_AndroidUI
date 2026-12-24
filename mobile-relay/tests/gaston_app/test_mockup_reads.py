"""What the screens read: understood criteria, past weeks, plan in progress, notes of the day, Gaston's own suggestion."""
import json
from datetime import UTC, datetime, timedelta

import pytest
from gaston.api import conversations as conversations_api
from gaston.domain.day_notes import alerts, thaw_tasks
from gaston.domain.recipe_book import RecipeBookEntry
from gaston.reasoning.conversation_models import conversation_response_adapter
from gaston.services.proposals import proposal_store
from gaston.services.stock_suggestions import suggest_low_stock
from gaston.services.weekly_planning_jobs import weekly_planning_job_store
from test_meal_regeneration import _freeze_at_week_start, _weekly_plan
from test_menu_book_swaps import _entry_payload

G = "/api/gaston"


@pytest.mark.parametrize(("raw", "kept"), [
    (["Dîner", " Vendredi 25 ", "", 4, "x" * 41], ["Dîner", "Vendredi 25"]),
    ("Dîner", []), (None, []), ([str(i) for i in range(9)], [str(i) for i in range(6)])])
def test_understood_criteria_are_bounded_and_never_fail_the_answer(raw, kept) -> None:
    answer = conversation_response_adapter.validate_json(json.dumps(
        {"kind": "answer", "message": "ok", "suggested_domains": [], "understood": raw}))

    assert answer.understood == kept


def test_the_reply_carries_what_gaston_understood(parent_client, monkeypatch) -> None:
    monkeypatch.setattr(conversations_api.GastonReasoningClient, "respond_to_conversation", lambda *_a, **_k: {
        "kind": "answer", "message": "ok", "suggested_domains": [], "understood": ["Sans four"]})

    reply = parent_client.post(f"{G}/conversations/c/messages", json={"message": "sans four"}).json()

    assert reply["understood"] == ["Sans four"]


def test_a_past_week_stays_readable(parent_client, monkeypatch) -> None:
    proposal_store.save(_weekly_plan())
    proposal_store.confirm_by("week-plan", confirmed_by="test-parent")  # that week is long gone

    assert parent_client.get(f"{G}/today").json()["week_meals"] == []
    week = parent_client.get(f"{G}/menu/weeks/2026-08-31").json()

    assert len(week) == 14 and {m["date"] for m in week} == {"2026-08-31", *(f"2026-09-0{d}" for d in range(1, 7))}
    assert parent_client.get(f"{G}/menu/weeks/2026-09-07").json() == []
    assert parent_client.get(f"{G}/menu/weeks/2026-09-01").status_code == 422, "a week starts on a Monday"


def test_both_parents_see_the_plan_in_progress(parent_client) -> None:
    assert parent_client.get(f"{G}/weekly-planning-jobs/active").json() is None
    job = weekly_planning_job_store.enqueue(parent_id="the-other-parent")

    assert parent_client.get(f"{G}/weekly-planning-jobs/active").json()["job_id"] == job.job_id

    weekly_planning_job_store.claim_next()
    weekly_planning_job_store.fail(job.job_id)
    assert parent_client.get(f"{G}/weekly-planning-jobs/active").json() is None


STOCK = [
    {"label": "poulet fermier", "location": "congélateur", "status": "confirmed"},
    {"label": "haricots verts", "location": "congélateur", "status": "out"},
    {"label": "crème", "location": "frigo", "status": "use_soon"},
]


def test_frozen_ingredients_of_tomorrow_are_announced_today() -> None:
    assert thaw_tasks(["Poulet", "haricots verts", "crème"], STOCK) == ["Sortir du congélateur pour demain : poulet fermier"]
    assert thaw_tasks(["riz"], STOCK) == []
    assert alerts(STOCK) == ["À utiliser bientôt : crème"]


def test_today_shows_the_notes(parent_client, monkeypatch) -> None:
    _freeze_at_week_start(monkeypatch)
    plan = _weekly_plan()
    recipe = RecipeBookEntry.model_validate(_entry_payload()).to_recipe_dict()  # its ingredients include poulet
    proposal_store.save(plan)
    proposal_store.confirm_by("week-plan", confirmed_by="test-parent")
    proposal_store.save(plan.model_copy(update={"proposal_id": "one", "details": {
        "recipe": recipe, "menu_slot": {"date": "2026-09-01", "meal_type": "dîner", "timezone": "Europe/Paris"}}}))
    proposal_store.confirm_by("one", confirmed_by="test-parent")
    parent_client.post(f"{G}/inventory", json={"label": "poulet", "location": "congélateur", "status": "confirmed"})
    parent_client.post(f"{G}/inventory", json={"label": "crème", "location": "frigo", "status": "use_soon"})

    today = parent_client.get(f"{G}/today").json()

    assert today["tasks"] == ["Sortir du congélateur pour demain : poulet"]
    assert today["alerts"] == ["À utiliser bientôt : crème"]


def _later() -> datetime:
    return datetime.now(UTC) + timedelta(minutes=11)


def _low(client, *labels: str) -> None:
    for label in labels:
        assert client.post(f"{G}/inventory", json={"label": label, "location": "frigo", "status": "low"}).status_code == 201


def test_gaston_proposes_what_runs_low_once(parent_client) -> None:
    _low(parent_client, "lait", "beurre", "oeufs")
    parent_client.post(f"{G}/shopping-lists/active/items", json={"label": "Oeufs"})

    assert suggest_low_stock() is False, "a parent may still be going through the shelves"
    assert suggest_low_stock(now=_later()) is True
    (proposal,) = parent_client.get(f"{G}/proposals").json()
    assert proposal["effect"] == "Ajouter 2 articles aux courses"
    assert sorted(i["label"] for i in proposal["details"]["items"]) == ["beurre", "lait"]

    parent_client.post(f"{G}/proposals/{proposal['proposal_id']}/reject")
    assert suggest_low_stock(now=_later()) is False, "a refusal is not asked again"

    _low(parent_client, "lait")  # stated again later: a new fact
    assert suggest_low_stock(now=_later()) is True


def test_confirming_the_suggestion_skips_what_was_listed_meanwhile(parent_client) -> None:
    _low(parent_client, "lait", "beurre")
    suggest_low_stock(now=_later())
    parent_client.post(f"{G}/shopping-lists/active/items", json={"label": "Lait"})
    (proposal,) = parent_client.get(f"{G}/proposals").json()

    assert parent_client.post(f"{G}/proposals/{proposal['proposal_id']}/confirm").status_code == 200
    assert [i["label"] for i in parent_client.get(f"{G}/shopping-lists/active").json()["items"]] == ["Lait", "beurre"]


def test_a_new_proposal_moves_the_revision_the_other_phone_watches(parent_client) -> None:
    def revision() -> int:
        return parent_client.get(f"{G}/family-state").json()["domains"]["proposals"]["revision"]

    before = revision()
    _low(parent_client, "lait")
    suggest_low_stock(now=_later())
    assert revision() == before + 1


def test_deleting_a_recipe_can_be_undone_with_its_categories(parent_client) -> None:
    created = parent_client.post(f"{G}/recipe-book", json=_entry_payload()).json()
    deleted = parent_client.delete(f"{G}/recipe-book/{created['recipe_id']}")

    assert deleted.status_code == 200 and parent_client.get(f"{G}/recipe-book").json() == []
    assert parent_client.post(f"{G}/undo/{deleted.json()['change_id']}").status_code == 200
    category = created["categories"][0]
    assert parent_client.get(f"{G}/recipe-book", params={"category": category}).json() == [created]
