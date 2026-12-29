"""What the person can do in Atelier (SPEC-ecriture-hermes §3). The agent only answers; every decision is here."""
import json
import logging
import sqlite3
import uuid
from concurrent.futures import ThreadPoolExecutor
from typing import Callable, Optional

from story import contract
from story.details import DETAILS
from story.export import SUPPORTS, export
from story.gateway import AgentUnreachable
from story.progress import progress_of
from story.store import ENTRY_KINDS, FORMATS, MAX_SCENES, STATES, Change, NotFound, StoryStore
from story.text import normalise

logger = logging.getLogger("story")
MAX_TEXT = 20_000
_SCENE_TEXTS = ("summary", "place", "wants", "changes", "sequence", "notes", *DETAILS)
_EMPTY_SCENE = {**dict.fromkeys(_SCENE_TEXTS, ""), "who": [], "act": None, "choices": []}
_STORY_FIELDS = {"title", "pitch", "state", "format", "target"}


class Invalid(ValueError):
    """The request makes no sense as it is; the message says why and never quotes the content."""


class Busy(Exception):
    """The agent is already answering in this story."""


def _text(value, name: str, *, required: bool = True, limit: int = MAX_TEXT) -> str:
    if not isinstance(value, str) or len(value) > limit or (required and not value.strip()):
        raise Invalid(f"{name}: text of {limit} characters at most expected")
    return value


def _title_from(text: str) -> str:
    line = " ".join(text.split())
    line = line[:1].upper() + line[1:]
    return line if len(line) <= 45 else line[:45].rsplit(" ", 1)[0].rstrip(" ,;:.") + "…"


