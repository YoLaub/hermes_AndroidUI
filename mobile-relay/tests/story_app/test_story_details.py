"""What a scene looks and sounds like, so that it can be made (SPEC-ecriture-hermes §3.10)."""
import base64
import io
import json
import zipfile

import pytest
from story import contract
from story.details import DETAILS, OPENING, needed_for
from story.progress import progress_of
from story.service import Invalid, StoryService
from story.store import NotFound, StoryStore

FULL = {"place": "Quai", "who": ["Alice"], "wants": "Partir", "changes": "Un siège vide"}
ALL = {name: f"{name} dit" for name in DETAILS}


@pytest.fixture
def replies():
    return []


@pytest.fixture
def asked():
    return []


@pytest.fixture
def service(tmp_path, replies, asked):
    def ask(request):
        asked.append(json.loads(request["input"][0]["content"][0]["text"]))
        return json.dumps({"reply": "Oui.", "question": "Et ?", "notes": [], "proposals": [], **(replies.pop(0) if replies else {})})
    return StoryService(StoryStore(str(tmp_path / "s.db")), ask, start=lambda job: job())


@pytest.fixture
def story(service):
    story = service.file_drop(service.drop("un train", "text", None)["id"], None)["story_id"]
    service.update_story(story, {"format": "game"})
    return story


@pytest.fixture
def quay(service, story):
    return service.save_scene(story, None, {"title": "Le quai", "summary": "Elle attend.", "notes": "À moi", **FULL})["id"]


def detail(field, content, quote="", scene="Le quai"):
    return {"scene": scene, "field": field, "content": content, "quote": quote}


def first(service, story):
    return service.notebook(story)["scenes"][0]


# ── Counting ─────────────────────────────────────────────────────────────────

def of(format, *scenes, target=None):
    return progress_of({"format": format, "core_ready": 1, "target": target}, [], [{"id": str(n), "title": f"S{n}", **FULL, **s}
                                                                                    for n, s in enumerate(scenes)])


def test_each_form_needs_what_it_takes_to_make_it():
    assert set(needed_for("game")) == set(DETAILS)
    assert set(needed_for("film")) == set(needed_for("series")) == set(DETAILS) - {"play"}
    assert set(needed_for("novel")) == set(needed_for("short_story")) == {"mood", "setting", *OPENING}


def test_a_complete_plan_then_counts_the_scenes_described():
    found = of("film", ALL, {**ALL, "mood": " ", "weapons": ""}, target=2)
    assert found["complete"] and found["left"] == []
    assert (found["described"], found["line"]) == (1, "Plan complet · 1 scène sur 2 décrite")
    assert found["to_describe"] == [{"kind": "describe", "scene_id": "1", "to": None, "text": "« S1 » : il manque l'ambiance et les armes."}]


def test_when_every_scene_is_described_it_is_ready():
    assert of("film", ALL, target=1)["line"] == "Prêt à développer"
    assert of("novel", {"mood": "x", "setting": "y", **dict.fromkeys(OPENING, "z")}, target=1)["line"] == "Prêt à écrire"


def test_the_opening_of_a_scene_is_asked_first():
    """Where one is, what the character does before anything happens, what sets it off, what changes: a game was built without it."""
    assert OPENING == ("opening", "trigger", "shifts") and tuple(DETAILS)[:3] == OPENING
    text = of("game", {})["to_describe"][0]["text"]
    assert text.startswith("« S0 » : il manque ce qui se passe avant, ce qui déclenche la scène, ce qui change dans le décor, l'ambiance")


def test_scenes_described_before_the_opening_existed_are_not_opened_again():
    """Only the first one, which everybody sees: someone who had finished must not have forty scenes to do again."""
    old = {name: text for name, text in ALL.items() if name not in OPENING}
    found = of("game", old, old, {**old, "sounds": ""})
    assert [item["scene_id"] for item in found["to_describe"]] == ["0", "2"]
    assert found["to_describe"][0]["text"] == "« S0 » : il manque ce qui se passe avant, ce qui déclenche la scène et ce qui change dans le décor."
    assert "ce qui déclenche" in found["to_describe"][1]["text"] and found["described"] == 1


