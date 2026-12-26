"""A story taken out of the app, for the tool it will be developed with (SPEC-ecriture-hermes §3.8)."""
import base64
import io
import json
import zipfile

import pytest
from story import export
from story.service import Invalid, StoryService
from story.store import NotFound, StoryStore

FULL = {"place": "Quai", "who": ["Alice", "Le chef"], "wants": "Partir", "changes": "Un siège vide", "summary": "Elle attend."}


@pytest.fixture
def service(tmp_path):
    return StoryService(StoryStore(str(tmp_path / "s.db")), lambda request: "", start=lambda job: job())


@pytest.fixture
def story(service):
    drop = service.drop("un train de nuit", "text", None)["id"]
    story = service.file_drop(drop, None)["story_id"]
    service.update_story(story, {"title": "Le train : « nuit » / jour", "format": "game"})
    service.save_entry(story, None, {"kind": "rule", "title": "Gares", "content": "Un voyageur descend.", "certainty": "maybe"})
    service.save_scene(story, None, {"title": "Le quai [nord]", **FULL, "choices": [
        {"label": "Monter -> vite", "to": "le quai [NORD]"}, {"label": "Fuir", "to": "Le wagon"}, {"label": "Rester", "to": "Nulle part"}]})
    service.save_scene(story, None, {"title": "Le wagon", **FULL, "summary": ":: rien\nelle dort", "act": 2, "sequence": "Nuit"})
    return story


def files(service, story, support):
    made = service.export(story, support)
    with zipfile.ZipFile(io.BytesIO(base64.b64decode(made["data"]))) as archive:
        assert archive.testzip() is None
        return made["name"], {name: archive.read(name).decode() for name in archive.namelist()}


@pytest.mark.parametrize("support,expected", [
    ("unity", ["Assets/Atelier/Resources/story.json", "Assets/Atelier/Story.cs"]), ("godot", ["story.json"]),
    ("web", ["story.json"]), ("twine", ["story.twee"]), ("document", [])])
def test_each_support_gets_its_files_and_the_document(service, story, support, expected):
    name, found = files(service, story, support)
    assert name == f"le-train-nuit-jour-{support}.zip"
    assert sorted(found) == sorted([*expected, "le-train-nuit-jour.md", "LISEZ-MOI.txt"])


def test_the_data_links_scenes_by_id_and_holds_no_null(service, story):
    text = files(service, story, "unity")[1]["Assets/Atelier/Resources/story.json"]
    data = json.loads(text)
    quay, coach = data["scenes"]
    assert "null" not in text
    assert (data["title"], data["format"], data["start"], data["complete"]) == ("Le train : « nuit » / jour", "game", quay["id"], False)
    assert [c["toId"] for c in quay["choices"]] == [quay["id"], coach["id"], ""]
    assert quay["choices"][2]["toTitle"] == "Nulle part"
    assert (quay["isEnding"], coach["isEnding"], quay["act"], coach["act"], coach["sequence"]) == (False, True, 0, 2, "Nuit")
    assert data["elements"] == [{"kind": "rule", "title": "Gares", "content": "Un voyageur descend.", "certain": False, "fromAgent": False}]


def test_the_document_reads_whole_and_says_what_is_left(service, story):
    text = files(service, story, "document")[1]["le-train-nuit-jour.md"]
    for expected in ("# Le train : « nuit » / jour", "Un voyageur descend. (à confirmer)", "### 1. Le quai [nord]", "Alice, Le chef",
                     "Fuir → **Le wagon**", "Rester → **Nulle part** (scène à écrire)", "« Nulle part » n'existe pas encore", "Fin de l'histoire",
                     "un train de nuit"):
        assert expected in text


def test_twine_names_are_safe_and_unique(service, story):
    service.save_scene(story, None, {"title": "Le wagon", **FULL})
    text = files(service, story, "twine")[1]["story.twee"]
    assert [line for line in text.splitlines() if line.startswith("::")] == [
        ":: StoryTitle", ":: StoryData", ":: Le quai nord", ":: Le wagon", ":: Le wagon (2)"]
    assert "[[Monter vite->Le quai nord]]" in text and "[[Fuir->Le wagon]]" in text and "[[Rester->Nulle part]]" in text
    assert '"start": "Le quai nord"' in text


def test_only_known_supports_and_stories(service, story):
    with pytest.raises(Invalid):
        service.export(story, "../x")
    with pytest.raises(NotFound):
        service.export("ailleurs", "unity")


def test_an_empty_story_is_exported_too(service):
    story = service.file_drop(service.drop("…", "text", None)["id"], None)["story_id"]
    for support in export.SUPPORTS:
        name, found = files(service, story, support)
        assert name == f"histoire-{support}.zip" and "histoire.md" in found