class StoryService:
    def __init__(self, store: StoryStore, ask: Callable[[dict], str], model: Optional[str] = None,
                 start: Optional[Callable] = None):
        self.store = store
        self._ask, self._model = ask, model
        self._start = start or ThreadPoolExecutor(max_workers=3, thread_name_prefix="story").submit

    # ── Ideas ────────────────────────────────────────────────────────────────

    def drop(self, text: str, source: str, client_id: Optional[str]) -> dict:
        """Keeps an idea exactly as given; the same `client_id` sent again changes nothing."""
        _text(text, "text")
        if source not in ("text", "voice"):
            raise Invalid("source: text or voice expected")
        try:
            return self.store.insert("idea_drop", {"raw_text": text, "source": source, "client_id": client_id})
        except sqlite3.IntegrityError:
            return self.store.rows("idea_drop", client_id=client_id)[0]

    def inbox(self) -> list[dict]:
        return self.store.rows("idea_drop", story_id=None)

    def file_drop(self, drop_id: str, story_id: Optional[str]) -> dict:
        """Puts an idea in a story, or opens a story from it. Only the person calls this."""
        drop = self.store.get("idea_drop", drop_id)
        if drop is None:
            raise NotFound("idea_drop")
        if drop["story_id"] is not None:
            raise Invalid("this idea is already in a story")
        new = story_id is None
        story_id = uuid.uuid4().hex if new else self._story(story_id)["id"]
        with self.store.change(story_id) as change:
            if new:  # out of the undo: by then the story may hold a discussion
                text = drop["raw_text"]
                mark = change.conn.execute("SELECT COALESCE(MAX(mark), -1) + 1 FROM story").fetchone()[0]
                change.insert("story", {"id": story_id, "title": _title_from(text), "pitch": text[:300],
                                        "state": "active", "mark": mark}, logged=False)
            change.update("idea_drop", drop_id, {"story_id": story_id})
        return {"story_id": story_id, "change_group": change.group}

    # ── Stories ──────────────────────────────────────────────────────────────

    def stories(self) -> list[dict]:
        """Every story with what waits in it, the last one worked on first."""
        result = []
        for story in self.store.rows("story"):
            turns = self.store.rows("turn", story_id=story["id"])
            question = next((t["question"] for t in reversed(turns) if t["author"] == "agent"), None)
            result.append({**_story_view(story), "question": question, "progress_line": self._progress_line(story),
                           "touched_at": max([story["updated_at"]] + [t["created_at"] for t in turns[-1:]])})
        return sorted(result, key=lambda item: item["touched_at"], reverse=True)

    def notebook(self, story_id: str) -> dict:
        """Everything of one story at one moment, as the app shows it."""
        with self.store.snapshot():
            return self._notebook(story_id)

    def _notebook(self, story_id: str) -> dict:
        story = self._story(story_id)
        entries = [{k: e[k] for k in ("id", "kind", "title", "content", "certainty", "origin", "quote")}
                   for e in self.store.rows("entry", story_id=story_id)]
        scenes = [_scene_view(node) for node in self.store.rows("plan_node", story_id=story_id, archived=0)]
        return {"story": _story_view(story), "entries": entries, "scenes": scenes,
                "progress": progress_of(story, entries, scenes),
                "proposals": [self._proposal_view(p, entries, scenes)
                              for p in self.store.rows("proposal", story_id=story_id, status="open")],
                "turns": [_turn_view(t) for t in self.store.rows("turn", story_id=story_id)],
                "ideas": [{"id": d["id"], "text": d["raw_text"], "created_at": d["created_at"]}
                          for d in self.store.rows("idea_drop", story_id=story_id)]}

    def export(self, story_id: str, support: str) -> dict:
        """The story as files for the tool it will be developed with, finished or not."""
        if support not in SUPPORTS:
            raise Invalid("support: one of " + ", ".join(SUPPORTS))
        return export(self.notebook(story_id), support)

    def update_story(self, story_id: str, values: dict) -> dict:
        """Renames, pauses, finishes, or chooses the format. A new format archives the plan of the old one (§3.3)."""
        if not isinstance(values, dict) or not values or not set(values) <= _STORY_FIELDS:
            raise Invalid("only title, pitch, state, format and target can be set")
        if "title" in values:
            _text(values["title"], "title", limit=200)
        if "pitch" in values:
            _text(values["pitch"], "pitch", required=False, limit=1000)
        if "state" in values and values["state"] not in STATES:
            raise Invalid("unknown state")
        if "format" in values and values["format"] not in FORMATS:
            raise Invalid("unknown format")
        target = values.get("target")
        if target is not None and (type(target) is not int or not 1 <= target <= MAX_SCENES):
            raise Invalid(f"target: a number of scenes up to {MAX_SCENES} expected")
        self._story(story_id)
        with self.store.change(story_id) as change:
            previous = change.get("story", story_id)["format"]
            if "format" in values and values["format"] != previous:
                values = {"target": None, **values}  # a size makes sense for one format
                for node in _live(change, "plan_node", story_id, "archived = 0"):
                    change.update("plan_node", node["id"], {"archived": 1})
                for proposal in _live(change, "proposal", story_id, "status = 'open' AND kind = 'scene'"):
                    change.update("proposal", proposal["id"], {"status": "rejected"})
            change.update("story", story_id, values)
        return {"change_group": change.group}

    def delete_story(self, story_id: str) -> None:
        self.store.delete_story(story_id)

    def undo(self, story_id: str, group: str) -> None:
        self.store.undo(group, story_id)

    # ── The discussion ───────────────────────────────────────────────────────

    def say(self, story_id: str, text: str, client_id: Optional[str]) -> dict:
        """Saves the message, then asks the agent in the background. An empty text means: carry on."""
        _text(text, "text", required=False)
        self._story(story_id)
        try:
            turn = self.store.insert("turn", {"story_id": story_id, "client_id": client_id, "author": "person",
                                              "text": text, "status": "pending"})
        except sqlite3.IntegrityError:
            known = self.store.rows("turn", client_id=client_id) if client_id else []
            if not known:
                raise Busy() from None
            if known[0]["story_id"] != story_id:
                raise Invalid("client_id already used") from None
            return _turn_view(known[0])
        self._start(lambda: self._answer(story_id, turn["id"]))
        return _turn_view(turn)

    def retry(self, story_id: str, turn_id: str) -> dict:
        with self.store.change(story_id, logged=False) as change:
            turn = change.get("turn", turn_id)
            if turn["status"] != "failed":
                raise Invalid("only a failed message can be sent again")
            try:
                turn = change.update("turn", turn_id, {"status": "pending", "error_code": None})
            except sqlite3.IntegrityError:
                raise Busy() from None
        self._start(lambda: self._answer(story_id, turn_id))
        return _turn_view(turn)

    def recover(self) -> None:
        """At start: what was being answered when the relay stopped can be sent again."""
        for turn in self.store.rows("turn", status="pending"):
            self._fail(turn["story_id"], turn["id"], "AGENT_INTERRUPTED")

    def _answer(self, story_id: str, turn_id: str) -> None:
        try:
            answer = self._ask_agent(story_id, turn_id)
            self._keep(story_id, turn_id, answer)
        except NotFound:
            logger.info("event=story_turn outcome=story_deleted")
        except contract.Unreadable as error:
            self._fail(story_id, turn_id, "AGENT_UNREADABLE", str(error))
        except AgentUnreachable as error:
            self._fail(story_id, turn_id, "AGENT_UNREACHABLE", str(error))
        except Exception as error:  # a message must never stay pending for ever
            self._fail(story_id, turn_id, "AGENT_INTERRUPTED", type(error).__name__)

    def _ask_agent(self, story_id: str, turn_id: str) -> contract.Answer:
        turn = self.store.get("turn", turn_id)
        if turn is None:
            raise NotFound("turn")
        with self.store.snapshot():
            request = contract.build_request(self.store, story_id, turn["text"], self._model)
        try:
            return contract.read_answer(self._ask(request))
        except contract.Unreadable as error:
            logger.warning("event=story_answer_unreadable attempt=1 detail=%s", error)
            return contract.read_answer(self._ask(request))

    def _keep(self, story_id: str, turn_id: str, answer: contract.Answer) -> None:
        said = [t["text"] for t in self.store.rows("turn", story_id=story_id, author="person")]
        said += [d["raw_text"] for d in self.store.rows("idea_drop", story_id=story_id)]
        notes, moved = contract.split_notes(answer.notes, said)
        with self.store.snapshot():
            shown = contract.titles_shown(self.store, story_id, self.store.get("turn", turn_id)["text"])
        details = [d for d in answer.details if d.field in DETAILS and d.content.strip()]
        advice = answer.format_advice
        advised = contract.advised_format(advice.format) if advice else None
        with self.store.change(story_id) as change:
            change.update("turn", turn_id, {"status": "answered", "error_code": None}, logged=False)
            noted = [change.insert("entry", {
                "story_id": story_id, "kind": note.kind, "title": note.title or "", "content": note.content,
                "certainty": note.certainty, "origin": "person", "quote": note.quote})["id"] for note in notes]
            described, added = self._describe(change, story_id, details, answer.proposals, said, shown)
            reply = change.insert("turn", {
                "story_id": story_id, "author": "agent", "text": answer.reply, "status": "answered",
                "question": answer.question, "leads": json.dumps(answer.leads, ensure_ascii=False),
                "warnings": json.dumps(answer.warnings, ensure_ascii=False),
                "advice": json.dumps({"format": advised, "why": advice.why, "second": contract.advised_format(advice.second),
                                      "why_second": advice.why_second,
                                      "size": advice.size, "size_second": advice.size_second}, ensure_ascii=False) if advised else None,
                "noted_group": change.group if notes or described else None,
                "noted": json.dumps([*noted, *described], ensure_ascii=False)}, logged=False)
            for position, proposal in enumerate([*answer.proposals, *moved]):
                change.insert("proposal", {
                    "story_id": story_id, "turn_id": reply["id"], "kind": proposal.kind, "title": proposal.title or "",
                    "content": proposal.content, "scene": proposal.scene.model_dump_json() if proposal.scene else None,
                    "replaces": proposal.replaces, "after": proposal.after, "position": position}, logged=False)
            for position, values in enumerate(added, len(answer.proposals) + len(moved)):
                change.insert("proposal", {"story_id": story_id, "turn_id": reply["id"], "kind": "scene",
                                           "position": position, **values}, logged=False)
            if answer.core_ready and not change.get("story", story_id)["core_ready"]:
                change.update("story", story_id, {"core_ready": 1}, logged=False)
        logger.info("event=story_turn outcome=ok notes=%d moved=%d proposals=%d described=%d added=%d",
                    len(notes), len(moved), len(answer.proposals), len(described), len(added))

    @staticmethod
    def _describe(change: Change, story_id: str, details: list, proposals: list, said: list[str],
                  shown: set[str]) -> tuple[list[dict], list[dict]]:
        """Writes what the person said of the scenes; what the agent adds becomes one proposal per scene.

        So does what would replace a box the agent was not shown: the person sees what was there before."""
        nodes, told, added = _live(change, "plan_node", story_id, "archived = 0"), {}, {}
        for detail in details:
            node = _find(nodes, "title", detail.scene)
            if node is not None:
                blind = node["title"] not in shown and json.loads(node["fields"]).get(detail.field)
                group = told if contract.was_said(detail.quote, said) and not blind else added
                group.setdefault(node["id"], (node, {}))[1][detail.field] = detail.content.strip()
                continue
            for proposal in proposals:  # a scene of the same answer: its description goes with it
                if proposal.scene and normalise(proposal.scene.title) == normalise(detail.scene):
                    setattr(proposal.scene, detail.field, detail.content.strip())
        described = []
        for node, values in told.values():
            change.update("plan_node", node["id"], {"fields": json.dumps({**json.loads(node["fields"]), **values}, ensure_ascii=False)})
            described += [{"scene": node["title"], "field": name, "content": text} for name, text in values.items()]
        return described, [{
            "content": "\n".join(f"{DETAILS[name]} : {values[name]}" for name in DETAILS if name in values), "replaces": node["title"],
            "scene": json.dumps({"title": node["title"], "details_only": True, "scene_id": node["id"], **values}, ensure_ascii=False),
        } for node, values in added.values()]

    def _fail(self, story_id: str, turn_id: str, code: str, detail: str = "") -> None:
        logger.warning("event=story_turn outcome=%s detail=%s", code, detail)
        try:
            with self.store.change(story_id, logged=False) as change:
                change.update("turn", turn_id, {"status": "failed", "error_code": code})
        except NotFound:
            pass

    # ── Decisions on the notebook ────────────────────────────────────────────

    def decide(self, story_id: str, proposal_id: str, accepted: bool, edits: Optional[dict] = None) -> dict:
        """Keeps a proposal, as it is or edited, or throws it away. A revision takes the place of what it revises."""
        self._story(story_id)
        with self.store.change(story_id) as change:
            proposal = change.get("proposal", proposal_id)
            if proposal["status"] != "open":
                raise Invalid("already decided")
            change.update("proposal", proposal_id, {"status": "accepted" if accepted else "rejected"})
            if accepted and proposal["kind"] == "scene":
                self._accept_scene(change, story_id, proposal, edits or {})
            elif accepted:
                self._accept_entry(change, story_id, proposal, edits or {})
        return {"change_group": change.group}

    @staticmethod
    def _accept_entry(change: Change, story_id: str, proposal: dict, edits: dict) -> None:
        values = {"title": proposal["title"], "content": proposal["content"], **_entry_values(edits)}
        values |= {"origin": "agent_accepted", "quote": "", "certainty": "sure"}
        old = _find(_live(change, "entry", story_id), "content", proposal["replaces"])
        if old:
            change.update("entry", old["id"], values)
        else:
            change.insert("entry", {"story_id": story_id, "kind": proposal["kind"], **values})

    @staticmethod
    def _accept_scene(change: Change, story_id: str, proposal: dict, edits: dict) -> None:
        scene = json.loads(proposal["scene"])
        if scene.get("details_only"):
            if not set(edits) <= set(DETAILS):
                raise Invalid("only the description can be changed")
            node = change.get("plan_node", scene["scene_id"])
            values = {**{name: scene[name] for name in DETAILS if name in scene}, **edits}
            fields = _scene_values({"title": node["title"], **values}, json.loads(node["fields"]))[1]
            change.update("plan_node", node["id"], {"fields": json.dumps(fields, ensure_ascii=False)})
            return
        proposed = {"title": scene.pop("title"), "summary": proposal["content"],
                    **{k: v for k, v in scene.items() if v is not None}}
        scenes = _live(change, "plan_node", story_id, "archived = 0")
        old = _find(scenes, "title", proposal["replaces"])
        if old:  # what the new version does not speak of is kept
            before = json.loads(old["fields"])
            proposed |= {k: before[k] for k in ("notes", *DETAILS) if before.get(k) and not proposed.get(k)}
        title, fields = _scene_values({**proposed, **edits}, _EMPTY_SCENE)
        values = {"title": title, "fields": json.dumps(fields, ensure_ascii=False), "origin": "agent_accepted"}
        if old:
            change.update("plan_node", old["id"], values)
            _relink(change, story_id, old["title"], title)
        else:
            change.insert("plan_node", {"story_id": story_id, "position": _position(scenes, proposal["after"]), **values})

    def save_entry(self, story_id: str, entry_id: Optional[str], values: dict) -> dict:
        """The person writes or corrects an element of the notebook: from then on it is theirs."""
        kind = values.get("kind") if isinstance(values, dict) else None
        cleaned = _entry_values({k: v for k, v in values.items() if k != "kind"})
        self._story(story_id)
        with self.store.change(story_id) as change:
            if entry_id is None:
                if kind not in ENTRY_KINDS or "content" not in cleaned:
                    raise Invalid("kind and content are needed")
                entry = change.insert("entry", {"story_id": story_id, "kind": kind, "origin": "person", **cleaned})
            else:
                if kind is not None or not cleaned:
                    raise Invalid("only title, content and certainty can be changed")
                entry = change.update("entry", entry_id, {"origin": "person", **cleaned})
        return {"id": entry["id"], "change_group": change.group}

    def save_scene(self, story_id: str, scene_id: Optional[str], values: dict) -> dict:
        self._story(story_id)
        with self.store.change(story_id) as change:
            if scene_id is None:
                title, fields = _scene_values(values, _EMPTY_SCENE)
                node = change.insert("plan_node", {
                    "story_id": story_id, "title": title, "fields": json.dumps(fields, ensure_ascii=False),
                    "position": _position(_live(change, "plan_node", story_id, "archived = 0"), None)})
            else:
                old = change.get("plan_node", scene_id)
                title, fields = _scene_values({"title": old["title"], **values}, json.loads(old["fields"]))
                node = change.update("plan_node", scene_id, {"title": title, "fields": json.dumps(fields, ensure_ascii=False)})
                _relink(change, story_id, old["title"], title)
        return {"id": node["id"], "change_group": change.group}

    def link(self, story_id: str, to: str, scene_id: str) -> dict:
        """The paths of a game that lead to `to`, a scene that does not exist, now lead to an existing one."""
        _text(to, "to", limit=300)
        self._story(story_id)
        with self.store.change(story_id) as change:
            scene = change.get("plan_node", scene_id)
            if scene["archived"] or _find(_live(change, "plan_node", story_id, "archived = 0"), "title", to):
                raise Invalid("only missing scenes can be replaced, by a scene of the plan")
            if not _relink(change, story_id, to, scene["title"]):
                raise Invalid("no path leads there")
        return {"change_group": change.group}

    def reorder(self, story_id: str, scene_ids: list) -> dict:
        self._story(story_id)
        with self.store.change(story_id) as change:
            scenes = {node["id"]: node for node in _live(change, "plan_node", story_id, "archived = 0")}
            if (not isinstance(scene_ids, list) or not all(isinstance(i, str) for i in scene_ids)
                    or sorted(scene_ids) != sorted(scenes)):
                raise Invalid("every scene of the plan is expected, once")
            for position, scene_id in enumerate(scene_ids, 1):
                if scenes[scene_id]["position"] != position:
                    change.update("plan_node", scene_id, {"position": float(position)})
        return {"change_group": change.group}

    def remove(self, story_id: str, entity: str, entity_id: str) -> dict:
        self._story(story_id)
        with self.store.change(story_id) as change:
            change.delete(entity, entity_id)
        return {"change_group": change.group}

    # ── Views ────────────────────────────────────────────────────────────────

    def _progress_line(self, story: dict) -> str:
        scenes = [_scene_view(node) for node in self.store.rows("plan_node", story_id=story["id"], archived=0)]
        return progress_of(story, self.store.rows("entry", story_id=story["id"]), scenes)["line"]

    def _story(self, story_id: str) -> dict:
        story = self.store.get("story", story_id)
        if story is None:
            raise NotFound("story")
        return story

    @staticmethod
    def _proposal_view(proposal: dict, entries: list, scenes: list) -> dict:
        among, name = (scenes, "title") if proposal["kind"] == "scene" else (entries, "content")
        return {**{k: proposal[k] for k in ("id", "turn_id", "kind", "title", "content")},
                "scene": json.loads(proposal["scene"]) if proposal["scene"] else None,
                "before": _find(among, name, proposal["replaces"])}