def test_an_unfinished_plan_speaks_of_the_plan_first():
    found = of("film", ALL, target=2)
    assert (found["line"], found["complete"], found["described"]) == ("Le plan · 1 scène sur 2", False, 1)


def test_nothing_to_describe_before_the_form_is_chosen():
    found = progress_of({"format": None, "core_ready": 1, "target": None}, [], [])
    assert (found["described"], found["to_describe"]) == (0, [])


def test_the_agent_is_told_the_first_scenes_to_describe_only(service, story, asked):
    for n in range(6):
        service.save_scene(story, None, {"title": f"S{n}", **FULL, **(ALL if n == 0 else {"mood": "Froid"})})
    service.say(story, "suite", None)
    told = asked[-1]["avancement"]["description"]
    assert (told["decrites"], told["scenes"], len(told["reste"])) == (1, 6, contract.TO_DESCRIBE_TOLD)
    assert told["reste"][0]["scene"] == "S1" and "mood" not in told["reste"][0]["manque"] and "weapons" in told["reste"][0]["manque"]
    second = asked[-1]["carnet"]["scenes"][1]
    assert second["mood"] == "Froid" and "weapons" not in second  # empty boxes are not worth sending 44 times


# ── What the person says about a scene ───────────────────────────────────────

def test_what_the_person_said_goes_in_the_scene_and_can_be_undone(service, story, quay, replies):
    replies.append({"details": [detail("mood", "Brouillard épais.", "du brouillard partout", scene="le quai !")]})
    service.say(story, "Il y a du brouillard partout", None)
    assert (first(service, story)["mood"], first(service, story)["summary"]) == ("Brouillard épais.", "Elle attend.")
    turn = service.notebook(story)["turns"][-1]
    assert turn["noted"] == [] and turn["noted_details"] == ["« Le quai » · Ambiance : Brouillard épais."]
    assert service.notebook(story)["proposals"] == []
    service.undo(story, turn["noted_group"])
    assert first(service, story)["mood"] == ""


def test_what_the_agent_adds_is_one_proposal_per_scene(service, story, quay, replies):
    service.save_scene(story, None, {"title": "Le wagon", **FULL})
    replies.append({"details": [detail("mood", "Brouillard."), detail("weapons", "Aucune.", "je veux un fusil"),
                                detail("outfits", "Un manteau.", scene="Le wagon")]})
    service.say(story, "je sais pas", None)
    book = service.notebook(story)
    assert first(service, story)["mood"] == "" and book["turns"][-1]["noted_group"] is None
    assert [(p["kind"], p["content"], p["before"]["title"]) for p in book["proposals"]] == [
        ("scene", "Ambiance : Brouillard.\nArmes : Aucune.", "Le quai"), ("scene", "Tenues : Un manteau.", "Le wagon")]
    assert book["proposals"][0]["scene"]["details_only"] is True
    group = service.decide(story, book["proposals"][0]["id"], True)["change_group"]
    kept = first(service, story)
    assert (kept["mood"], kept["weapons"], kept["summary"], kept["notes"], kept["place"]) == ("Brouillard.", "Aucune.", "Elle attend.", "À moi", "Quai")
    service.undo(story, group)
    assert first(service, story)["mood"] == ""


def test_a_description_is_edited_box_by_box(service, story, quay, replies):
    replies.append({"details": [detail("mood", "Brouillard."), detail("sounds", "Rien.")]})
    service.say(story, "je sais pas", None)
    proposal = service.notebook(story)["proposals"][0]["id"]
    with pytest.raises(Invalid):  # an older app sends its text as the summary: refused, never written over the scene
        service.decide(story, proposal, True, {"title": "Le quai", "summary": "Ambiance : grand soleil"})
    service.decide(story, proposal, True, {"mood": "Grand soleil."})
    assert (first(service, story)["mood"], first(service, story)["sounds"]) == ("Grand soleil.", "Rien.")


