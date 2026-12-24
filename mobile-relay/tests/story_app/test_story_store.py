"""stories.db (SPEC-ecriture-hermes §4.1, §5.1): one closed notebook per story, every change can be undone."""
import sqlite3
from datetime import datetime, timedelta, timezone

import pytest
from story.store import NotFound, StoryStore, UndoRefused


class Clock:
    def __init__(self):
        self.now = datetime(2026, 12, 24, 18, 0, tzinfo=timezone.utc)

    def __call__(self):
        self.now += timedelta(seconds=1)
        return self.now


@pytest.fixture
def clock():
    return Clock()


@pytest.fixture
def store(tmp_path, clock):
    return StoryStore(str(tmp_path / "stories.db"), clock=clock)


def new_story(store, title="Le répondeur"):
    return store.insert("story", {"title": title})["id"]


def test_a_drop_is_kept_exactly_as_given(store):
    text = "  euh… une voleuse,\nqui rend les objets  "
    drop = store.insert("idea_drop", {"raw_text": text, "source": "voice"})
    assert store.get("idea_drop", drop["id"])["raw_text"] == text
    assert drop["story_id"] is None


def test_a_story_starts_in_reserve_without_a_format(store):
    story = store.get("story", new_story(store))
    assert (story["state"], story["format"], story["core_ready"]) == ("reserve", None, 0)


@pytest.mark.parametrize("entity,values", [
    ("entry", {"kind": "core", "content": "x", "origin": "person"}),
    ("plan_node", {"title": "x"}),
    ("proposal", {"kind": "rule", "content": "x"}),
])
def test_nothing_of_a_notebook_exists_outside_a_story(store, entity, values):
    with pytest.raises(sqlite3.IntegrityError):
        store.insert(entity, values)
    with pytest.raises(sqlite3.IntegrityError):
        store.insert(entity, {**values, "story_id": "unknown"})


def test_rows_never_mix_two_stories(store):
    one, two = new_story(store), new_story(store, "Train de nuit")
    store.insert("entry", {"story_id": one, "kind": "character", "content": "Alice écoute", "origin": "person"})
    store.insert("entry", {"story_id": two, "kind": "character", "content": "Alice contrôle", "origin": "person"})
    assert [e["content"] for e in store.rows("entry", story_id=one)] == ["Alice écoute"]


def test_undo_restores_what_was_there(store):
    story = new_story(store)
    with store.change(story) as change:
        change.update("story", story, {"title": "Dimanche"})
        change.insert("entry", {"story_id": story, "kind": "rule", "content": "Le dimanche", "origin": "person"})
    store.undo(change.group)
    assert store.get("story", story)["title"] == "Le répondeur"
    assert store.rows("entry", story_id=story) == []


def test_undo_refuses_when_the_content_changed_since(store):
    story = new_story(store)
    with store.change(story) as first:
        first.update("story", story, {"title": "A"})
    with store.change(story) as second:
        second.update("story", story, {"title": "B"})
    with pytest.raises(UndoRefused):
        store.undo(first.group)
    assert store.get("story", story)["title"] == "B"
    store.undo(second.group)
    store.undo(first.group)
    assert store.get("story", story)["title"] == "Le répondeur"


def test_undo_works_once_and_only_for_a_known_change(store):
    story = new_story(store)
    with store.change(story) as change:
        change.update("story", story, {"title": "A"})
    store.undo(change.group)
    for group in (change.group, "unknown"):
        with pytest.raises(UndoRefused):
            store.undo(group)


def test_a_change_is_all_or_nothing(store):
    story = new_story(store)
    with pytest.raises(NotFound):
        with store.change(story) as change:
            change.update("story", story, {"title": "A"})
            change.update("entry", "unknown", {"content": "x"})
    assert store.get("story", story)["title"] == "Le répondeur"


def test_deleting_a_story_leaves_nothing_of_it_in_the_file(store, tmp_path):
    story, other = new_story(store), new_story(store, "Autre")
    with store.change(story) as change:
        change.insert("entry", {"story_id": story, "kind": "rule", "content": "SECRET-ENTRY", "origin": "person"})
        change.insert("plan_node", {"story_id": story, "title": "SECRET-SCENE", "position": 1.0})
        change.insert("proposal", {"story_id": story, "kind": "rule", "content": "SECRET-PROPOSAL"})
    store.insert("turn", {"story_id": story, "author": "person", "text": "SECRET-TURN", "status": "answered"})
    drop = store.insert("idea_drop", {"raw_text": "SECRET-DROP", "source": "text"})["id"]
    with store.change(story) as filed:
        filed.update("idea_drop", drop, {"story_id": story})
    store.delete_story(story)
    assert [s["id"] for s in store.rows("story")] == [other]
    assert store.rows("idea_drop") == []
    assert b"SECRET" not in b"".join(p.read_bytes() for p in tmp_path.iterdir())
    with pytest.raises(NotFound):
        store.delete_story(story)


def test_the_change_log_is_kept_ninety_days(store, clock):
    story = new_story(store)
    with store.change(story) as change:
        change.update("story", story, {"title": "A"})
    clock.now += timedelta(days=91)
    assert store.purge_change_log() == 1
    with pytest.raises(UndoRefused):
        store.undo(change.group)


def test_a_new_app_token_revokes_the_old_one(store):
    first = store.issue_app_token()
    assert store.verify_app_token(first)
    second = store.issue_app_token()
    assert not store.verify_app_token(first) and store.verify_app_token(second)
    assert not store.verify_app_token("")


def test_the_file_never_holds_the_token(store, tmp_path):
    token = store.issue_app_token()
    assert token.encode() not in b"".join(p.read_bytes() for p in tmp_path.iterdir())
