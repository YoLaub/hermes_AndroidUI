"""A message to the agent, and what the person does with the answer (SPEC-ecriture-hermes §3, §6)."""
import json
import threading

import pytest
from story import service as service_module
from story.gateway import AgentUnreachable, HermesGateway
from story.service import Busy, Invalid, StoryService
from story.store import NotFound, StoryStore, UndoRefused

SCENE = {"title": "Sans un mot", "place": "Le quai", "who": ["Alice"], "wants": "Partir", "changes": "Un siège vide",
         "act": 1, "sequence": "La première gare", "choices": []}


def answer(**values):
    return json.dumps({"reply": "Oui.", "question": "Et après ?", "leads": ["a", "b", "c"], "notes": [], "proposals": [],
                       "warnings": [], "core_ready": False, "format_advice": None, **values}, ensure_ascii=False)


class Agent:
    """Answers from a list; an exception in the list is raised."""

    def __init__(self):
        self.answers, self.requests = [], []

    def __call__(self, request):
        self.requests.append(json.loads(request["input"][0]["content"][0]["text"]))
        result = self.answers.pop(0) if self.answers else answer()
        if isinstance(result, Exception):
            raise result
        return result


@pytest.fixture
def store(tmp_path):
    return StoryStore(str(tmp_path / "stories.db"))


@pytest.fixture
def agent():
    return Agent()


@pytest.fixture
def service(store, agent):
    return StoryService(store, agent, start=lambda job: job())  # the turn runs before say() returns


@pytest.fixture
def story(service):
    drop = service.drop("à chaque gare, quelqu'un doit descendre", "text", "d1")
    return service.file_drop(drop["id"], None)["story_id"]


def propose(service, agent, story, *proposals):
    agent.answers = [answer(proposals=list(proposals))]
    service.say(story, "continue", None)
    return service.notebook(story)["proposals"]


def test_an_idea_sent_twice_is_kept_once(service, store):
    first, again = service.drop("une idée", "voice", "same"), service.drop("une idée", "voice", "same")
    assert first["id"] == again["id"] and len(store.rows("idea_drop")) == 1


def test_filing_opens_a_story_from_the_idea(service, store, story):
    row = store.get("story", story)
    assert (row["title"], row["state"]) == ("À chaque gare, quelqu'un doit descendre", "active")
    assert service.inbox() == []


def test_an_idea_is_filed_once(service, store):
    drop = service.drop("x", "text", None)["id"]
    service.file_drop(drop, None)
    with pytest.raises(Invalid):
        service.file_drop(drop, None)
    assert len(store.rows("story")) == 1


def test_each_story_gets_its_own_lasting_mark(service, store, story):
    others = [service.file_drop(service.drop("x", "text", None)["id"], None)["story_id"] for _ in range(4)]
    store.delete_story(others[0])
    last = service.file_drop(service.drop("x", "text", None)["id"], None)["story_id"]
    assert {s["id"]: s["mark"] for s in service.stories()} == {story: 0, others[1]: 2, others[2]: 3, others[3]: 4, last: 5}


def test_filing_can_be_undone(service, story):
    drop = service.drop("une autre", "text", None)["id"]
    group = service.file_drop(drop, story)["change_group"]
    service.undo(story, group)
    assert [d["id"] for d in service.inbox()] == [drop]


def test_what_the_person_said_is_noted_and_can_be_undone(service, agent, story):
    agent.answers = [answer(notes=[{"kind": "character", "title": "Alice", "content": "Alice choisit", "quote": "c'est elle qui choisit"}])]
    service.say(story, "Alice, c'est elle qui choisit.", "t1")
    book = service.notebook(story)
    assert [(e["content"], e["origin"], e["quote"]) for e in book["entries"]] == [("Alice choisit", "person", "c'est elle qui choisit")]
    last = book["turns"][-1]
    assert (last["author"], last["question"], last["leads"]) == ("agent", "Et après ?", ["a", "b", "c"])
    assert last["noted"] == [book["entries"][0]["id"]]
    service.undo(story, last["noted_group"])
    book = service.notebook(story)
    assert book["entries"] == [] and book["turns"][-1]["question"] == "Et après ?"


def test_an_invention_presented_as_said_stays_a_proposal(service, agent, story):
    """Scenario 3 of the spec."""
    agent.answers = [answer(notes=[{"kind": "decision", "content": "Alice descend", "quote": "je veux qu'Alice descende"}])]
    service.say(story, "je sais pas", None)
    book = service.notebook(story)
    assert book["entries"] == [] and [p["content"] for p in book["proposals"]] == ["Alice descend"]