def _live(change: Change, entity: str, story_id: str, condition: str = "1") -> list[dict]:
    order = "position, created_at, rowid" if entity == "plan_node" else "created_at, rowid"
    found = change.conn.execute(f"SELECT * FROM {entity} WHERE story_id = ? AND {condition} ORDER BY {order}", (story_id,))
    return [dict(row) for row in found]


def _find(rows: list, name: str, wanted: Optional[str]) -> Optional[dict]:
    """The agent names what it revises by its title or its text, not by an id it would have to copy."""
    key = normalise(wanted or "")
    return next((row for row in rows if key and normalise(row[name]) == key), None)


def _relink(change: Change, story_id: str, old: str, new: str) -> int:
    """A choice names the scene it leads to by its title: when the title changes, the choices follow."""
    key, changed = normalise(old), 0
    nodes = _live(change, "plan_node", story_id, "archived = 0")
    if key == normalise(new) or _find(nodes, "title", old):  # another scene may have the old title
        return 0
    for node in nodes:
        fields = json.loads(node["fields"])
        followed = [{**c, "to": new} if normalise(c["to"]) == key else c for c in fields.get("choices", [])]
        if followed != fields.get("choices", []):
            change.update("plan_node", node["id"], {"fields": json.dumps({**fields, "choices": followed}, ensure_ascii=False)})
            changed += 1
    return changed


