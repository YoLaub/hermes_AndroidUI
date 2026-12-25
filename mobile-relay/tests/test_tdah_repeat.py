"""Tasks that come back and tasks noted for someone else (SPEC-tdah-hermes §12.8)."""
import sqlite3
import sys
from datetime import datetime, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import tdah_views  # noqa: E402
from tdah_store import TdahStore  # noqa: E402
from tdah_tools import TdahError, TdahTools  # noqa: E402

FRIDAY = datetime(2026, 12, 25, 10, 0, tzinfo=timezone.utc)


class Clock:
    def __init__(self, now):
        self.now = now

    def __call__(self):
        return self.now


@pytest.fixture
def clock():
    return Clock(FRIDAY)


@pytest.fixture
def tools(tmp_path, clock):
    return TdahTools(TdahStore(str(tmp_path / "tdah.db"), clock=clock))


def create(tools, **kw):
    return tools.run("tdah_create_item", {"kind": "task", "title": "Aspirateur", **kw})["id"]


def refused(tools, tool, **args):
    with pytest.raises(TdahError) as caught:
        tools.run(tool, args)
    return caught.value.code


def finish(tools, item_id):
    return tools.run("tdah_update_item", {"id": item_id, "state": "done"})


def coming(tools):
    return [i for i in tools.store.rows("item") if i["state"] != "done"]


def test_a_done_repeating_task_comes_back_after_its_interval(tools):
    project = tools.run("tdah_upsert_project", {"title": "Maison propre", "kind": "real_world"})["id"]
    item = create(tools, repeat_every="1 week", project_id=project, note="Sous le lit", duration_min=20)
    receipt = finish(tools, item)
    assert receipt["id"] == item and tools.store.get("item", item)["state"] == "done"
    [again] = coming(tools)
    assert again["id"] != item and again["state"] == "open" and again["due_at"] == "2027-01-01"
    assert (again["title"], again["project_id"], again["note"], again["duration_min"], again["repeat_every"]) == \
        ("Aspirateur", project, "Sous le lit", 20, "1 week")


def test_a_late_task_counts_its_interval_from_the_day_it_is_done(tools):
    finish(tools, create(tools, repeat_every="1 month", due_at="2026-12-01"))
    assert coming(tools)[0]["due_at"] == "2027-01-25"


@pytest.mark.parametrize("due, expected", [
    ("2026-12-22", "2026-12-29"),  # done late: the next Tuesday
    ("2026-12-29", "2027-01-05"),  # done ahead: not the same Tuesday again
    ("2026-12-01", "2026-12-29"),  # several missed: one comes back, not four
    ("2026-12-22T07:30", "2026-12-29T07:30"),
])
def test_a_fixed_day_keeps_its_day(tools, due, expected):
    finish(tools, create(tools, repeat_every="1 week", repeat_fixed=True, due_at=due))
    assert [i["due_at"] for i in coming(tools)] == [expected]


@pytest.mark.parametrize("every, expected", [("1 day", "2026-12-26"), ("10 day", "2027-01-04"),
                                             ("2 week", "2027-01-08"), ("2 month", "2027-02-25")])
def test_the_intervals(tools, every, expected):
    finish(tools, create(tools, repeat_every=every))
    assert coming(tools)[0]["due_at"] == expected


def test_a_month_too_short_gives_its_last_day(tools, clock):
    clock.now = datetime(2027, 1, 31, 10, 0, tzinfo=timezone.utc)
    finish(tools, create(tools, repeat_every="1 month"))
    assert coming(tools)[0]["due_at"] == "2027-02-28"


def test_the_day_is_the_persons_not_utc(tools, clock):
    clock.now = datetime(2026, 12, 25, 23, 30, tzinfo=timezone.utc)  # already the 26th in Paris
    finish(tools, create(tools, repeat_every="1 day"))
    assert coming(tools)[0]["due_at"] == "2026-12-27"


def test_the_reminder_follows_the_task(tools):
    finish(tools, create(tools, repeat_every="1 week", repeat_fixed=True, due_at="2026-12-25",
                         remind_at="2026-12-24T20:00"))
    assert coming(tools)[0]["remind_at"] == "2026-12-31T20:00"


def test_a_reminder_without_a_date_keeps_its_time(tools):
    finish(tools, create(tools, repeat_every="1 day", remind_at="2026-12-25T20:00"))
    assert coming(tools)[0]["remind_at"] == "2026-12-26T20:00"