def test_words_of_an_idea_filed_there_count_as_said(service, agent, story):
    agent.answers = [answer(notes=[{"kind": "rule", "content": "Un départ par gare", "quote": "quelqu'un doit descendre"}])]
    service.say(story, "", None)
    assert len(service.notebook(story)["entries"]) == 1


def test_words_said_in_another_story_do_not_count(service, agent, story):
    other = service.file_drop(service.drop("Alice rappelle son père", "text", None)["id"], None)["story_id"]
    agent.answers = [answer(notes=[{"kind": "core", "content": "x", "quote": "Alice rappelle son père"}])]
    service.say(story, "je sais pas", None)
    assert service.notebook(story)["entries"] == [] and service.notebook(other)["entries"] == []


def test_the_same_message_sent_twice_asks_once(service, agent, story):
    assert service.say(story, "oui", "t1")["id"] == service.say(story, "oui", "t1")["id"]
    assert len(agent.requests) == 1


def test_a_message_id_of_another_story_is_refused(service, story):
    other = service.file_drop(service.drop("x", "text", None)["id"], None)["story_id"]
    service.say(story, "oui", "t1")
    with pytest.raises(Invalid):
        service.say(other, "oui", "t1")


def test_an_unreadable_answer_is_asked_again_once(service, agent, story):
    agent.answers = ["désolé", answer()]
    service.say(story, "oui", None)
    assert len(agent.requests) == 2 and service.notebook(story)["turns"][-1]["author"] == "agent"


@pytest.mark.parametrize("answers,code", [(["désolé", "encore"], "AGENT_UNREADABLE"),
                                          ([AgentUnreachable("down")], "AGENT_UNREACHABLE")])
def test_a_failure_keeps_the_message_and_writes_nothing_else(service, agent, story, answers, code):
    agent.answers = answers
    turn = service.say(story, "Elle descend.", None)
    book = service.notebook(story)
    assert [(t["text"], t["status"], t["error_code"]) for t in book["turns"]] == [("Elle descend.", "failed", code)]
    assert book["entries"] == [] and book["proposals"] == []
    service.retry(story, turn["id"])
    assert [t["status"] for t in service.notebook(story)["turns"]] == ["answered", "answered"]


def test_a_failed_message_is_still_known_later(service, agent, story):
    agent.answers = [AgentUnreachable("down")]
    service.say(story, "Elle descend seule.", None)
    agent.answers = [answer(notes=[{"kind": "core", "content": "Seule", "quote": "elle descend seule"}])]
    service.say(story, "tu disais ?", None)
    assert ["personne", "Elle descend seule."] in agent.requests[-1]["echanges"]
    assert len(service.notebook(story)["entries"]) == 1


def test_only_one_message_at_a_time_per_story(store, agent, story):
    waiting = StoryService(store, agent, start=lambda job: None)
    waiting.say(story, "un", None)
    with pytest.raises(Busy):
        waiting.say(story, "deux", None)


def test_a_message_cut_by_a_restart_can_be_sent_again(store, agent, story):
    turn = StoryService(store, agent, start=lambda job: None).say(story, "un", None)
    after = StoryService(store, agent, start=lambda job: job())
    after.recover()
    assert after.notebook(story)["turns"][-1]["error_code"] == "AGENT_INTERRUPTED"
    after.retry(story, turn["id"])
    assert after.notebook(story)["turns"][-1]["author"] == "agent"


def test_a_story_deleted_during_the_answer_stays_deleted(store, story):
    service = StoryService(store, lambda request: store.delete_story(story) or answer(), start=lambda job: job())
    service.say(story, "oui", None)
    assert store.rows("story") == [] and store.rows("turn") == []


def test_accepting_puts_the_proposal_in_the_notebook(service, agent, story):
    proposal = propose(service, agent, story, {"kind": "rule", "content": "Un seul départ"})[0]
    group = service.decide(story, proposal["id"], True)["change_group"]
    book = service.notebook(story)
    assert [(e["content"], e["origin"]) for e in book["entries"]] == [("Un seul départ", "agent_accepted")]
    assert book["proposals"] == []
    with pytest.raises(Invalid):
        service.decide(story, proposal["id"], True)
    service.undo(story, group)
    book = service.notebook(story)
    assert book["entries"] == [] and len(book["proposals"]) == 1


