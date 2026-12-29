"""How far a story is, and what is left before its plan is complete (SPEC-ecriture-hermes §3.9)."""
import json
import sqlite3

import pytest
from story import contract
from story.progress import progress_of
from story.service import Invalid, StoryService
from story.store import NotFound, StoryStore

FULL = {"place": "Quai", "who": ["Alice"], "wants": "Partir", "changes": "Un siège vide"}


def scene(title, *to, **fields):
    return {"id": title, "title": title, **FULL, "choices": [{"label": f"vers {t}", "to": t} for t in to], **fields}


def of(format=None, scenes=(), target=None, core_ready=1, entries=()):
    return progress_of({"format": format, "core_ready": core_ready, "target": target}, list(entries), list(scenes))


def kinds(progress):
    return [item["kind"] for item in progress["left"]]


def test_the_core_is_counted_in_four_points():
    entries = [{"kind": "core", "title": "Envie"}, {"kind": "core", "title": "fin"}, {"kind": "core", "title": "fin"},
               {"kind": "character", "title": "obstacle"}]
    found = of(core_ready=0, entries=entries)
    assert (found["stage"], found["line"], found["complete"]) == ("core", "Le cœur · 2 points sur 4", False)
    assert [(p["name"], p["known"]) for p in found["core"]] == [("envie", True), ("obstacle", False), ("bascule", False), ("fin", True)]
    assert kinds(found) == ["core", "core"]


def test_then_only_the_form_is_left():
    found = of()
    assert (found["stage"], found["line"], kinds(found)) == ("format", "La forme · à choisir", ["format"])


def test_a_film_is_complete_at_the_size_chosen_with_every_scene_filled():
    found = of("film", [scene("A")], target=2)
    assert (found["line"], kinds(found), found["complete"]) == ("Le plan · 1 scène sur 2", ["scenes"], False)
    found = of("film", [scene("A"), scene("B", place=" ", who=[])], target=2)
    assert found["line"] == "Le plan · reste 1 point"
    assert found["left"] == [{"kind": "fields", "text": "« B » : il manque le lieu et qui est là.", "scene_id": "B", "to": None}]
    found = of("film", [scene("A"), scene("B"), scene("C")], target=2)
    assert (found["line"], found["left"], found["complete"]) == ("Plan complet · 0 scène sur 3 décrite", [], True)


def test_without_a_size_a_novel_has_no_end_and_says_so():
    found = of("novel", [scene("A")])
    assert (kinds(found), found["complete"], found["line"]) == (["size"], False, "Le plan · 1 scène, taille à choisir")


def test_a_game_is_complete_when_every_path_leads_somewhere_and_an_end_is_reached():
    assert of("game", [scene("A", "b !"), scene("B")])["complete"]
    found = of("game", [scene("A", "B", "C"), scene("B", "C", "D")])
    assert (found["paths"], found["paths_closed"], found["line"]) == (4, 1, "Le plan · 1 chemin sur 4 relié")
    assert [(i["kind"], i["to"], i["text"]) for i in found["left"]] == [
        ("path", "C", "« C » n'existe pas encore : 2 chemins y mènent."),
        ("path", "D", "« D » n'existe pas encore : 1 chemin y mène.")]


def test_a_game_that_loops_or_does_not_start_is_not_complete():
    found = of("game", [scene("A", "B"), scene("B", "A")])
    assert (kinds(found), found["complete"]) == (["ending"], False)
    found = of("game", [scene("A"), scene("B", "A")])
    assert (kinds(found), found["left"][0]["scene_id"]) == (["start"], "A")


def test_a_game_is_not_complete_while_scenes_cannot_be_reached():
    found = of("game", [scene("A", "B"), scene("B"), scene("C", "D"), scene("D"), scene("E", "F"), scene("F", "E")])
    assert (found["complete"], found["reachable"], found["line"]) == (False, 2, "Le plan · 2 scènes sur 6 accessibles")
    # One point per link to write: D follows C, and E and F follow each other.
    assert [(i["kind"], i["scene_id"]) for i in found["left"]] == [("orphan", "C"), ("orphan", "E")]
    assert found["left"][0]["text"] == "On n'arrive jamais à « C », ni à 1 scène qui la suit : il lui faut un chemin depuis une autre scène."
    alone = of("game", [scene("A", "B"), scene("B"), scene("C")])
    assert alone["left"][0]["text"] == "On n'arrive jamais à « C » : il lui faut un chemin depuis une autre scène."
    assert of("game", [scene("A", "B", "C"), scene("B"), scene("C")])["complete"]
    assert of("film", [scene("A"), scene("B")], target=2)["reachable"] is None


def test_the_scene_that_starts_a_lost_part_is_named_before_the_ones_that_follow_it():
    found = of("game", [scene("A", "B"), scene("B"), scene("D"), scene("C", "D")])
    assert [i["scene_id"] for i in found["left"]] == ["C"]


def test_an_empty_plan_is_never_complete():
    for format in ("game", "film"):
        found = of(format)
        assert not found["complete"] and found["left"]


# ── Through the service ──────────────────────────────────────────────────────

@pytest.fixture
def store(tmp_path):
    return StoryStore(str(tmp_path / "stories.db"))


@pytest.fixture
def asked():
    return []


@pytest.fixture
def replies():
    return []


