"""A long story: the thread of every scene, the descriptions of those that matter now (SPEC-ecriture-hermes §3.10)."""
import json

import pytest
from story import contract
from story.details import DETAILS
from story.service import StoryService
from story.store import StoryStore

LONG = {name: f"{name} " + "x" * 90 for name in DETAILS}  # about 700 characters a scene


@pytest.fixture
def answers():
    return []


@pytest.fixture
def service(tmp_path, answers):
    def ask(request):
        return json.dumps({"reply": "Oui.", "question": "Et ?", "notes": [], "proposals": [], **(answers.pop(0) if answers else {})})
    return StoryService(StoryStore(str(tmp_path / "s.db")), ask, start=lambda job: job())


def game(service, count, **changed):
    """Scene n leads to n+1; `changed`: S3={...} changes the third one."""
    story = service.file_drop(service.drop("un train", "text", None)["id"], None)["story_id"]
    service.update_story(story, {"format": "game"})
    for n in range(count):
        service.save_scene(story, None, {
            "title": f"S{n}", "summary": f"Il se passe {n}", "place": f"Lieu {n}", "who": [f"P{n}"], "wants": "w", "changes": "c",
            "choices": [{"label": "Suite", "to": f"S{n + 1}"}] if n + 1 < count else [], **LONG, **changed.get(f"S{n}", {})})
    return story


def sent(service, story, message):
    request = contract.build_request(service.store, story, message)
    return json.loads("\n".join(part["text"] for part in request["input"][0]["content"]))["carnet"]["scenes"]


def shown(scenes):
    return [scene["title"] for scene in scenes if "mood" in scene]


EMPTY = dict.fromkeys(DETAILS, "")


def test_a_short_story_is_sent_whole(service):
    scenes = sent(service, game(service, 5), "suite")
    assert len(shown(scenes)) == 5 and not any("description_non_montree" in scene for scene in scenes)


def test_the_thread_of_every_scene_is_always_there(service):
    scenes = sent(service, game(service, 40), "suite")
    assert [scene["summary"] for scene in scenes] == [f"Il se passe {n}" for n in range(40)]
    assert all(scene["choices"] or scene["title"] == "S39" for scene in scenes)
    hidden = [scene for scene in scenes if "mood" not in scene]
    assert 20 < len(hidden) < 40 and all(scene["description_non_montree"] is True for scene in hidden)
    assert sum(len(scene.get(name, "")) for scene in scenes for name in DETAILS) <= contract.DESCRIPTIONS_TOLD


def test_the_scene_to_describe_comes_with_its_neighbours_its_place_and_its_people(service):
    story = game(service, 40, S20=EMPTY, S2={"place": "Lieu 20"}, S37={"who": ["P20"]})
    scenes = sent(service, story, "une lampe")
    assert {"S19", "S21", "S2", "S37"} <= set(shown(scenes))
    assert "description_non_montree" not in scenes[20]  # nothing is hidden there: it is empty


def test_a_scene_named_by_the_person_or_by_the_last_question_is_shown(service, answers):
    story = game(service, 40, S20=EMPTY)
    assert "S5" in shown(sent(service, story, "Dans S5, plutôt la nuit"))
    answers.append({"question": "Et dans « S33 » ?"})
    service.say(story, "", None)
    assert "S33" in shown(sent(service, story, "la nuit"))


def test_a_scene_spoken_of_without_its_title_is_shown(service):
    """People say « the lighthouse », not the title of the scene: a first version could not answer them."""
    story = game(service, 40, S20=EMPTY, S5={"place": "Vieux phare"}, S8={"who": ["Garde-côte"]}, S11={"props": "Une boussole cassée."},
                 S14={"summary": "Les marées montent"})
    assert "S5" in shown(sent(service, story, "Il y a quoi dans les phares ?"))
    assert "S8" in shown(sent(service, story, "le garde-côte porte quoi"))
    assert "S11" in shown(sent(service, story, "où est passée l’boussole"))
    assert "S14" in shown(sent(service, story, "a la maree, que voit-on ?"))


def test_what_is_spoken_of_is_shown_even_without_room_left(service):
    story = game(service, 40, S20=EMPTY, **{f"S{n}": {"mood": "y" * 3_000, "place": "Phare"} for n in (3, 6, 9, 12)})
    assert {"S3", "S6", "S9", "S12"} <= set(shown(sent(service, story, "le phare")))


def test_words_found_everywhere_choose_nothing(service):
    story = game(service, 40, S20=EMPTY)
    assert shown(sent(service, story, "il se passe quoi")) == shown(sent(service, story, ""))


def test_a_scene_named_is_shown_whatever_its_length(service):
    story = game(service, 3, S1={"mood": "y" * 12_000})
    assert "S1" in shown(sent(service, story, "S1 est trop sombre"))


def test_a_box_the_agent_did_not_see_is_not_written_over(service, answers):
    """It becomes a proposal: the person sees what was there before."""
    story = game(service, 40, S20=EMPTY)
    box = {"field": "mood", "content": "La nuit.", "quote": "la nuit"}
    assert "S5" not in shown(sent(service, story, "la nuit"))
    answers.append({"details": [{**box, "scene": "S5"}, {**box, "scene": "S20"}]})
    service.say(story, "la nuit", None)
    book = service.notebook(story)
    assert book["scenes"][5]["mood"] == LONG["mood"] and book["scenes"][20]["mood"] == "La nuit."
    assert [(p["before"]["title"], p["scene"]["mood"]) for p in book["proposals"]] == [("S5", "La nuit.")]


def test_the_agent_knows_what_a_hidden_description_means():
    assert "description_non_montree" in contract.INSTRUCTIONS