def test_a_proposal_can_be_edited_or_thrown_away(service, agent, story):
    one, two = propose(service, agent, story, {"kind": "rule", "content": "a"}, {"kind": "rule", "content": "b"})
    service.decide(story, one["id"], True, {"content": "à ma façon"})
    service.decide(story, two["id"], False)
    book = service.notebook(story)
    assert [e["content"] for e in book["entries"]] == ["à ma façon"] and book["proposals"] == []


def test_a_revised_scene_replaces_the_old_one(service, agent, story):
    first = propose(service, agent, story, {"kind": "scene", "content": "Un passager descend.", "scene": SCENE})[0]
    service.decide(story, first["id"], True)
    revised = propose(service, agent, story, {"kind": "scene", "content": "Deux.", "replaces": "sans un mot",
                                              "scene": {**SCENE, "title": "Deux sièges"}})[0]
    assert revised["before"]["title"] == "Sans un mot"
    service.decide(story, revised["id"], True)
    scenes = service.notebook(story)["scenes"]
    assert [(s["title"], s["summary"], s["act"]) for s in scenes] == [("Deux sièges", "Deux.", 1)]


def test_a_scene_takes_its_place_in_the_story(service, agent, story):
    for title, after in (("Un", None), ("Trois", None), ("Deux", "Un")):
        p = propose(service, agent, story, {"kind": "scene", "content": "x", "after": after, "scene": {**SCENE, "title": title}})[0]
        service.decide(story, p["id"], True)
    scenes = service.notebook(story)["scenes"]
    assert [s["title"] for s in scenes] == ["Un", "Deux", "Trois"]
    group = service.reorder(story, [scenes[2]["id"], scenes[0]["id"], scenes[1]["id"]])["change_group"]
    assert [s["title"] for s in service.notebook(story)["scenes"]] == ["Trois", "Un", "Deux"]
    service.undo(story, group)
    assert [s["title"] for s in service.notebook(story)["scenes"]] == ["Un", "Deux", "Trois"]
    with pytest.raises(Invalid):
        service.reorder(story, [scenes[0]["id"]])


def test_the_format_is_chosen_by_the_person_only(service, agent, story):
    agent.answers = [answer(core_ready=True, format_advice={"format": "film", "why": "ça se voit", "second": "série"})]
    service.say(story, "je voyais un film", None)
    book = service.notebook(story)
    assert (book["story"]["format"], book["story"]["core_ready"]) == (None, True)
    assert book["turns"][-1]["advice"] == {"format": "film", "why": "ça se voit", "second": "series", "why_second": None,
                                           "size": None, "size_second": None}
    service.update_story(story, {"format": "short_story"})
    assert service.notebook(story)["story"]["format"] == "short_story"


def test_changing_format_archives_the_plan_and_undo_brings_it_back(service, agent, story):
    service.update_story(story, {"format": "film"})
    p = propose(service, agent, story, {"kind": "scene", "content": "x", "scene": SCENE})[0]
    service.decide(story, p["id"], True)
    propose(service, agent, story, {"kind": "scene", "content": "y", "scene": {**SCENE, "title": "Autre"}})
    group = service.update_story(story, {"format": "short_story"})["change_group"]
    book = service.notebook(story)
    assert book["scenes"] == [] and book["proposals"] == []
    service.undo(story, group)
    assert len(service.notebook(story)["scenes"]) == 1


def test_an_answer_does_not_block_the_undo_of_a_rename(service, agent, story):
    group = service.update_story(story, {"title": "Le quai"})["change_group"]
    agent.answers = [answer(core_ready=True)]
    service.say(story, "oui", None)
    service.undo(story, group)
    row = service.notebook(story)["story"]
    assert row["title"] == "À chaque gare, quelqu'un doit descendre" and row["core_ready"]


@pytest.mark.parametrize("values", [{}, {"format": "poem"}, {"state": "lost"}, {"title": "  "}, {"id": "x"}, {"core_ready": 1}])
def test_a_story_accepts_known_values_only(service, story, values):
    with pytest.raises(Invalid):
        service.update_story(story, values)