@pytest.fixture
def service(store, asked, replies):
    def ask(request):
        asked.append(json.loads(request["input"][0]["content"][0]["text"]))
        return json.dumps({"reply": "Oui.", "question": "Et ?", "notes": [], "proposals": [], **(replies.pop(0) if replies else {})})
    return StoryService(store, ask, start=lambda job: job())


@pytest.fixture
def story(service):
    return service.file_drop(service.drop("un train", "text", None)["id"], None)["story_id"]


def add(service, story, title, *to):
    return service.save_scene(story, None, {"title": title, **FULL, "choices": [{"label": "x", "to": t} for t in to]})["id"]


def test_the_notebook_and_the_list_say_how_far_the_story_is(service, story):
    assert service.notebook(story)["progress"]["stage"] == "core"
    assert service.stories()[0]["progress_line"] == "Le cœur · 0 point sur 4"


def test_the_size_goes_with_the_format(service, story):
    group = service.update_story(story, {"format": "film", "target": 12})["change_group"]
    assert service.notebook(story)["story"]["target"] == 12
    service.update_story(story, {"target": 20})
    assert service.notebook(story)["story"]["target"] == 20
    service.update_story(story, {"format": "novel"})
    assert service.notebook(story)["story"]["target"] is None
    assert group


@pytest.mark.parametrize("target", [0, -1, 301, "12", True, 2.5])
def test_a_size_is_a_number_of_scenes(service, story, target):
    with pytest.raises(Invalid):
        service.update_story(story, {"target": target})


def test_the_agent_gets_what_is_left_and_not_the_choices_of_the_person(service, story, asked):
    service.update_story(story, {"format": "novel"})
    add(service, story, "A")
    service.say(story, "suite", None)
    told = asked[-1]["avancement"]
    assert told.pop("description") == {"decrites": 0, "scenes": 1, "reste": [{"scene": "A", "manque": ["opening", "trigger", "shifts", "mood", "setting"]}]}
    assert told.pop("fiches") == {"faites": 0, "total": 0, "reste": [], "autres_noms": {}, "a_preciser": None, "lieu_a_separer": None}
    assert told == {"taille_visee": None, "scenes": 1, "complet": False, "reste_total": 0, "reste": []}
    service.update_story(story, {"format": "game"})
    add(service, story, "A", *[f"S{n}" for n in range(12)])
    service.say(story, "suite", None)
    told = asked[-1]["avancement"]
    assert (told["reste_total"], len(told["reste"])) == (12, contract.LEFT_TOLD)
    assert told["reste"][0] == "« S0 » n'existe pas encore : 1 chemin y mène."


def test_open_paths_are_linked_to_a_scene_in_one_gesture(service, story):
    service.update_story(story, {"format": "game"})
    add(service, story, "A", "Le quai", "B")
    b = add(service, story, "B", "le quai !")
    end = add(service, story, "Fin")
    group = service.link(story, "Le quai", end)["change_group"]
    assert [[c["to"] for c in s["choices"]] for s in service.notebook(story)["scenes"]] == [["Fin", "B"], ["Fin"], []]
    assert service.notebook(story)["progress"]["complete"]
    service.undo(story, group)
    assert service.notebook(story)["progress"]["paths_closed"] == 1
    for to, target in (("inconnu", b), ("", b), (None, b)):
        with pytest.raises(Invalid):
            service.link(story, to, target)
    with pytest.raises(NotFound):
        service.link(story, "Le quai", "ailleurs")


def test_a_renamed_scene_keeps_the_paths_that_lead_to_it(service, story, replies):
    service.update_story(story, {"format": "game"})
    add(service, story, "A", "B")
    b = add(service, story, "B")
    group = service.save_scene(story, b, {"title": "Le hall"})["change_group"]
    assert service.notebook(story)["progress"]["complete"]
    replies.append({"proposals": [{"kind": "scene", "content": "x", "replaces": "Le hall", "scene": {"title": "Le grand hall"}}]})
    service.say(story, "continue", None)
    service.decide(story, service.notebook(story)["proposals"][0]["id"], True)
    assert service.notebook(story)["scenes"][0]["choices"][0]["to"] == "Le grand hall"
    assert group


def test_the_agent_advises_a_size_and_a_silly_one_is_dropped(service, story, replies):
    for size, kept in ((12, 12), ("12", 12), (0, None), ("beaucoup", None), (None, None), (5000, None)):
        replies.append({"format_advice": {"format": "film", "why": "x", "second": "jeu", "why_second": "y", "size": size, "size_second": 8}})
        service.say(story, "", None)
        advice = service.notebook(story)["turns"][-1]["advice"]
        assert (advice["size"], advice["size_second"]) == (kept, 8)


def test_a_base_made_before_the_sizes_is_opened(tmp_path):
    path = str(tmp_path / "old.db")
    store = StoryStore(path)
    story = store.insert("story", {"title": "Ancienne"})["id"]
    with sqlite3.connect(path) as conn:
        conn.execute("ALTER TABLE story DROP COLUMN target")
    assert StoryStore(path).get("story", story)["target"] is None
    assert StoryStore(path).get("story", story)["title"] == "Ancienne"


def test_a_title_two_scenes_share_is_not_followed(service, story):
    service.update_story(story, {"format": "game"})
    add(service, story, "A", "B")
    b = add(service, story, "B")
    add(service, story, "B")
    service.save_scene(story, b, {"title": "C"})
    assert service.notebook(story)["scenes"][0]["choices"][0]["to"] == "B"