def _position(scenes: list, after: Optional[str]) -> float:
    previous = _find(scenes, "title", after)
    if previous is None:
        return (scenes[-1]["position"] if scenes else 0.0) + 1.0
    following = scenes.index(previous) + 1
    end = scenes[following]["position"] if following < len(scenes) else previous["position"] + 2.0
    return (previous["position"] + end) / 2


def _entry_values(values: dict) -> dict:
    if not isinstance(values, dict) or not set(values) <= {"title", "content", "certainty"}:
        raise Invalid("only title, content and certainty can be set")
    if "title" in values:
        _text(values["title"], "title", required=False, limit=200)
    if "content" in values:
        _text(values["content"], "content")
    if values.get("certainty", "sure") not in ("sure", "maybe"):
        raise Invalid("certainty: sure or maybe expected")
    return dict(values)


def _scene_values(values: dict, base: dict) -> tuple[str, dict]:
    """The scene's title, and its fields over `base`."""
    if not isinstance(values, dict) or not set(values) <= {"title", *_EMPTY_SCENE}:
        raise Invalid("unknown scene field")
    title = _text(values.get("title"), "title", limit=200)
    for name in _SCENE_TEXTS:
        if name in values:
            _text(values[name], name, required=False)
    who, act, choices = values.get("who", []), values.get("act"), values.get("choices", [])
    if not isinstance(who, list) or len(who) > 30 or not all(isinstance(name, str) and len(name) <= 200 for name in who):
        raise Invalid("who: a list of names expected")
    if act is not None and (type(act) is not int or act not in (1, 2, 3)):
        raise Invalid("act: 1, 2 or 3 expected")
    if not isinstance(choices, list) or len(choices) > 12 or not all(
            isinstance(c, dict) and set(c) == {"label", "to"} and all(isinstance(v, str) and len(v) <= 300 for v in c.values())
            for c in choices):
        raise Invalid("choices: a list of label and to expected")
    return title, {**base, **{k: v for k, v in values.items() if k != "title"}}


def _story_view(story: dict) -> dict:
    return {**{k: story[k] for k in ("id", "title", "pitch", "state", "format", "mark", "target", "created_at")},
            "core_ready": bool(story["core_ready"])}


def _scene_view(node: dict) -> dict:
    return {"id": node["id"], "title": node["title"], "origin": node["origin"], **_EMPTY_SCENE, **json.loads(node["fields"])}


def _turn_view(turn: dict) -> dict:
    """`noted` holds the ids of the elements noted, and what was written in the scenes."""
    noted = json.loads(turn["noted"])
    return {**{k: turn[k] for k in ("id", "author", "text", "status", "error_code", "question", "noted_group", "created_at")},
            "leads": json.loads(turn["leads"]), "noted": [item for item in noted if isinstance(item, str)],
            "noted_details": [f"« {item['scene']} » · {DETAILS[item['field']]} : {item['content']}" for item in noted if isinstance(item, dict)],
            "warnings": json.loads(turn["warnings"]),
            "advice": json.loads(turn["advice"]) if turn["advice"] else None}