def test_a_description_follows_a_renamed_scene_and_not_a_removed_one(service, story, quay, replies):
    replies += [{"details": [detail("mood", "Brouillard.")]}, {"details": [detail("mood", "Pluie.", scene="Le port")]}]
    service.say(story, "je sais pas", None)
    service.save_scene(story, quay, {"title": "Le port"})
    service.decide(story, service.notebook(story)["proposals"][0]["id"], True)
    assert (first(service, story)["title"], first(service, story)["mood"]) == ("Le port", "Brouillard.")
    service.say(story, "je sais pas", None)
    proposal = service.notebook(story)["proposals"][0]["id"]
    service.remove(story, "plan_node", quay)
    with pytest.raises(NotFound):
        service.decide(story, proposal, True)
    service.decide(story, proposal, False)


def test_a_detail_of_nothing_known_does_not_lose_the_answer(service, story, quay, replies):
    replies.append({"details": [detail("mood", "x", scene="Ailleurs"), detail("parfum", "x"), detail("mood", " ")]})
    service.say(story, "je sais pas", None)
    book = service.notebook(story)
    assert book["turns"][-1]["question"] == "Et ?" and book["proposals"] == []


def test_a_detail_of_a_scene_proposed_in_the_same_answer_goes_with_it(service, story, replies):
    replies.append({"proposals": [{"kind": "scene", "content": "Elle dort.", "scene": {"title": "Le wagon", **FULL}}],
                    "details": [detail("mood", "Veilleuse bleue.", "une veilleuse bleue", scene="Le wagon")]})
    service.say(story, "dans le wagon, une veilleuse bleue", None)
    service.decide(story, service.notebook(story)["proposals"][0]["id"], True)
    assert (first(service, story)["mood"], first(service, story)["summary"]) == ("Veilleuse bleue.", "Elle dort.")


def test_a_revised_scene_keeps_its_description_and_the_notes(service, story, quay, replies):
    service.save_scene(story, quay, {"mood": "Brouillard.", "weapons": "Aucune."})
    replies.append({"proposals": [{"kind": "scene", "content": "Elle part.", "replaces": "Le quai",
                                   "scene": {"title": "Le quai", **FULL, "weapons": "Un couteau."}}]})
    service.say(story, "continue", None)
    service.decide(story, service.notebook(story)["proposals"][0]["id"], True)
    kept = first(service, story)
    assert (kept["summary"], kept["mood"], kept["weapons"], kept["notes"]) == ("Elle part.", "Brouillard.", "Un couteau.", "À moi")


def test_the_method_lets_the_agent_ask_about_the_description():
    for name in DETAILS:
        assert name in contract.INSTRUCTIONS
    assert "Décrire les scènes" in contract.METHOD


# ── Out of the app ───────────────────────────────────────────────────────────

def files(service, story, support):
    with zipfile.ZipFile(io.BytesIO(base64.b64decode(service.export(story, support)["data"]))) as archive:
        return {name: archive.read(name).decode() for name in archive.namelist()}


def test_the_description_is_exported(service, story, quay):
    service.save_scene(story, quay, ALL)
    made = files(service, story, "unity")
    data = json.loads(made["Assets/Atelier/Resources/story.json"])
    assert {name: data["scenes"][0][name] for name in DETAILS} == ALL
    for name in DETAILS:
        assert f"public string {name};" in made["Assets/Atelier/Story.cs"]
    document = next(text for name, text in made.items() if name.endswith(".md"))
    for name, label in DETAILS.items():
        assert f"- {label} : {name} dit" in document


def test_the_document_lists_the_scenes_still_to_describe(service, story, quay):
    document = next(text for name, text in files(service, story, "document").items() if name.endswith(".md"))
    assert "« Le quai » : il manque ce qui se passe avant," in document
