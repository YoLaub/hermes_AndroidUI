"""One sheet for each place and character, for all their scenes (SPEC-dossier §3, stage 1)."""
import base64
import io
import json
import zipfile

import pytest
from story import contract
from story.details import DETAILS
from story.progress import progress_of
from story.service import Invalid, StoryService
from story.sheets import BOXES, needed_for
from story.store import NotFound, StoryStore

FULL = {"wants": "Partir", "changes": "Un siège vide"}
PLACE = {name: f"{name} dit" for name in needed_for("place", "game")}
PERSON = {name: f"{name} dit" for name in needed_for("character", "game")}


@pytest.fixture
def replies():
    return []


@pytest.fixture
def asked():
    return []


@pytest.fixture
def service(tmp_path, replies, asked):
    def ask(request):
        asked.append(json.loads("\n".join(part["text"] for part in request["input"][0]["content"])))
        return json.dumps({"reply": "Oui.", "question": "Et ?", "notes": [], "proposals": [], **(replies.pop(0) if replies else {})})
    return StoryService(StoryStore(str(tmp_path / "s.db")), ask, start=lambda job: job())


@pytest.fixture
def story(service):
    """Three scenes in a game: Alice in all of them, twice at the lighthouse, once under another name."""
    story = service.file_drop(service.drop("un phare", "text", None)["id"], None)["story_id"]
    service.update_story(story, {"format": "game"})
    for title, place, who, to in (("La lampe", "Le phare", ["Alice"], "La cave"), ("La cave", "le Phare !", ["La gardienne", "Un rôdeur"], "Le port"),
                                  ("Le port", "Le port", ["Alice"], None)):
        service.save_scene(story, None, {"title": title, "place": place, "who": who, **FULL, "choices": [{"label": "Aller", "to": to}] if to else []})
    return story


def sheets(service, story):
    return service.notebook(story)["sheets"]


def filled(kind, name, boxes, quote="", also=()):
    return {"kind": kind, "name": name, "also": list(also), "boxes": [{"field": f, "content": c, "quote": quote} for f, c in boxes.items()]}


# ── What needs a sheet ───────────────────────────────────────────────────────

def test_a_novel_needs_what_a_character_wants_and_hides():
    assert set(needed_for("place", "game")) == {"size", "materials", "light", "traces"}
    assert set(needed_for("character", "film")) == {"body", "face", "outfit"}
    assert set(needed_for("character", "novel")) == {"body", "face", "outfit", "wants", "hides"}


def test_only_what_comes_back_needs_a_sheet(service, story):
    """One scene describes well enough what is seen only there: twenty-one names must not make twenty-one sheets."""
    progress = service.notebook(story)["progress"]
    assert progress["sheets"] == {"place": {"done": 0, "total": 1}, "character": {"done": 0, "total": 1}}
    assert [(i["sheet_kind"], i["name"], i["sheet_id"]) for i in progress["sheets_left"]] == [("place", "Le phare", None), ("character", "Alice", None)]
    assert progress["sheets_left"][0]["text"] == "« Le phare », vu dans 2 scènes : pas encore de fiche."


def test_no_sheet_is_asked_before_the_form_is_chosen():
    scenes = [{"title": "A", "place": "Quai", "who": []}, {"title": "B", "place": "Quai", "who": []}]
    found = progress_of({"format": None, "core_ready": 1, "target": None}, [], scenes, [])
    assert found["sheets_left"] == [] and found["sheets"] == {}


def test_a_sheet_holds_every_name_it_has_in_the_scenes(service, story):
    made = service.save_sheet(story, None, {"kind": "character", "title": "Alice", "names": ["La gardienne"], "boxes": {"face": "Ridée"}})
    sheet = sheets(service, story)[0]
    assert (sheet["id"], sheet["title"], sheet["names"], sheet["boxes"]["face"], sheet["missing"]) == (
        made["id"], "Alice", ["La gardienne"], "Ridée", ["body", "outfit"])
    assert sheet["scenes"] == [scene["id"] for scene in service.notebook(story)["scenes"]]
    left = service.notebook(story)["progress"]["sheets_left"][1]
    assert left["text"] == "« Alice » : il manque le corps et l'âge et la tenue." and left["sheet_id"] == made["id"]
    service.save_sheet(story, made["id"], {"boxes": PERSON})
    assert service.notebook(story)["progress"]["sheets"]["character"] == {"done": 1, "total": 1}


