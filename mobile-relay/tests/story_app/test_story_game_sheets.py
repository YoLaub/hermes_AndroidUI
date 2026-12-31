"""The sheets of a game: its rules, its enemies and its bosses (SPEC-dossier §3, stage 2)."""
import base64
import io
import json
import zipfile

import pytest
from story import contract
from story.service import Invalid, StoryService
from story.sheets import BOXES, needed_for
from story.store import StoryStore

FULL = {"wants": "Partir", "changes": "Un siège vide"}


@pytest.fixture
def replies():
    return []


@pytest.fixture
def service(tmp_path, replies):
    def ask(request):
        return json.dumps({"reply": "Oui.", "question": "Et ?", "notes": [], "proposals": [], **(replies.pop(0) if replies else {})})
    return StoryService(StoryStore(str(tmp_path / "s.db")), ask, start=lambda job: job())


def make(service, format="game"):
    story = service.file_drop(service.drop("un phare", "text", None)["id"], None)["story_id"]
    service.update_story(story, {"format": format})
    for title, who, to in (("La lampe", ["Alice"], "La cave"), ("La cave", ["Alice", "Le noyé"], None)):
        service.save_scene(story, None, {"title": title, "place": "Le phare", "who": who, **FULL,
                                         "choices": [{"label": "Aller", "to": to}] if to else []})
    return story


@pytest.fixture
def story(service):
    return make(service)


def book(service, story):
    return service.notebook(story)


def left(service, story):
    return [(i["sheet_kind"], i["name"]) for i in book(service, story)["progress"]["sheets_left"]]


def filled(kind, name, boxes, quote=""):
    return {"kind": kind, "name": name, "also": [], "boxes": [{"field": f, "content": c, "quote": quote} for f, c in boxes.items()]}


def test_the_needed_boxes_of_a_game():
    assert needed_for("rules", "game") == ["death", "kept", "harder", "runs", "win", "controls", "limits"]
    assert needed_for("enemy", "game") == ["look", "size", "moves", "behaviour", "attacks", "hurt"]
    assert needed_for("boss", "game") == [*needed_for("enemy", "game"), "lair", "phases"]
    assert {"crude", "pickups", "gauge", "replay", "messages"} <= set(BOXES["rules"])
    assert "effect" in BOXES["place"] and "effect" not in needed_for("place", "game")


def test_a_game_asks_for_its_rules_first_and_other_forms_never(service, story):
    assert left(service, story)[0] == ("rules", "Règles du jeu")
    assert book(service, story)["progress"]["sheets"]["rules"] == {"done": 0, "total": 1}
    film = make(service, "film")
    assert "rules" not in [kind for kind, _ in left(service, film)]
    assert book(service, story)["progress"]["sheets_left"][0]["text"] == "Règles du jeu : pas encore de fiche."


def test_a_story_has_one_set_of_rules(service, story):
    made = service.save_sheet(story, None, {"kind": "rules", "title": "Règles du jeu", "boxes": {"death": "On repart"}})["id"]
    with pytest.raises(Invalid):
        service.save_sheet(story, None, {"kind": "rules", "title": "Autres règles"})
    service.save_sheet(story, made, {"boxes": {name: f"{name} dit" for name in needed_for("rules", "game")}})
    assert book(service, story)["progress"]["sheets"]["rules"] == {"done": 1, "total": 1}


def test_an_enemy_seen_once_is_asked_for_once_it_has_a_sheet(service, story):
    assert "Le noyé" not in [name for _, name in left(service, story)]
    made = service.save_sheet(story, None, {"kind": "enemy", "title": "Le noyé"})["id"]
    assert ("enemy", "Le noyé") in left(service, story)
    assert book(service, story)["names_left"]["character"] == ["Alice"]
    sheet = next(s for s in book(service, story)["sheets"] if s["id"] == made)
    assert len(sheet["scenes"]) == 1


def test_a_name_in_a_scene_has_one_sheet_character_enemy_or_boss(service, story):
    service.save_sheet(story, None, {"kind": "boss", "title": "Le noyé"})
    for kind in ("character", "enemy"):
        with pytest.raises(Invalid):
            service.save_sheet(story, None, {"kind": kind, "title": "Le noyé"})