def test_the_person_edits_by_hand_without_the_agent(service, agent, story):
    entry = service.save_entry(story, None, {"kind": "rule", "content": "La nuit"})["id"]
    service.save_entry(story, entry, {"content": "Toute la nuit"})
    scene = service.save_scene(story, None, {"title": "Le quai", "place": "Dehors"})["id"]
    group = service.save_scene(story, scene, {"changes": "Elle hésite"})["change_group"]
    book = service.notebook(story)
    assert book["entries"][0]["content"] == "Toute la nuit"
    assert (book["scenes"][0]["place"], book["scenes"][0]["changes"]) == ("Dehors", "Elle hésite")
    service.undo(story, group)
    assert service.notebook(story)["scenes"][0]["changes"] == ""
    service.remove(story, "entry", entry)
    service.remove(story, "plan_node", scene)
    book = service.notebook(story)
    assert book["entries"] == [] and book["scenes"] == [] and agent.requests == []


def test_nothing_is_reached_through_another_story(service, agent, story):
    other = service.file_drop(service.drop("x", "text", None)["id"], None)["story_id"]
    entry = service.save_entry(story, None, {"kind": "rule", "content": "La nuit"})
    proposal = propose(service, agent, story, {"kind": "rule", "content": "x"})[0]
    for call in (lambda: service.save_entry(other, entry["id"], {"content": "x"}),
                 lambda: service.remove(other, "entry", entry["id"]),
                 lambda: service.decide(other, proposal["id"], True),
                 lambda: service.retry(other, service.notebook(story)["turns"][0]["id"])):
        with pytest.raises(NotFound):
            call()
    with pytest.raises(UndoRefused):
        service.undo(other, entry["change_group"])


# The envelope follows the code of the installed gateway (api_server_openai_routes.py, read on 2026-12-24). A real
# answer is still to be recorded once the profile's API is on.
def envelope(status="completed", output=None):
    return {"id": "resp_1", "object": "response", "status": status, "created_at": 1, "model": "m",
            "output": output if output is not None else [
                {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "avant"}]},
                {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "réponse"}]}]}


def gateway(post, url="http://hermes:8642", key="k"):
    return HermesGateway(url, key, post=post)


def test_the_gateway_reads_the_final_text():
    calls = []
    ask = gateway(lambda url, headers, body, timeout: calls.append((url, headers, body)) or (None, envelope()))
    assert ask({"store": False}) == "réponse"
    assert calls == [("http://hermes:8642/v1/responses", {"Authorization": "Bearer k", "Content-Type": "application/json"},
                      {"store": False})]


@pytest.mark.parametrize("payload", [envelope("failed"), envelope("incomplete"), envelope("cancelled"), envelope(output=[]), {}, []])
def test_a_failed_run_is_never_taken_for_an_answer(payload):
    """The gateway puts its error text where the answer goes: only the status tells them apart."""
    with pytest.raises(AgentUnreachable):
        gateway(lambda *_: (None, payload))({})


def test_network_trouble_and_missing_settings_say_unreachable():
    def down(*_):
        raise OSError("no route to http://hermes")
    with pytest.raises(AgentUnreachable):
        gateway(down)({})
    with pytest.raises(AgentUnreachable):
        gateway(lambda *_: envelope(), url="")({})


def test_turns_run_in_the_background(store, story):
    release, asked = threading.Event(), threading.Event()

    def slow(request):
        asked.set()
        release.wait(5)
        return answer()
    service = StoryService(store, slow)
    service.say(story, "oui", None)
    assert asked.wait(5) and service.notebook(story)["turns"][-1]["status"] == "pending"
    release.set()
    for _ in range(200):
        if service.notebook(story)["turns"][-1]["author"] == "agent":
            return
        threading.Event().wait(0.01)
    pytest.fail(f"no answer after the agent replied ({service_module.__name__})")


def test_an_answer_arriving_during_a_read_shows_whole_or_not_at_all(service, agent, store, story, monkeypatch):
    """The app stops asking once a turn is answered: notes missing from that read would stay unseen."""
    agent.answers = [answer(notes=[{"kind": "character", "title": "Alice", "content": "Alice choisit", "quote": "c'est elle"}])]
    writer = threading.Thread(target=lambda: service.say(story, "Alice, c'est elle.", "t1"))
    read = store.rows

    def rows(entity, **equals):
        found = read(entity, **equals)
        if entity == "entry" and threading.current_thread() is not writer and writer.ident is None:
            writer.start()
            writer.join(0.3)
        return found

    monkeypatch.setattr(store, "rows", rows)
    during = service.notebook(story)
    writer.join(5)
    after = service.notebook(story)
    assert (len(during["entries"]), len(during["turns"])) == (0, 0)
    assert (len(after["entries"]), after["turns"][-1]["question"]) == (1, "Et après ?")