def test_the_names_without_a_sheet_are_listed_for_the_app(service, story):
    assert service.notebook(story)["names_left"] == {"place": ["Le phare", "Le port"], "character": ["Alice", "La gardienne", "Un rôdeur"]}
    service.save_sheet(story, None, {"kind": "character", "title": "Alice", "names": ["la gardienne"]})
    assert service.notebook(story)["names_left"]["character"] == ["Un rôdeur"]


def test_a_renamed_sheet_keeps_its_scenes(service, story):
    made = service.save_sheet(story, None, {"kind": "character", "title": "Alice"})["id"]
    group = service.save_sheet(story, made, {"title": "Alice Morvan"})["change_group"]
    sheet = sheets(service, story)[0]
    assert (sheet["title"], sheet["names"], len(sheet["scenes"])) == ("Alice Morvan", ["Alice"], 2)
    service.undo(story, group)
    assert (sheets(service, story)[0]["title"], sheets(service, story)[0]["names"]) == ("Alice", [])


def test_a_name_belongs_to_one_sheet_of_its_kind(service, story):
    service.save_sheet(story, None, {"kind": "character", "title": "Alice", "names": ["La gardienne"]})
    service.save_sheet(story, None, {"kind": "place", "title": "Alice"})  # a boat may have her name
    for values in ({"title": "alice"}, {"title": "La gardienne"}, {"title": "Bob", "names": ["ALICE"]}):
        with pytest.raises(Invalid):
            service.save_sheet(story, None, {"kind": "character", **values})


@pytest.mark.parametrize("values", [{"kind": "ville", "title": "x"}, {"kind": "place"}, {"kind": "place", "title": " "}, {"title": "x"},
                                    {"kind": "place", "title": "x", "boxes": {"face": "x"}}, {"kind": "place", "title": "x", "names": "y"},
                                    {"kind": "place", "title": "x", "boxes": {"size": 3}}, {"kind": "place", "title": "x", "autre": 1}])
def test_a_wrong_sheet_is_refused(service, story, values):
    with pytest.raises(Invalid):
        service.save_sheet(story, None, values)


def test_sheets_stay_in_their_story(service, story):
    made = service.save_sheet(story, None, {"kind": "place", "title": "Le phare"})["id"]
    other = service.file_drop(service.drop("autre", "text", None)["id"], None)["story_id"]
    assert sheets(service, other) == []
    with pytest.raises(NotFound):
        service.save_sheet(other, made, {"title": "Volée"})
    group = service.remove(story, "sheet", made)["change_group"]
    assert sheets(service, story) == []
    service.undo(story, group)
    assert sheets(service, story)[0]["id"] == made
    service.delete_story(story)
    assert service.store.rows("sheet") == []


# ── The scenes lean on them ──────────────────────────────────────────────────

def test_a_scene_does_not_describe_again_what_its_sheets_say(service, story):
    def missing(n):
        return service.notebook(story)["progress"]["to_describe"][n]["text"]
    assert ", le décor," in missing(0) and "les tenues" in missing(0)
    service.save_sheet(story, None, {"kind": "place", "title": "Le phare", "boxes": PLACE})
    service.save_sheet(story, None, {"kind": "character", "title": "Alice", "names": ["La gardienne"], "boxes": PERSON})
    assert ", le décor," not in missing(0) and "les tenues" not in missing(0)
    assert ", le décor," not in missing(1) and "les tenues" in missing(1)  # the prowler has no sheet
    assert ", le décor," in missing(2)


def test_once_the_scenes_are_described_the_line_speaks_of_the_sheets(service, story):
    for scene in service.notebook(story)["scenes"]:
        service.save_scene(story, scene["id"], dict.fromkeys(DETAILS, "dit"))
    assert service.notebook(story)["progress"]["line"] == "Scènes décrites · 0 fiche sur 2"
    service.save_sheet(story, None, {"kind": "place", "title": "Le phare", "boxes": PLACE})
    service.save_sheet(story, None, {"kind": "character", "title": "Alice", "boxes": PERSON})
    progress = service.notebook(story)["progress"]
    assert (progress["line"], progress["complete"], progress["sheets_left"]) == ("Prêt à développer", True, [])


