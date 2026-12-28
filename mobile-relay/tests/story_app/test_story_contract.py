"""What the agent receives and what is kept of its answer (SPEC-ecriture-hermes §3.5, §4, §5.1)."""
import json
from pathlib import Path

import pytest
from story import contract
from story.store import StoryStore

HERE = Path(__file__).parent
OBSERVED = json.loads((HERE / "observed_answers.json").read_text())["answers"]


@pytest.fixture
def store(tmp_path):
    return StoryStore(str(tmp_path / "stories.db"))


def story_with(store, title, *, secret="", **values):
    story = store.insert("story", {"title": title, **values})["id"]
    with store.change(story) as change:
        change.insert("entry", {"story_id": story, "kind": "character", "content": f"Alice {secret}", "origin": "person"})
        change.insert("plan_node", {"story_id": story, "title": f"Scène {secret}", "position": 1.0,
                                    "fields": json.dumps({"place": secret}, ensure_ascii=False)})
        change.insert("proposal", {"story_id": story, "kind": "rule", "content": f"Règle {secret}"})
    store.insert("turn", {"story_id": story, "author": "person", "text": f"Dit {secret}", "status": "answered"})
    drop = store.insert("idea_drop", {"raw_text": f"Idée {secret}", "source": "text"})["id"]
    with store.change(story) as change:
        change.update("idea_drop", drop, {"story_id": story})
    return story


def answer(**values):
    return json.dumps({"reply": "Oui.", "question": "Et après ?", "leads": [], "notes": [], "proposals": [],
                       "warnings": [], "core_ready": False, "format_advice": None, **values}, ensure_ascii=False)


def test_a_request_holds_one_notebook_and_nothing_of_the_others(store):
    one = story_with(store, "Le répondeur", secret="ROUGE")
    story_with(store, "Train de nuit", secret="BLEU")
    store.insert("idea_drop", {"raw_text": "Idée VERTE jamais rangée", "source": "text"})
    request = json.dumps(contract.build_request(store, one, "Alice sait quoi ?"), ensure_ascii=False)
    assert request.count("ROUGE") == 6
    assert "BLEU" not in request and "Train de nuit" not in request and "VERTE" not in request


def test_a_request_never_asks_the_gateway_to_remember(store):
    request = contract.build_request(store, story_with(store, "A"), "x")
    assert request["store"] is False
    assert not {"conversation", "previous_response_id", "model"} & set(request)
    assert contract.build_request(store, story_with(store, "B"), "x", model="gpt-6-sol")["model"] == "gpt-6-sol"


def test_the_stage_follows_the_story(store):
    def stage(**values):
        request = contract.build_request(store, story_with(store, "A", **values), "x")
        return json.loads(request["input"][0]["content"][0]["text"])["etape"]
    assert stage() == "core"
    assert stage(core_ready=1) == "format"
    assert stage(core_ready=1, format="film") == "plan"
    assert stage(format="film") == "plan"


def test_archived_scenes_and_settled_proposals_are_not_sent(store):
    story = story_with(store, "A", secret="ICI")
    with store.change(story) as change:
        change.update("plan_node", store.rows("plan_node", story_id=story)[0]["id"], {"archived": 1})
        change.update("proposal", store.rows("proposal", story_id=story)[0]["id"], {"status": "rejected"})
    data = json.loads(contract.build_request(store, story, "x")["input"][0]["content"][0]["text"])
    assert data["carnet"]["scenes"] == [] and data["propositions_en_attente"] == []


def test_the_method_is_the_skill_of_the_profile():
    skill = HERE.parents[2] / "hermes-profiles/ecrivain/skills/atelier-histoire/SKILL.md"
    if not skill.exists():
        pytest.skip("relay tested without the rest of the repository")
    assert contract.METHOD.strip() == skill.read_text().split("---", 2)[2].strip()


@pytest.mark.parametrize("observed", OBSERVED, ids=lambda o: f"{o['story']}-{o['stage']}")
def test_the_answers_observed_on_the_real_profile_are_readable(observed):
    parsed = contract.read_answer(json.dumps(observed["answer"], ensure_ascii=False))
    assert parsed.question == observed["answer"]["question"]
    assert len(parsed.proposals) == len(observed["answer"]["proposals"])


