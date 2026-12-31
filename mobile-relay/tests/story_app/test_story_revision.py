"""Changing a whole part of a story at once (SPEC-ecriture-hermes §3.12)."""
import json

import pytest
from story import revision
from story.gateway import AgentUnreachable
from story.service import Busy, Invalid, StoryService
from story.store import StoryStore


class Agent:
    """Answers each revision call from `rules`: what to do with the items it is shown."""

    def __init__(self):
        self.scenes, self.sheets, self.entries = {}, {}, {}
        self.asked, self.fail_after = [], None

    def __call__(self, request):
        if self.fail_after is not None and len(self.asked) >= self.fail_after:
            raise AgentUnreachable("URLError")
        told = json.loads("\n".join(part["text"] for part in request["input"][0]["content"]))
        self.asked.append(told)
        shown = told["a_revoir"]
        return json.dumps({
            "summary": "L'enfant sort de l'histoire.",
            "scenes": [{"scene": s["title"], **self.scenes[s["title"]]} for s in shown["scenes"] if s["title"] in self.scenes],
            "sheets": [{"kind": s["kind"], "name": s["name"], **self.sheets[s["name"]]}
                       for s in shown["fiches"] if s["name"] in self.sheets],
            "entries": [{"n": e["n"], **self.entries[e["content"]]} for e in shown["carnet"] if e["content"] in self.entries]})


@pytest.fixture
def agent():
    return Agent()


@pytest.fixture
def service(tmp_path, agent):
    return StoryService(StoryStore(str(tmp_path / "s.db")), agent, start=lambda job: job())


def scene(title, who, to=(), **more):
    return {"title": title, "place": "Le phare", "who": who, "wants": "Partir", "changes": "La porte s'ouvre",
            "choices": [{"label": label, "to": target} for label, target in to], **more}


@pytest.fixture
def story(service):
    story = service.file_drop(service.drop("un phare et un enfant", "text", None)["id"], None)["story_id"]
    service.update_story(story, {"format": "game"})
    service.save_scene(story, None, scene("La lampe", ["Alice", "L'enfant"], [("Descendre", "La cave")], mood="Alice porte le petit."))
    service.save_scene(story, None, scene("La cave", ["L'enfant"], [("Remonter", "Le toit")]))
    service.save_scene(story, None, scene("Le toit", ["Alice"]))
    service.save_sheet(story, None, {"kind": "character", "title": "L'enfant", "boxes": {"body": "Six ans"}})
    service.save_entry(story, None, {"kind": "character", "title": "Enfant", "content": "Un enfant attend en bas."})
    return story


def book(service, story):
    return service.notebook(story)


def titles(service, story):
    return [s["title"] for s in book(service, story)["scenes"]]


def without_the_child(agent):
    agent.scenes = {"La lampe": {"action": "change", "fields": {"who": ["Alice"], "mood": "Alice est seule."}},
                    "La cave": {"action": "remove"}}
    agent.sheets = {"L'enfant": {"action": "remove"}}
    agent.entries = {"Un enfant attend en bas.": {"action": "remove"}}


def prepared(service, story, text="Retire l'enfant."):
    service.revise(story, text, None)
    return book(service, story)["revision"]


def test_nothing_changes_before_the_person_applies(service, story, agent):
    without_the_child(agent)
    found = prepared(service, story)
    assert (found["status"], found["request"], found["summary"]) == ("ready", "Retire l'enfant.", "L'enfant sort de l'histoire.")
    assert [(c["title"], c["remove"]) for c in found["changes"]] == [
        ("Scène « La lampe »", False), ("Scène « La cave »", True), ("Fiche « L'enfant »", True), ("Carnet · Enfant", True)]
    assert {"label": "Personnages", "before": "Alice, L'enfant", "after": "Alice"} in found["changes"][0]["fields"]
    assert titles(service, story) == ["La lampe", "La cave", "Le toit"]


def test_applying_changes_the_whole_part_and_one_undo_puts_it_back(service, story, agent):
    without_the_child(agent)
    found = prepared(service, story)
    before = book(service, story)
    done = service.apply_revision(story, found["id"], [c["id"] for c in found["changes"]])
    after = book(service, story)
    assert titles(service, story) == ["La lampe", "Le toit"]
    assert (after["scenes"][0]["who"], after["scenes"][0]["mood"]) == (["Alice"], "Alice est seule.")
    assert after["sheets"] == [] and [e["content"] for e in after["entries"]] == ["Retire l'enfant."]
    assert after["revision"] is None and done["skipped"] == 0
    service.undo(story, done["change_group"])
    undone = book(service, story)
    for part in ("scenes", "sheets", "entries"):
        assert undone[part] == before[part], part