# ── The agent ────────────────────────────────────────────────────────────────

def test_a_whole_sheet_is_proposed_and_kept(service, story, replies):
    replies.append({"sheets": [filled("character", "alice", PERSON, also=["La gardienne", "Personne"])]})
    service.say(story, "Faisons la fiche d'Alice", None)
    book = service.notebook(story)
    proposal = book["proposals"][0]
    assert book["sheets"] == [] and proposal["scene"] is None
    assert (proposal["kind"], proposal["title"], proposal["sheet"]["kind"], proposal["sheet"]["boxes"]) == ("character", "Alice", "character", PERSON)
    assert proposal["sheet"]["names"] == ["La gardienne"]  # a name found nowhere is not one of hers
    assert proposal["content"].startswith("Corps et âge : body dit\n") and proposal["content"].endswith("Aussi appelé : La gardienne")
    group = service.decide(story, proposal["id"], True)["change_group"]
    assert (sheets(service, story)[0]["title"], sheets(service, story)[0]["names"], sheets(service, story)[0]["missing"]) == ("Alice", ["La gardienne"], [])
    service.undo(story, group)
    assert sheets(service, story) == [] and len(service.notebook(story)["proposals"]) == 1


def test_a_proposed_sheet_is_changed_box_by_box(service, story, replies):
    replies.append({"sheets": [filled("place", "Le phare", PLACE)]})
    service.say(story, "je sais pas", None)
    proposal = service.notebook(story)["proposals"][0]["id"]
    for wrong in ({"content": "tout"}, {"face": "x"}):  # an older app sends the whole text: refused, never written over
        with pytest.raises(Invalid):
            service.decide(story, proposal, True, wrong)
    service.decide(story, proposal, True, {"size": "Minuscule"})
    assert sheets(service, story)[0]["boxes"] == {**PLACE, "size": "Minuscule"}


def test_what_the_person_said_goes_in_the_sheet_and_the_rest_is_proposed(service, story, replies):
    replies.append({"sheets": [{"kind": "character", "name": "Alice", "boxes": [
        {"field": "outfit", "content": "Un ciré jaune.", "quote": "un ciré jaune"}, {"field": "face", "content": "Ridée."}, {"field": "parfum", "content": "x"}]}]})
    service.say(story, "elle porte un ciré jaune", None)
    book = service.notebook(story)
    assert book["sheets"][0]["boxes"] == {"outfit": "Un ciré jaune."}
    assert book["turns"][-1]["noted_details"] == ["Fiche « Alice » · Tenue : Un ciré jaune."]
    assert book["proposals"][0]["sheet"]["boxes"] == {"face": "Ridée."}
    service.undo(story, book["turns"][-1]["noted_group"])
    assert sheets(service, story) == []
    service.decide(story, book["proposals"][0]["id"], True)  # its sheet was undone: it opens it again
    assert sheets(service, story)[0]["boxes"] == {"face": "Ridée."}


def test_two_proposals_of_one_name_make_one_sheet(service, story, replies):
    replies.append({"sheets": [filled("character", "Alice", {"face": "Ridée"}), filled("character", "La gardienne", {"body": "Grande"}), filled("character", "alice", {"outfit": "Ciré"})]})
    service.say(story, "x", None)
    first, second = service.notebook(story)["proposals"]
    assert first["sheet"]["boxes"] == {"face": "Ridée", "outfit": "Ciré"}
    made = None
    for proposal in (first, second):
        if made:
            service.save_sheet(story, made, {"names": ["La gardienne"]})  # meanwhile the person said it is her
        service.decide(story, proposal["id"], True)
        made = sheets(service, story)[0]["id"]
    assert [sheet["boxes"] for sheet in sheets(service, story)] == [{"face": "Ridée", "outfit": "Ciré", "body": "Grande"}]