def test_one_undo_takes_back_the_tick_and_the_next_one(tools):
    item = create(tools, repeat_every="1 week")
    tools.run("tdah_undo", {"change_group_id": finish(tools, item)["change_group_id"]})
    assert [(i["id"], i["state"]) for i in tools.store.rows("item")] == [(item, "open")]


def test_said_done_twice_it_comes_back_once(tools):
    item = create(tools, repeat_every="1 week")
    finish(tools, item)
    finish(tools, item)
    assert len(tools.store.rows("item")) == 2


def test_abandoned_or_no_longer_repeated_it_does_not_come_back(tools):
    tools.run("tdah_update_item", {"id": create(tools, repeat_every="1 week"), "state": "abandoned",
                                   "state_reason": "Plus utile"})
    other = create(tools, repeat_every="1 week")
    tools.run("tdah_update_item", {"id": other, "repeat_every": None})
    finish(tools, other)
    assert coming(tools) == [i for i in tools.store.rows("item", state="abandoned")]


def test_an_existing_task_can_start_repeating(tools):
    item = create(tools)
    tools.run("tdah_update_item", {"id": item, "repeat_every": "1 week"})
    finish(tools, item)
    assert len(coming(tools)) == 1


@pytest.mark.parametrize("args", [
    {"repeat_every": "week"}, {"repeat_every": "0 day"}, {"repeat_every": "1 year"}, {"repeat_every": "100 day"},
    {"repeat_every": "1 week", "kind": "idea"},
    {"repeat_every": "1 week", "repeat_fixed": True},  # which day?
    {"repeat_fixed": True, "due_at": "2026-12-29"},
])
def test_a_repetition_that_makes_no_sense_is_refused(tools, args):
    assert refused(tools, "tdah_create_item", **{"kind": "task", "title": "x", **args}) == "INVALID_ARGUMENTS"
    assert tools.store.rows("item") == []


def test_a_thought_cannot_start_repeating(tools):
    item = create(tools, kind="thought")
    assert refused(tools, "tdah_update_item", id=item, repeat_every="1 week") == "INVALID_ARGUMENTS"


def test_a_repeating_task_is_a_near_deadline_only_from_its_day(tools, clock):
    create(tools, title="Aspirateur", repeat_every="1 week", due_at="2026-12-26")
    create(tools, title="Impôts", due_at="2026-12-30")
    assert [i["title"] for i in tdah_views.home(tools.store)["deadlines"]] == ["Impôts"]
    clock.now = datetime(2026, 12, 26, 10, 0, tzinfo=timezone.utc)
    assert [i["title"] for i in tdah_views.home(tools.store)["deadlines"]] == ["Aspirateur", "Impôts"]


def test_a_file_from_an_earlier_version_gets_the_columns(tmp_path):
    path = str(tmp_path / "old.db")
    item = create(TdahTools(TdahStore(path)))
    with sqlite3.connect(path) as old:
        old.execute("ALTER TABLE item DROP COLUMN repeat_every")
        old.execute("ALTER TABLE item DROP COLUMN repeat_fixed")
    row = TdahStore(path).get("item", item)
    assert (row["repeat_every"], row["repeat_fixed"]) == (None, 0)


# ── Noted for someone else ───────────────────────────────────────────────────

def test_a_drop_files_a_task_noted_for_someone_as_theirs(tools):
    tools.run("tdah_add_capture_with_items", {"source": "text", "raw_text": "Mh : draps\nbuns", "items": [
        {"kind": "task", "title": "Changer les draps", "delegated_to": "Mh"}, {"kind": "task", "title": "Buns"}]})
    assert {(i["title"], i["state"], i["delegated_to"]) for i in tools.store.rows("item")} == \
        {("Changer les draps", "delegated", "Mh"), ("Buns", "open", None)}


def test_a_task_someone_else_repeats_comes_back_as_theirs(tools):
    finish(tools, create(tools, repeat_every="1 week", delegated_to="Mh"))
    assert [(i["state"], i["delegated_to"]) for i in coming(tools)] == [("delegated", "Mh")]


def test_only_a_task_with_a_real_name_is_delegated(tools):
    assert refused(tools, "tdah_create_item", kind="task", title="x", delegated_to="  ") == "INVALID_ARGUMENTS"
    assert refused(tools, "tdah_create_item", kind="idea", title="x", delegated_to="Mh") == "INVALID_ARGUMENTS"


def test_the_next_action_is_never_someone_elses(tools):
    item = create(tools, delegated_to="Mh")
    assert refused(tools, "tdah_set_next_action", item_id=item, reason="C'est le jour.") == "INVALID_ARGUMENTS"