def test_text_around_the_object_is_ignored():
    assert contract.read_answer("Voici :\n```json\n" + answer() + "\n```\nVoilà {").question == "Et après ?"


@pytest.mark.parametrize("text", ["", "Désolé, erreur 500", "{", "[]", '{"reply": "x"}', answer(question=""),
                                  answer(notes=[{"kind": "secret", "content": "x", "quote": "x"}]),
                                  answer(proposals=[{"kind": "scene", "content": "x", "scene": None}])])
def test_an_unusable_answer_is_refused_whole(text):
    with pytest.raises(contract.Unreadable) as refused:
        contract.read_answer(text)
    assert "500" not in str(refused.value)  # never the model's words: they end up in logs


def test_the_question_is_not_said_twice():
    parsed = contract.read_answer(answer(reply="Elle attend. Et après ?", question="Et après ?"))
    assert parsed.reply == "Elle attend."


SAID = ["Alice, elle reçoit sur son répondeur des messages d’un vieux monsieur", "peut-être qu'il l'appelle pas"]


@pytest.mark.parametrize("quote,found", [
    ("elle reçoit sur son répondeur", True),
    ("ELLE REÇOIT, sur son répondeur !", True),
    ("messages d'un vieux monsieur", True),
    ("qu’il l’appelle pas", True),
    ("Alice", True),
    ("elle écoute son répondeur", False),
    ("monsieur peut-être", False),  # two messages glued together
    ("Al", False),  # a piece of a word
    ("", False), ("…", False),
])
def test_a_quote_counts_only_if_the_person_said_those_words(quote, found):
    assert contract.was_said(quote, SAID) is found


def test_an_invention_presented_as_said_becomes_a_proposal():
    """Scenario 3 of the spec (must fail): the agent lies about where the idea comes from."""
    parsed = contract.read_answer(answer(notes=[
        {"kind": "character", "title": "Alice", "content": "Elle reçoit des messages", "quote": "elle reçoit sur son répondeur"},
        {"kind": "decision", "content": "Alice rappelle son père", "quote": "je veux qu'elle rappelle son père"}]))
    notes, moved = contract.split_notes(parsed.notes, SAID)
    assert [n.content for n in notes] == ["Elle reçoit des messages"]
    assert [m.content for m in moved] == ["Alice rappelle son père"]


# ── The gateway cuts every part of a message at 65,536 characters (api_server.py, v1.0.4) ─────────────────────────────

GATEWAY_CUTS_AT = 65_536


def _as_the_gateway_reads_it(request):
    """Each part cut, then joined by a line break: `_normalize_multimodal_content`."""
    return "\n".join(part["text"][:GATEWAY_CUTS_AT] for part in request["input"][0]["content"])


def test_a_long_story_reaches_the_agent_whole_with_the_message(tmp_path):
    store = StoryStore(str(tmp_path / "long.db"))
    story = store.insert("story", {"title": "Longue", "format": "game", "core_ready": 1})["id"]
    for n in range(90):
        store.insert("plan_node", {"story_id": story, "position": n, "title": f"Scène {n}", "fields": json.dumps(
            {"summary": 'Elle dit : "un", "deux", "trois". ' * 60, "who": ["Alice", "Bob"]}, ensure_ascii=False)})
    request = contract.build_request(store, story, "Une lueur orange")
    assert len(request["input"][0]["content"]) > 2
    data = json.loads(_as_the_gateway_reads_it(request))
    assert data["message"] == "Une lueur orange"
    assert [scene["summary"] for scene in data["carnet"]["scenes"]] == ['Elle dit : "un", "deux", "trois". ' * 60] * 90


def test_a_text_without_a_good_place_to_cut_is_still_sent_whole():
    text = json.dumps({"message": "a" * 150_000})
    parts = contract.parts_of(text)
    assert "".join(parts) == text and max(map(len, parts)) <= GATEWAY_CUTS_AT


def test_a_short_story_is_sent_in_one_part():
    assert contract.parts_of('{"message": "oui"}') == ['{"message": "oui"}']