def test_the_agent_is_told_the_sheets_left_those_of_the_next_scene_first(service, story, asked):
    service.save_sheet(story, None, {"kind": "place", "title": "Le phare", "boxes": {"size": "Haut"}})
    service.say(story, "suite", None)
    assert asked[-1]["carnet"]["fiches"] == [{"kind": "place", "name": "Le phare", "size": "Haut"}]
    told = asked[-1]["avancement"]["fiches"]
    assert (told["faites"], told["total"]) == (0, 2)
    assert told["reste"][0] == {"kind": "place", "name": "Le phare", "manque": ["materials", "light", "traces"], "scenes": 2}
    assert told["reste"][1]["manque"] == ["body", "face", "outfit"]
    assert told["autres_noms"] == {"place": ["Le port"], "character": ["La gardienne", "Un rôdeur"]}


def test_sheets_too_long_to_send_are_named_and_not_written_over(service, story, asked, replies):
    """Same rule as the descriptions: the agent is told what it does not see."""
    for n in range(8):
        service.save_sheet(story, None, {"kind": "place", "title": f"Lieu {n}", "boxes": {"size": "x" * 1500}})
    service.save_sheet(story, None, {"kind": "place", "title": "Le port", "boxes": {"size": "y" * 1500}})
    replies.append({"sheets": [filled("place", "Lieu 7", {"size": "La nuit"}, quote="la nuit")]})
    service.say(story, "la nuit", None)
    told = asked[-1]["carnet"]["fiches"]
    hidden = [sheet for sheet in told if "size" not in sheet]
    assert len(told) == 9 and hidden and all(sheet["fiche_non_montree"] is True for sheet in hidden)
    assert sum(len(sheet.get("size", "")) for sheet in told) <= contract.SHEETS_TOLD
    assert next(sheet for sheet in told if sheet["name"] == "Le port")["size"]  # used by a scene
    assert hidden[-1]["name"] == "Lieu 7" and service.notebook(story)["proposals"][0]["before"]["title"] == "Lieu 7"
    service.say(story, "Et Lieu 7 ?", None)
    assert next(sheet for sheet in asked[-1]["carnet"]["fiches"] if sheet["name"] == "Lieu 7")["size"]


def test_the_rules_speak_of_every_box():
    for kind in BOXES:
        for name in BOXES[kind]:
            assert name in contract.INSTRUCTIONS
    assert "fiche_non_montree" in contract.INSTRUCTIONS and '"sheets"' in contract.INSTRUCTIONS


# ── Out of the app ───────────────────────────────────────────────────────────

def files(service, story, support):
    with zipfile.ZipFile(io.BytesIO(base64.b64decode(service.export(story, support)["data"]))) as archive:
        return {name: archive.read(name).decode() for name in archive.namelist()}


def test_a_sheet_corrected_once_shows_in_all_its_scenes(service, story):
    alice = service.save_sheet(story, None, {"kind": "character", "title": "Alice", "names": ["La gardienne"], "boxes": PERSON})["id"]
    light = service.save_sheet(story, None, {"kind": "place", "title": "Le phare", "boxes": PLACE})["id"]
    service.save_sheet(story, light, {"boxes": {"size": "Trente mètres"}})
    made = files(service, story, "unity")
    text = made["Assets/Atelier/Resources/story.json"]
    data = json.loads(text)
    assert data["version"] == 2 and "null" not in text
    assert [(scene["placeSheet"], scene["whoSheets"]) for scene in data["scenes"]] == [(light, [alice]), (light, [alice]), ("", [alice])]
    by_id = {sheet["id"]: sheet for sheet in data["sheets"]}
    assert (by_id[light]["size"], by_id[light]["materials"], by_id[light]["face"], by_id[alice]["names"]) == (
        "Trente mètres", "materials dit", "", ["La gardienne"])
    code = made["Assets/Atelier/Story.cs"]
    for name in {name for boxes in BOXES.values() for name in boxes}:
        assert f"public string {name};" in code[code.index("class Sheet"):code.index("class Scene")]
    document = next(text for name, text in made.items() if name.endswith(".md"))
    assert "## Fiches des lieux" in document and "- Taille : Trente mètres" in document and "Scènes : 1, 2" in document
    assert "- Lieu : le Phare ! (fiche « Le phare »)" in document and "Fiches à faire" not in document


def test_the_document_lists_the_sheets_left(service, story):
    document = next(text for name, text in files(service, story, "document").items() if name.endswith(".md"))
    assert "## Fiches à faire" in document and "« Alice », vu dans 2 scènes : pas encore de fiche." in document