def test_a_path_to_a_removed_scene_goes_on_to_where_it_led(service, story, agent):
    without_the_child(agent)
    found = prepared(service, story)
    service.apply_revision(story, found["id"], [c["id"] for c in found["changes"]])
    assert book(service, story)["scenes"][0]["choices"] == [{"label": "Descendre", "to": "Le toit"}]


def test_only_what_the_person_kept_ticked_is_applied(service, story, agent):
    without_the_child(agent)
    found = prepared(service, story)
    service.apply_revision(story, found["id"], [found["changes"][0]["id"]])
    assert titles(service, story) == ["La lampe", "La cave", "Le toit"] and len(book(service, story)["sheets"]) == 1


def test_nothing_ticked_drops_the_revision(service, story, agent):
    without_the_child(agent)
    found = prepared(service, story)
    assert service.apply_revision(story, found["id"], [])["change_group"] is None
    assert book(service, story)["revision"] is None and len(book(service, story)["entries"]) == 1
    with pytest.raises(Invalid):
        service.apply_revision(story, found["id"], [])


def test_what_the_person_edited_since_is_left_alone(service, story, agent):
    without_the_child(agent)
    found = prepared(service, story)
    service.save_scene(story, book(service, story)["scenes"][0]["id"], {"mood": "Retouché à la main."})
    done = service.apply_revision(story, found["id"], [c["id"] for c in found["changes"]])
    assert done["skipped"] == 1 and book(service, story)["scenes"][0]["mood"] == "Retouché à la main."
    assert "La cave" not in titles(service, story)


def test_a_renamed_scene_keeps_its_paths_and_a_sheet_changes_its_name(service, story, agent):
    agent.scenes = {"La cave": {"action": "change", "fields": {"title": "La réserve", "who": ["Le frère"]}}}
    agent.sheets = {"L'enfant": {"action": "change", "title": "Le frère", "boxes": {"body": "Trente ans"}}}
    found = prepared(service, story, "L'enfant devient un frère adulte.")
    service.apply_revision(story, found["id"], [c["id"] for c in found["changes"]])
    after = book(service, story)
    assert titles(service, story) == ["La lampe", "La réserve", "Le toit"]
    assert after["scenes"][0]["choices"][0]["to"] == "La réserve"
    assert (after["sheets"][0]["title"], after["sheets"][0]["boxes"]) == ("Le frère", {"body": "Trente ans"})


def test_the_whole_story_is_read_in_bounded_batches(service, story, agent, monkeypatch):
    monkeypatch.setattr(revision, "BATCH_ITEMS", 2)
    without_the_child(agent)
    found = prepared(service, story)
    shown = [s["title"] for told in agent.asked for s in told["a_revoir"]["scenes"]]
    assert sorted(shown) == ["La cave", "La lampe", "Le toit"] and len(agent.asked) == 3
    assert all([s["title"] for s in told["histoire"]] == ["La lampe", "La cave", "Le toit"] for told in agent.asked)
    assert agent.asked[-1]["deja_decide"] and len(found["changes"]) == 4
    assert (found["done"], found["total"]) == (5, 5)


def test_a_failed_revision_goes_on_from_where_it_stopped(service, story, agent, monkeypatch):
    monkeypatch.setattr(revision, "BATCH_ITEMS", 2)
    without_the_child(agent)
    agent.fail_after = 1
    failed = prepared(service, story)
    assert (failed["status"], failed["error_code"], failed["done"]) == ("failed", "AGENT_UNREACHABLE", 2)
    agent.fail_after = None
    service.retry_revision(story, failed["id"])
    assert book(service, story)["revision"]["status"] == "ready" and len(agent.asked) == 3


def test_one_revision_at_a_time_and_the_same_send_twice_is_one(service, story, agent):
    without_the_child(agent)
    first = service.revise(story, "Retire l'enfant.", "c1")
    assert service.revise(story, "Retire l'enfant.", "c1")["id"] == first["id"]
    with pytest.raises(Busy):
        service.revise(story, "Retire Alice.", "c2")
    with pytest.raises(Invalid):
        service.revise(story, "  ", None)


def test_a_revision_cut_off_by_a_restart_can_be_sent_again(service, story, agent, tmp_path):
    waiting = StoryService(service.store, agent, start=lambda job: None)
    waiting.revise(story, "Retire l'enfant.", None)
    waiting.recover()
    assert book(service, story)["revision"]["error_code"] == "AGENT_INTERRUPTED"


def test_a_sheet_that_changed_family_can_be_removed(service, story, agent):
    sheet = book(service, story)["sheets"][0]["id"]
    service.save_sheet(story, sheet, {"kind": "boss"})  # "body" stays, hidden: a boss has no such box
    agent.sheets = {"L'enfant": {"action": "remove"}}
    found = prepared(service, story)
    assert found["status"] == "ready"
    assert [f["label"] for f in found["changes"][0]["fields"]] == ["Apparence"]