def test_a_character_sheet_turns_into_a_boss_and_back_without_losing_a_box(service, story):
    boxes = {"body": "Grand", "face": "Bouffi", "outfit": "Ciré", "voice": "Grave"}
    made = service.save_sheet(story, None, {"kind": "character", "title": "Le noyé", "boxes": boxes})["id"]
    group = service.save_sheet(story, made, {"kind": "boss"})["change_group"]
    sheet = book(service, story)["sheets"][0]
    assert (sheet["kind"], sheet["boxes"]["look"], sheet["boxes"]["voice"]) == ("boss", "Grand. Bouffi. Ciré", "Grave")
    service.save_sheet(story, made, {"kind": "character"})
    assert book(service, story)["sheets"][0]["boxes"] == {**boxes, "look": "Grand. Bouffi. Ciré"}
    service.save_sheet(story, made, {"kind": "boss"})
    assert group
    with pytest.raises(Invalid):
        service.save_sheet(story, made, {"kind": "place"})


def test_the_agent_proposes_the_rules_and_the_person_keeps_them(service, story, replies):
    replies.append({"sheets": [filled("rules", "Les règles", {"death": "On repart de la chambre"})]})
    service.say(story, "et ensuite ?", None)
    proposal = book(service, story)["proposals"][0]
    assert proposal["sheet"]["kind"] == "rules" and proposal["sheet"]["title"] == "Règles du jeu"
    service.decide(story, proposal["id"], True)
    assert [(s["kind"], s["boxes"]) for s in book(service, story)["sheets"]] == [("rules", {"death": "On repart de la chambre"})]


def test_what_the_person_says_of_a_boss_is_written(service, story, replies):
    replies.append({"sheets": [filled("boss", "Le noyé", {"phases": "Deux"}, quote="deux phases")]})
    service.say(story, "il a deux phases", None)
    assert [(s["kind"], s["boxes"]) for s in book(service, story)["sheets"]] == [("boss", {"phases": "Deux"})]
    assert book(service, story)["turns"][-1]["noted_details"] == ["Fiche « Le noyé » · Phases : Deux"]


def test_a_character_becomes_a_boss_only_when_the_person_accepts(service, story, replies):
    service.save_sheet(story, None, {"kind": "character", "title": "Le noyé", "boxes": {"body": "Grand"}})
    replies.append({"sheets": [filled("boss", "Le noyé", {"phases": "Deux"}, quote="deux phases")]})
    service.say(story, "il a deux phases", None)
    assert book(service, story)["sheets"][0]["kind"] == "character"
    proposal = book(service, story)["proposals"][0]
    assert proposal["before"]["title"] == "Le noyé"
    service.decide(story, proposal["id"], True)
    sheet = book(service, story)["sheets"][0]
    assert (sheet["kind"], sheet["boxes"]["phases"], sheet["boxes"]["look"]) == ("boss", "Deux", "Grand")


def test_what_is_said_of_a_boss_as_of_a_character_is_not_lost(service, story, replies):
    service.save_sheet(story, None, {"kind": "boss", "title": "Le noyé", "boxes": {"look": "Gonflé"}})
    replies.append({"sheets": [filled("character", "Le noyé", {"voice": "Grave"}, quote="une voix grave")]})
    service.say(story, "il a une voix grave", None)
    sheet = book(service, story)["sheets"][0]
    assert sheet["kind"] == "boss" and len(book(service, story)["sheets"]) == 1


def test_the_agent_is_told_the_kinds_it_may_fill(service, story):
    for word in ("kind rules", "kind enemy", "kind boss", "limits", "effect", "place|character|rules|enemy|boss"):
        assert word in contract.INSTRUCTIONS, word
    told = contract.build_request(service.store, story, "")["input"][0]["content"][0]["text"]
    assert json.loads(told)["avancement"]["fiches"]["reste"][0]["kind"] == "rules"


def test_the_export_holds_the_sheets_of_a_game(service, story):
    service.save_sheet(story, None, {"kind": "rules", "title": "Règles du jeu", "boxes": {"death": "On repart"}})
    service.save_sheet(story, None, {"kind": "boss", "title": "Le noyé", "boxes": {"phases": "Deux"}})
    files = zipfile.ZipFile(io.BytesIO(base64.b64decode(service.export(story, "unity")["data"])))
    data = json.loads(files.read("Assets/Atelier/Resources/story.json"))
    boss = next(s for s in data["sheets"] if s["kind"] == "boss")
    assert boss["phases"] == "Deux" and boss["id"] in data["scenes"][1]["whoSheets"]
    code = files.read("Assets/Atelier/Story.cs").decode()
    for name in {name for boxes in BOXES.values() for name in boxes}:
        assert f"public string {name};" in code, name
    text = files.read(next(n for n in files.namelist() if n.endswith(".md"))).decode()
    assert "## Règles du jeu" in text and "## Fiches des boss" in text
