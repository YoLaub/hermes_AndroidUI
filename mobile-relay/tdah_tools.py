"""The TDAH agent's tools on the relay's /mcp endpoint (SPEC-tdah-hermes §5.1).

Only the `tdah` profile may use them. Every write is direct, undoable, and returns a receipt with the
change_group_id. There is no delete tool: abandoning is a state, given with a reason when the agent does it.
Errors use INVALID_ARGUMENTS, PROFILE_DENIED and the TDAH_* codes of the spec only. No tool grants an authorisation
or marks a result verified: those are the person's, in the app. A write made for a mission (mission_id given) is
checked here, not by the agent: without a valid authorisation for its capability nothing is written, the answer is
TDAH_NOT_AUTHORISED and the mission is blocked (spec §5.2).
"""
import json
import os
import re
import sqlite3
from datetime import datetime, timedelta
from typing import Callable, Literal, Optional

from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator, model_validator
from tdah_photos import PhotoStore
from tdah_repeat import INTERVAL, next_occurrence
from tdah_store import (
    CALENDAR_CANCELLED_REASON,
    CALENDAR_CLAIMED_REASON,
    CALENDAR_CREATED_REASON,
    CALENDAR_FAILED_REASON,
    CALENDAR_UNKNOWN_REASON,
    CONFIRMED_REASON,
    EXPIRED_REASON,
    IDEA_MAP_MAX,
    PERSON,
    Op,
    TdahStore,
    UndoRefused,
)

TDAH_PROFILE = "tdah"
ACTOR = "agent"

ID = {"min_length": 1, "max_length": 64}
TITLE = {"min_length": 1, "max_length": 300}
TEXT = {"max_length": 5000}
MINUTES = {"ge": 1, "le": 480}  # an item's duration_min, whole minutes (spec §12.4)
_DATE = re.compile(r"^\d{4}-\d{2}-\d{2}(T\d{2}:\d{2}(:\d{2})?)?$")
# The person's local wall-clock time, no offset (spec §5.4, §8.1): ASCII digits only, a real date and time.
_LOCAL_SLOT = "%Y-%m-%dT%H:%M"
_LOCAL_SLOT_FORMAT = re.compile(r"^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}$")
_DAY_FORMAT = re.compile(r"^[0-9]{4}-[0-9]{2}-[0-9]{2}$")

ItemKind = Literal["task", "deadline", "thought", "idea"]
ItemState = Literal["open", "done", "delegated", "postponed", "abandoned"]
NEXT_ACTION_KINDS = ("task", "deadline")  # an idea or a thought is never the next action (spec §12.1)
ProjectKind = Literal["idea", "real_world", "digital"]
ProjectState = Literal["exploring", "planned", "delegated", "done", "abandoned"]
_MISSING = "Autorisation manquante : "
_PROJECT_TEXTS = ("outcome", "limits", "interest", "benefits", "constraints", "unknowns", "first_action")


class TdahError(Exception):
    def __init__(self, code: str, message: str, payload: Optional[dict] = None):
        super().__init__(f"{code}: {message}")
        self.code = code
        self.message = message
        self.payload = payload


class Args(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    @field_validator("due_at", "postponed_until", check_fields=False)
    @classmethod
    def _dates(cls, value):
        if value is not None and not _DATE.match(value):
            raise ValueError("expected YYYY-MM-DD or YYYY-MM-DDTHH:MM")
        return value

    @field_validator("remind_at", check_fields=False)
    @classmethod
    def _reminder(cls, value):
        return value if value is None else _local_wall_clock(value)

    @field_validator("repeat_every", check_fields=False)
    @classmethod
    def _interval(cls, value):
        if value is not None and not INTERVAL.match(value):
            raise ValueError("expected a number from 1 to 99 and day, week or month, ex. '1 week'")
        return value


def _local_wall_clock(value: str) -> str:
    message = "expected local wall-clock time YYYY-MM-DDTHH:MM, with no offset"
    if not _LOCAL_SLOT_FORMAT.match(value):
        raise ValueError(message)
    try:
        datetime.strptime(value, _LOCAL_SLOT)
    except ValueError:
        raise ValueError(message) from None
    return value


_REMIND_AT = (
    "Only when the person asked to be reminded at a time: that time, in their local wall-clock time, "
    "YYYY-MM-DDTHH:MM with no offset (the phone applies its own time zone and sends the reminder). Never invent a "
    "time they did not give.")


_DURATION_MIN = (
    "How long the item takes, in whole minutes from 1 to 480. Only when it is plain (« un message suffit ») or the "
    "person said it; never a guess dressed as a fact: leave it out when unsure.")


_REPEAT_EVERY = (
    "Only for a task or a deadline the person said comes back: how often, a number and day, week or month ('1 day', "
    "'1 week', '3 month'). Once done, the relay creates the next one by itself, in the same change: never create it "
    "yourself. Abandoning it stops the repetition.")
_REPEAT_FIXED = (
    "true when the day itself matters (« les poubelles chaque mardi »): it needs due_at, the first such day, and comes "
    "back on that day even when done late. false: the interval counts from the day it is done (housework).")


def _no_invented_date(args) -> None:
    if args.due_uncertain and args.due_at is not None:
        raise ValueError("an uncertain date carries no precise date: leave due_at empty and put the person's own "
                         "words in due_hint")


# ── Argument models ──────────────────────────────────────────────────────────

class AddCapture(Args):
    """Store what the person dropped, as received (text, or the transcription of a voice note, or a photo). A
    capture is not a task: decide afterwards whether to keep it as is or to make items from it."""
    source: Literal["text", "voice", "photo"]
    raw_text: str = Field("", **TEXT)
    file_ref: Optional[str] = Field(None, max_length=300, description=(
        "Photo only, and required for a photo: the file_ref of the picture the relay stored, as given in the "
        "message that brought the photo. Never made up."))


class UpdateCapture(Args):
    """Mark a capture processed (items were made from it) or kept (stays as is, no task created)."""
    id: str = Field(**ID)
    status: Literal["new", "processed", "kept"]


_PROJECT_ID = ("The id of the real_world project this item belongs to, from tdah_list_projects.")


def _project_title(value: Optional[str]) -> Optional[str]:
    if value is not None and not value.strip():
        raise ValueError("give the project a real title")
    return value.strip() if value is not None else None


class NewItem(Args):
    """One item made from a drop: a task, a deadline, a thought or an idea."""
    kind: ItemKind
    title: str = Field(**TITLE)
    note: str = Field("", **TEXT)
    due_at: Optional[str] = None
    due_uncertain: bool = False
    due_hint: Optional[str] = Field(None, max_length=300)
    review_hint: Optional[str] = Field(None, max_length=300)
    remind_at: Optional[str] = Field(None, description=_REMIND_AT)
    duration_min: Optional[int] = Field(None, **MINUTES, description=_DURATION_MIN)
    project_id: Optional[str] = Field(None, **ID, description=_PROJECT_ID)
    repeat_every: Optional[str] = Field(None, description=_REPEAT_EVERY)
    repeat_fixed: bool = Field(False, description=_REPEAT_FIXED)
    delegated_to: Optional[str] = Field(None, max_length=300, description=(
        "Only for a task or a deadline noted for someone else: their name. It is stored delegated to them, never the "
        "person's next action."))

    @model_validator(mode="after")
    def _date_rule(self):
        _no_invented_date(self)
        if self.kind not in NEXT_ACTION_KINDS and (self.repeat_every or self.delegated_to is not None):
            raise ValueError("only a task or a deadline repeats or is someone else's")
        if self.repeat_fixed and not (self.repeat_every and self.due_at):
            raise ValueError("repeat_fixed needs repeat_every and due_at, the first day")
        if self.delegated_to is not None and not self.delegated_to.strip():
            raise ValueError("give a real name in delegated_to")
        return self


class DropItem(NewItem):
    """One item of a drop, put in an existing project (project_id) or a new one (project_title), never both."""
    project_title: Optional[str] = Field(None, **TITLE, description=(
        "Short plain title of the project this item belongs to, when none fits yet: it is created once per title. A "
        "real_world project still open with this title is reused."))

    @field_validator("project_title")
    @classmethod
    def _real_title(cls, value):
        return _project_title(value)

    @model_validator(mode="after")
    def _one_project(self):
        if self.project_id is not None and self.project_title is not None:
            raise ValueError("give project_id or project_title, not both")
        return self


class CreateItem(NewItem):
    """Create one item: a task, a deadline, a thought or an idea. An idea or a thought is never turned into a task by
    itself. If the date is ambiguous, set due_uncertain with the person's words in due_hint and no due_at: never
    invent a precise date."""
    capture_id: Optional[str] = Field(None, **ID)
    mission_id: Optional[str] = Field(None, **ID, description=(
        "Only when you act for a mission: its id. The relay then checks that the person granted items.write to this "
        "mission; if not, nothing is written and the mission is blocked."))


class AddCaptureWithItems(AddCapture):
    """Store one drop as received, the items it holds and its triage, in one change group: one receipt the person can
    undo as a whole. The capture ends processed, or kept when items is empty. Same rules as for one item: an idea or a
    thought never becomes a task by itself; a vague date is due_uncertain with the person's words in due_hint and no
    due_at."""
    items: list[DropItem] = Field(max_length=60)


class UpdateItem(Args):
    """Change the given fields of one item. To postpone or abandon, give a short state_reason: nothing is ever
    deleted, an abandoned item stays visible in the history. To delegate, say who takes it in delegated_to."""
    id: str = Field(**ID)
    kind: Optional[ItemKind] = None
    title: Optional[str] = Field(None, **TITLE)
    note: Optional[str] = Field(None, **TEXT)
    due_at: Optional[str] = None
    due_uncertain: Optional[bool] = None
    due_hint: Optional[str] = Field(None, max_length=300)
    state: Optional[ItemState] = None
    state_reason: Optional[str] = Field(None, max_length=300)
    postponed_until: Optional[str] = None
    delegated_to: Optional[str] = Field(None, max_length=300)
    review_hint: Optional[str] = Field(None, max_length=300)
    remind_at: Optional[str] = Field(None, description=_REMIND_AT + " Give null to clear it.")
    duration_min: Optional[int] = Field(None, **MINUTES, description=_DURATION_MIN + " Give null to clear it.")
    project_id: Optional[str] = Field(None, **ID, description=_PROJECT_ID + " Give null to take it out.")
    repeat_every: Optional[str] = Field(None, description=_REPEAT_EVERY + " Give null to stop it.")
    repeat_fixed: Optional[bool] = Field(None, description=_REPEAT_FIXED)
    mission_id: Optional[str] = Field(None, **ID, description=(
        "Only when you act for a mission: its id. The relay then checks that the person granted items.write to this "
        "mission; if not, nothing is written and the mission is blocked."))

    @model_validator(mode="after")
    def _rules(self):
        _no_invented_date(self)
        return self


class GroupItems(Args):
    """Put items in one group: an existing one (group_id) or a new one you name (group_name). The person gets a
    receipt and can undo it."""
    item_ids: list[str] = Field(min_length=1, max_length=100)
    group_name: Optional[str] = Field(None, **TITLE)
    group_id: Optional[str] = Field(None, **ID)

    @model_validator(mode="after")
    def _one_target(self):
        if (self.group_name is None) == (self.group_id is None):
            raise ValueError("give exactly one of group_name (new group) or group_id (existing group)")
        return self


class PutInProject(Args):
    """Put items, whatever their state, in one real_world project: an existing one (project_id) or a new one you name
    (project_title; one still open with this title is reused). The person gets a receipt and can undo it."""
    item_ids: list[str] = Field(min_length=1, max_length=100)
    project_title: Optional[str] = Field(None, **TITLE)
    project_id: Optional[str] = Field(None, **ID)

    @field_validator("project_title")
    @classmethod
    def _real_title(cls, value):
        return _project_title(value)

    @model_validator(mode="after")
    def _one_target(self):
        if (self.project_title is None) == (self.project_id is None):
            raise ValueError("give exactly one of project_title (new project) or project_id (existing project)")
        return self


class Alternative(Args):
    """One open task or deadline that comes next by the same rules, with its own true reason."""
    item_id: str = Field(**ID)
    reason: str = Field(min_length=1, max_length=300)

    @field_validator("reason")
    @classmethod
    def _real_reason(cls, value):
        if not value.strip():
            raise ValueError("give a real reason")
        return value


class SetNextAction(Args):
    """Set the one next action shown first in the app, with one short sentence of reason. kind item needs item_id;
    kind triage (sorting things out together, only when the person asks for it) has no item_id."""
    kind: Literal["item", "triage"] = "item"
    item_id: Optional[str] = Field(None, **ID)
    reason: str = Field(min_length=1, max_length=300)
    alternatives: list[Alternative] = Field(default_factory=list, max_length=3, description=(
        "Up to 3 open tasks or deadlines that come next by the same rules as the next action, in that order, each "
        "with its own true reason in French (one short sentence); never an idea nor a thought, never the next "
        "action's own item, each once. The "
        "person may pick one in the app. None for a triage. Set without alternatives, none are kept."))

    @model_validator(mode="after")
    def _kind_rule(self):
        if self.kind == "item" and self.item_id is None:
            raise ValueError("kind item needs item_id")
        if self.kind == "triage" and self.item_id is not None:
            raise ValueError("kind triage has no item_id")
        if self.kind == "triage" and self.alternatives:
            raise ValueError("kind triage has no alternatives")
        ids = [alternative.item_id for alternative in self.alternatives]
        if len(set(ids)) != len(ids):
            raise ValueError("each alternative is a different item")
        if self.item_id in ids:
            raise ValueError("an alternative is another item than the next action's")
        return self


class ListCaptures(Args):
    """Captures, oldest first, optionally by status."""
    status: Optional[Literal["new", "processed", "kept"]] = None


class ListItems(Args):
    """Items, oldest first, optionally by state and kind."""
    state: Optional[ItemState] = None
    kind: Optional[ItemKind] = None


class ListGroups(Args):
    """Groups, oldest first: pick one here (its id) before creating a new one with tdah_group_items."""


class GetNextAction(Args):
    """The current next action with its item, or null."""


class Step(Args):
    """One step of a real-world project. Give the id of a step you keep; a step without id is new."""
    id: Optional[str] = Field(None, **ID)
    title: str = Field(**TITLE)
    state: Literal["todo", "done"] = "todo"


class UpsertProject(Args):
    """Create a project (no id: title and kind needed) or change the given fields of one (its id). kind idea is
    explored with its sheet (interest, benefits, constraints, unknowns, first_action) and commits to nothing: never
    create tasks from it by yourself. kind real_world holds his tasks (tdah_put_in_project) and, if he wants a plan, ordered steps; you do not carry it out. kind
    digital is framed with outcome (the expected result) and limits. steps, when given, becomes the whole ordered list:
    a step left out is removed."""
    id: Optional[str] = Field(None, **ID)
    title: Optional[str] = Field(None, **TITLE)
    kind: Optional[ProjectKind] = None
    state: Optional[ProjectState] = None
    outcome: Optional[str] = Field(None, **TEXT)
    limits: Optional[str] = Field(None, **TEXT)
    interest: Optional[str] = Field(None, **TEXT)
    benefits: Optional[str] = Field(None, **TEXT)
    constraints: Optional[str] = Field(None, **TEXT)
    unknowns: Optional[str] = Field(None, **TEXT)
    first_action: Optional[str] = Field(None, **TEXT)
    steps: Optional[list[Step]] = Field(None, max_length=50)

    @model_validator(mode="after")
    def _create_rule(self):
        if self.id is None and (self.title is None or self.kind is None):
            raise ValueError("a new project needs a title and a kind")
        return self


class ListProjects(Args):
    """Projects, oldest first, each with its steps in order and how many are done; optionally by state and kind."""
    state: Optional[ProjectState] = None
    kind: Optional[ProjectKind] = None


class CreateMission(Args):
    """Create a mission on a digital project: what you will do (goal) and what you may and may not do (limits). It
    starts in needs_decision and you do not start it: it starts once the person grants its authorisations in the app."""
    project_id: str = Field(**ID)
    goal: str = Field(min_length=1, max_length=1000)
    limits: str = Field("", **TEXT)


class ReportMissionStatus(Args):
    """Report where a mission stands, always with a short reason: running, needs_decision (you need the person),
    blocked (say what is missing, and which parts you can still do), done (give the result, the person then checks
    it), or failed (never dress a failure up as a block). Never claim to be working when nothing runs."""
    mission_id: str = Field(**ID)
    status: Literal["running", "needs_decision", "blocked", "done", "failed"]
    reason: str = Field(min_length=1, max_length=1000)
    result: Optional[str] = Field(None, min_length=1, **TEXT)

    @model_validator(mode="after")
    def _result_rule(self):
        if not self.reason.strip() or (self.result is not None and not self.result.strip()):
            raise ValueError("give a real reason, and a real result when done")
        if (self.status == "done") != (self.result is not None):
            raise ValueError("done carries the result, and only done does")
        return self


class GetMission(Args):
    """One mission with its authorisations (which capability, valid or revoked), its document, and the actions you
    proposed with the person's decision (open, confirmed, rejected, or expired after 7 days)."""
    mission_id: str = Field(**ID)


class WriteMissionDocument(Args):
    """Write the whole document of a mission (the written result of a digital project), replacing the previous text:
    the person can undo it. Needs the document.write authorisation of that mission, checked by the relay."""
    mission_id: str = Field(**ID)
    content: str = Field(min_length=1, max_length=50000)

    @field_validator("content")
    @classmethod
    def _not_blank(cls, value):
        if not value.strip():
            raise ValueError("the document is empty")
        return value


# The 5 fixed branches of an idea's map, in order, with the labels the person reads (spec §12.5).
IDEA_BRANCHES = (("interest", "Intérêt"), ("benefits", "Bénéfices"), ("constraints", "Contraintes"),
                 ("unknowns", "Inconnues"), ("first_action", "Première action"))
IdeaBranch = Literal["interest", "benefits", "constraints", "unknowns", "first_action"]
IDEA_LABEL_MAX = 120


def _idea_label(value: str) -> str:
    label = value.strip()
    if not 1 <= len(label) <= IDEA_LABEL_MAX:
        raise ValueError(f"a label is 1 to {IDEA_LABEL_MAX} characters once trimmed")
    return label


class GetIdeaMap(Args):
    """The mind map of an idea project: its 5 fixed branches (interest « Intérêt », benefits « Bénéfices », constraints
    « Contraintes », unknowns « Inconnues », first_action « Première action »), each with its nodes and their
    sub-nodes in order, and how many nodes it holds out of 30. Only a project of kind idea has a map; it stands apart
    from the idea's sheet and never rewrites it."""
    project_id: str = Field(**ID)


class AddIdeaNode(Args):
    """Add one node to an idea's map, last under its branch, or under a node (parent_id) as a sub-node. One node per
    thought, under the right branch, with a short label in the person's own words. The map commits to nothing: never
    create an item, a project or a step from it, and it never rewrites the idea's sheet. At most 2 levels under a branch (node, then sub-node) and 30 nodes
    per idea: past either, the addition is refused with INVALID_ARGUMENTS and reason too_deep or map_full; say so
    plainly to the person, never cut anything silently."""
    project_id: str = Field(**ID, description="The project of kind idea whose map this is.")
    branch: IdeaBranch = Field(description=(
        "interest, benefits, constraints, unknowns or first_action; under a parent, the parent's branch."))
    parent_id: Optional[str] = Field(None, **ID, description=(
        "A node right under the branch, to add a sub-node under it; leave it out for a node right under the branch. "
        "A sub-node takes no sub-node (too_deep)."))
    label: str = Field(description="1 to 120 characters, short, in the person's own words.")

    @field_validator("label")
    @classmethod
    def _label(cls, value):
        return _idea_label(value)


class RenameIdeaNode(Args):
    """Rename one node of an idea's map: a short label in the person's own words. The map commits to nothing."""
    node_id: str = Field(**ID)
    label: str = Field(description="1 to 120 characters, short, in the person's own words.")

    @field_validator("label")
    @classmethod
    def _label(cls, value):
        return _idea_label(value)


class RemoveIdeaNode(Args):
    """Remove one node of an idea's map, with its sub-nodes, in one change group the person can undo as a whole. The
    5 branches are fixed: they are never removed nor renamed."""
    node_id: str = Field(**ID)


MISSION_WRITES = ("tdah_create_item", "tdah_update_item", "tdah_write_mission_document")


class ProposeAction(Args):
    """Propose a mission write that goes beyond the mission's limits, instead of doing it: give the tool
    (tdah_create_item, tdah_update_item or tdah_write_mission_document) and its arguments, checked now as the tool
    would, and a short reason worded as the question for the person. The mission needs the capability the write uses
    (items.write or document.write): without it the proposal is refused like the write (TDAH_NOT_AUTHORISED, mission
    blocked); ask the person to grant it first. Nothing is written: the relay freezes the action,
    sets the mission needs_decision and answers TDAH_VALIDATION_REQUIRED with a confirmation_id. Only the person
    confirms or rejects it, in the app; you cannot. tdah_get_mission then shows what they decided."""
    mission_id: str = Field(**ID)
    tool: Literal[MISSION_WRITES]  # type: ignore[valid-type]
    arguments: dict
    reason: str = Field(min_length=1, max_length=1000)

    @field_validator("reason")
    @classmethod
    def _real_reason(cls, value):
        if not value.strip():
            raise ValueError("give a real reason")
        return value


CALENDAR_CREATE = "calendar_create"
_MAX_EVENT = timedelta(hours=24)


class ProposeCalendarEvent(Args):
    """Propose an appointment in the person's calendar for a mission. Nothing is created yet: the relay checks the
    mission's calendar.write authorisation, freezes the event, sets the mission needs_decision with your reason (the
    question for the person) and answers TDAH_VALIDATION_REQUIRED with a confirmation_id. The person confirms on the
    phone, which writes the event itself and reports. Read the outcome with tdah_get_mission (status and reason);
    never say the appointment is created before it says so. start and end are the person's local wall-clock time,
    YYYY-MM-DDTHH:MM with no offset: the phone applies its own time zone. At most 24 hours."""
    mission_id: str = Field(**ID)
    title: str = Field(min_length=1, max_length=200)
    start: str = Field(description="Local wall-clock start, YYYY-MM-DDTHH:MM, no offset.")
    end: str = Field(description="Local wall-clock end, YYYY-MM-DDTHH:MM, no offset, after start, 24 hours at most.")
    location: Optional[str] = Field(None, max_length=200)
    reason: str = Field(min_length=1, max_length=1000)

    @field_validator("title", "reason")
    @classmethod
    def _not_blank(cls, value):
        if not value.strip():
            raise ValueError("give a real text, not blanks")
        return value

    @field_validator("location")
    @classmethod
    def _real_location(cls, value):
        if value is not None and not value.strip():
            raise ValueError("leave location out rather than blank")
        return value

    @field_validator("start", "end")
    @classmethod
    def _local_slot(cls, value):
        return _local_wall_clock(value)

    @model_validator(mode="after")
    def _slot_rule(self):
        length = datetime.strptime(self.end, _LOCAL_SLOT) - datetime.strptime(self.start, _LOCAL_SLOT)
        if length <= timedelta(0) or length > _MAX_EVENT:
            raise ValueError("end comes after start, 24 hours at most")
        return self


def calendar_event(arguments: dict) -> dict:
    """The frozen appointment as the phone writes it and the person sees it."""
    return {key: arguments.get(key) for key in ("title", "start", "end", "location")}


_MONTHS = ("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre",
           "novembre", "décembre")


def _french_moment(local: str) -> str:
    """'2026-12-18T14:30' as the person reads it: 'le 18 décembre 2026 à 14 h 30'."""
    moment = datetime.strptime(local, _LOCAL_SLOT)
    minutes = f" {moment.minute:02d}" if moment.minute else ""
    return f"le {moment.day} {_MONTHS[moment.month - 1]} {moment.year} à {moment.hour} h{minutes}"


class CalendarOutcome(Args):
    """What the phone reports once it tried to write a confirmed appointment: created, failed (with an optional short
    detail for the person), or unknown (the app stopped between writing and reporting)."""
    confirmation_id: str = Field(**ID)
    outcome: Literal["created", "failed", "unknown"]
    detail: Optional[str] = Field(None, min_length=1, max_length=300)

    @model_validator(mode="after")
    def _detail_rule(self):
        if self.detail is not None and (self.outcome != "failed" or not self.detail.strip()):
            raise ValueError("a detail is a short real text, given only when the appointment failed")
        return self


class CalendarCancelled(Args):
    """The person cancelled an appointment the phone created, and the phone deleted it from the calendar."""
    confirmation_id: str = Field(**ID)


class Confirm(Args):
    """The person's confirmation of a frozen action, from the TDAH app only: runs it once, exactly as frozen."""
    confirmation_id: str = Field(**ID)


class SetDue(Args):
    """The person picks a firm day for an item's date (spec §12.4): due_at is set, the date is no longer uncertain,
    their words stay in due_hint."""
    item_id: str = Field(**ID)
    due_at: str

    @field_validator("due_at")
    @classmethod
    def _real_day(cls, value):
        message = "expected a real day, YYYY-MM-DD"
        if not _DAY_FORMAT.match(value):
            raise ValueError(message)
        try:
            datetime.strptime(value, "%Y-%m-%d")
        except ValueError:
            raise ValueError(message) from None
        return value


class ChooseAlternative(Args):
    """The person makes one of the stored alternatives the next action, with the reason the agent gave it."""
    item_id: str = Field(**ID)


class Undo(Args):
    """Undo one change group, from its receipt."""
    change_group_id: str = Field(**ID)


Capability = Literal["document.write", "items.write", "calendar.read", "calendar.write"]
_GRANTED = "Autorisation accordée : "
_GRANT_ATTEMPTS = 3


class GrantAuthorisation(Args):
    """The person grants a mission one capability, with an optional scope (a JSON object)."""
    mission_id: str = Field(**ID)
    capability: Capability
    scope: dict = Field(default_factory=dict)

    @field_validator("scope")
    @classmethod
    def _small_scope(cls, value):
        if len(json.dumps(value)) > 2000:
            raise ValueError("scope is limited to 2000 characters of JSON")
        return value


class RevokeAuthorisation(Args):
    """The person revokes one authorisation of a mission: it ends (revoked_at), it is never deleted."""
    mission_id: str = Field(**ID)
    authorisation_id: str = Field(**ID)


class VerifyResult(Args):
    """The person checks a mission's result: verified true for a done mission with a result, false to take it back.
    No note: no field holds one; the person says more to the agent in the chat."""
    mission_id: str = Field(**ID)
    verified: bool


class GetProject(Args):
    """One project, shaped as in tdah_list_projects."""
    project_id: str = Field(**ID)


MODELS = {
    "tdah_add_capture": AddCapture,
    "tdah_update_capture": UpdateCapture,
    "tdah_create_item": CreateItem,
    "tdah_update_item": UpdateItem,
    "tdah_group_items": GroupItems,
    "tdah_put_in_project": PutInProject,
    "tdah_set_next_action": SetNextAction,
    "tdah_list_captures": ListCaptures,
    "tdah_list_items": ListItems,
    "tdah_list_groups": ListGroups,
    "tdah_get_next_action": GetNextAction,
    "tdah_undo": Undo,
    "tdah_add_capture_with_items": AddCaptureWithItems,
    "tdah_upsert_project": UpsertProject,
    "tdah_list_projects": ListProjects,
    "tdah_create_mission": CreateMission,
    "tdah_report_mission_status": ReportMissionStatus,
    "tdah_get_mission": GetMission,
    "tdah_write_mission_document": WriteMissionDocument,
    "tdah_propose_action": ProposeAction,
    "tdah_propose_calendar_event": ProposeCalendarEvent,
    "tdah_get_idea_map": GetIdeaMap,
    "tdah_add_idea_node": AddIdeaNode,
    "tdah_rename_idea_node": RenameIdeaNode,
    "tdah_remove_idea_node": RemoveIdeaNode,
}

# The app's own actions (SPEC-tdah-hermes §6): never MCP tools, run only as the person through `run_app`.
APP_MODELS = {
    "app_get_project": GetProject,
    "app_grant_authorisation": GrantAuthorisation,
    "app_revoke_authorisation": RevokeAuthorisation,
    "app_verify_result": VerifyResult,
    "app_confirm": Confirm,
    "app_calendar_outcome": CalendarOutcome,
    "app_calendar_cancelled": CalendarCancelled,
    "app_set_due": SetDue,
    "app_choose_alternative": ChooseAlternative,
    # The person edits the same map with the same rules (spec §12.5).
    "app_get_idea_map": GetIdeaMap,
    "app_add_idea_node": AddIdeaNode,
    "app_rename_idea_node": RenameIdeaNode,
    "app_remove_idea_node": RemoveIdeaNode,
}


def _inline_refs(schema: dict) -> dict:
    """The schema with every local $ref replaced by its definition, for MCP clients that do not resolve them."""
    definitions = schema.get("$defs", {})

    def resolve(node):
        if isinstance(node, dict):
            if "$ref" in node:
                return resolve(definitions[node["$ref"].rsplit("/", 1)[-1]])
            return {k: resolve(v) for k, v in node.items() if k != "$defs"}
        if isinstance(node, list):
            return [resolve(v) for v in node]
        return node

    return resolve(schema)


TOOLS = [
    {"name": name, "description": " ".join((model.__doc__ or "").split()),
     "inputSchema": _inline_refs(model.model_json_schema())}
    for name, model in MODELS.items()
]


def _bools_as_ints(values: dict) -> dict:
    return {k: int(v) if isinstance(v, bool) else v for k, v in values.items()}


def _new_item(args: NewItem, *exclude: str) -> dict:
    """The row of a new item; one noted for someone else starts delegated to them."""
    values = _bools_as_ints(args.model_dump(exclude_none=True, exclude=set(exclude)))
    return {**values, "state": "delegated"} if args.delegated_to is not None else values


class TdahTools:
    def __init__(self, store: TdahStore, actor: str = ACTOR, photos: Optional[PhotoStore] = None):
        self.store = store
        self.actor = actor
        self.photos = photos or PhotoStore(photo_dir(store.path))
        self._handlers: dict[str, Callable] = {
            "tdah_add_capture": self._add_capture,
            "tdah_update_capture": self._update_capture,
            "tdah_create_item": self._create_item,
            "tdah_update_item": self._update_item,
            "tdah_group_items": self._group_items,
            "tdah_put_in_project": self._put_in_project,
            "tdah_set_next_action": self._set_next_action,
            "tdah_list_captures": self._list_captures,
            "tdah_list_items": self._list_items,
            "tdah_list_groups": self._list_groups,
            "tdah_get_next_action": self._get_next_action,
            "tdah_undo": self._undo,
            "tdah_add_capture_with_items": self._add_capture_with_items,
            "tdah_upsert_project": self._upsert_project,
            "tdah_list_projects": self._list_projects,
            "tdah_create_mission": self._create_mission,
            "tdah_report_mission_status": self._report_mission_status,
            "tdah_get_mission": self._get_mission,
            "tdah_write_mission_document": self._write_mission_document,
            "tdah_propose_action": self._propose_action,
            "tdah_propose_calendar_event": self._propose_calendar_event,
            "tdah_get_idea_map": self._get_idea_map,
            "tdah_add_idea_node": self._add_idea_node,
            "tdah_rename_idea_node": self._rename_idea_node,
            "tdah_remove_idea_node": self._remove_idea_node,
        }
        self._app_handlers: dict[str, Callable] = {
            "app_get_project": self._get_project,
            "app_grant_authorisation": self._grant_authorisation,
            "app_revoke_authorisation": self._revoke_authorisation,
            "app_verify_result": self._verify_result,
            "app_confirm": self._confirm,
            "app_calendar_outcome": self._calendar_outcome,
            "app_calendar_cancelled": self._calendar_cancelled,
            "app_set_due": self._set_due,
            "app_choose_alternative": self._choose_alternative,
            "app_get_idea_map": self._get_idea_map,
            "app_add_idea_node": self._add_idea_node,
            "app_rename_idea_node": self._rename_idea_node,
            "app_remove_idea_node": self._remove_idea_node,
        }

    def call(self, profile: Optional[str], name: str, arguments: dict) -> dict:
        if str(profile or "").strip().lower() != TDAH_PROFILE:
            raise TdahError("PROFILE_DENIED", f"tdah tools are reserved to the {TDAH_PROFILE} profile")
        return self.run(name, arguments)

    def run(self, name: str, arguments: dict) -> dict:
        """Validates and runs one tool as this instance's actor, without the profile check (the caller did it)."""
        return self._dispatch(MODELS, self._handlers, name, arguments)

    def run_unless_changed(self, name: str, arguments: dict, item_id: str, expected_updated_at: str) -> dict:
        """Runs one tool that writes the item `item_id` only if the item's updated_at is still `expected_updated_at`,
        checked inside the write's transaction; otherwise nothing is written and the answer says it changed (a
        gesture queued offline never overwrites a newer change, spec §12.4)."""
        return _Unchanged(self, item_id, expected_updated_at).run(name, arguments)

    def run_app(self, name: str, arguments: dict) -> dict:
        """Runs one of the app's own actions; they are the person's, so the agent's tools refuse them."""
        if self.actor != PERSON:
            raise TdahError("TDAH_NOT_AUTHORISED", "this action is the person's, in the app")
        return self._dispatch(APP_MODELS, self._app_handlers, name, arguments)

    @staticmethod
    def _dispatch(models: dict, handlers: dict, name: str, arguments: dict) -> dict:
        model = models.get(name)
        if model is None:
            raise TdahError("INVALID_ARGUMENTS", f"unknown tdah tool: {name}")
        try:
            args = model.model_validate(arguments if isinstance(arguments, dict) else {})
        except ValidationError as error:
            details = "; ".join(f"{'.'.join(map(str, e['loc'])) or 'arguments'}: {e['msg']}" for e in error.errors())
            raise TdahError("INVALID_ARGUMENTS", details) from None
        try:
            return handlers[name](args)
        except LookupError as error:
            raise TdahError("TDAH_NOT_FOUND", str(error).strip("'\"")) from None
        except UndoRefused as error:
            raise TdahError("TDAH_UNDO_REFUSED", str(error)) from None
        except PermissionError as error:  # the store's person-only guard: nothing was written
            raise TdahError("TDAH_NOT_AUTHORISED", str(error)) from None
        except sqlite3.IntegrityError as error:
            raise TdahError("INVALID_ARGUMENTS", f"rejected by the tdah schema: {error}") from None

    # ── Helpers ──────────────────────────────────────────────────────────────

    def _require(self, entity: str, entity_id: Optional[str]) -> None:
        if entity_id is not None and self.store.get(entity, entity_id) is None:
            raise LookupError(f"{entity} {entity_id} not found")

    def _require_photo(self, args: AddCapture) -> None:
        """A photo drop points to a photo the relay stored and no other capture uses, so undoing it may delete the file;
        any other drop has no file (the schema checks that)."""
        if args.source == "photo" and not self.photos.exists(args.file_ref or ""):
            raise TdahError("INVALID_ARGUMENTS", "a photo capture needs the file_ref of a photo stored by the relay")
        if args.source == "photo" and self.store.rows("capture", file_ref=args.file_ref):
            raise TdahError("INVALID_ARGUMENTS", "this photo is already recorded as a capture: one photo, one drop")

    def _require_item_project(self, project_id: Optional[str]) -> None:
        """Items go in a real_world project only: an idea commits to nothing, a digital one is the agent's missions."""
        if project_id is None:
            return
        project = self.store.get("project", project_id)
        if project is None:
            raise LookupError(f"project {project_id} not found")
        if project["kind"] != "real_world":
            raise TdahError("INVALID_ARGUMENTS", "only a real_world project holds items")

    def _titled_project(self, title: str, created: dict) -> tuple:
        """The project of that title and the ops that make it: one still open is reused, else it is created, once
        per title in `created` (casefolded title -> ref)."""
        key = title.casefold()
        if key in created:
            return created[key], []
        for project in self.store.rows("project", kind="real_world"):
            if project["title"].strip().casefold() == key and project["state"] not in ("done", "abandoned"):
                return project["id"], []
        created[key] = Op.ref(f"project:{key}")
        values = {"title": title, "kind": "real_world", "state": "planned"}
        return created[key], [Op.insert("project", values, ref=created[key].name)]

    def _authorise(self, mission_id: Optional[str], capability: str) -> None:
        """The independent check (spec §5.2): a write for a mission needs a valid authorisation of that mission for
        that capability. Without one, nothing is written, the mission goes blocked with the missing capability as its
        reason, and the agent is told what is missing."""
        if mission_id is None:
            return
        mission = self.store.get("mission", mission_id)
        if mission is None:
            raise LookupError(f"mission {mission_id} not found")
        if mission["result_verified"]:
            raise TdahError("INVALID_ARGUMENTS", "the person verified this mission's result: it acts for nothing more")
        if self._valid_authorisations(mission_id, capability):
            return
        reason = f"{_MISSING}{capability}"
        if (mission["status"], mission["status_reason"]) != ("blocked", reason):
            self.store.apply(self.actor, [Op.update("mission", mission_id, {"status": "blocked",
                                                                           "status_reason": reason})])
        message = (f"mission {mission_id} has no valid {capability} authorisation: nothing written, mission blocked. "
                   "Ask the person to grant it in the app.")
        raise TdahError("TDAH_NOT_AUTHORISED", message,
                        {"message": message, "mission_id": mission_id, "capability": capability})

    def _valid_authorisations(self, mission_id: str, capability: Optional[str] = None) -> list:
        rows = self.store.rows("authorisation", mission_id=mission_id, revoked_at=None)
        return [row for row in rows if capability is None or row["capability"] == capability]

    @staticmethod
    def _still_authorised(mission_id: Optional[str], capability: str) -> Optional[Callable]:
        """The same check again, inside the write's transaction, so a revocation made meanwhile wins."""
        if mission_id is None:
            return None

        def guard(conn) -> None:
            if not conn.execute("SELECT 1 FROM authorisation WHERE mission_id = ? AND capability = ?"
                                " AND revoked_at IS NULL LIMIT 1", (mission_id, capability)).fetchone():
                raise PermissionError(f"mission {mission_id}: the {capability} authorisation was revoked meanwhile")
        return guard

    def _checked(self, mission_id: Optional[str], capability: str) -> Optional[Callable]:
        """The capability check before a mission write, and the guard that repeats it inside the write."""
        self._authorise(mission_id, capability)
        return self._still_authorised(mission_id, capability)

    def _write(self, ops: list, summary: str, guard: Optional[Callable] = None) -> dict:
        group = self.store.apply(self.actor, ops, guard)
        changes = self.store.changes(group)
        return {"change_group_id": group, "rows": len(changes), "summary": summary, "id": changes[0]["entity_id"]}

    # ── Writes ───────────────────────────────────────────────────────────────

    def _add_capture(self, args: AddCapture) -> dict:
        self._require_photo(args)
        values = {**args.model_dump(exclude_none=True), "received_at": self.store._now()}
        return self._write([Op.insert("capture", values)], f"{args.source} capture stored")

    def _add_capture_with_items(self, args: AddCaptureWithItems) -> dict:
        self._require_photo(args)
        capture = {**args.model_dump(exclude_none=True, exclude={"items"}), "received_at": self.store._now()}
        ops = [Op.insert("capture", capture, ref="capture")]
        created: dict = {}
        for item in args.items:
            self._require_item_project(item.project_id)
            values = _new_item(item, "project_title")
            if item.project_title is not None:
                values["project_id"], project_ops = self._titled_project(item.project_title, created)
                ops += project_ops
            ops.append(Op.insert("item", {**values, "capture_id": Op.ref("capture"), "source": self.actor}))
        status = "processed" if args.items else "kept"
        group = self.store.apply(self.actor, ops + [Op.update("capture", Op.ref("capture"), {"status": status})])
        changes = self.store.changes(group)
        item_ids = [c["entity_id"] for c in changes if c["entity"] == "item"]
        return {"change_group_id": group, "rows": len(changes), "id": changes[0]["entity_id"], "item_ids": item_ids,
                "summary": f"{args.source} capture {status}, {len(item_ids)} item(s) created"}

    def _update_capture(self, args: UpdateCapture) -> dict:
        self._require("capture", args.id)
        return self._write([Op.update("capture", args.id, {"status": args.status})], f"capture {args.status}")

    def _create_item(self, args: CreateItem) -> dict:
        guard = self._checked(args.mission_id, "items.write")
        self._require("capture", args.capture_id)
        self._require_item_project(args.project_id)
        values = {**_new_item(args, "mission_id"), "source": self.actor}
        return self._write([Op.insert("item", values)], f"{args.kind} created", guard)

    def _update_item(self, args: UpdateItem) -> dict:
        # The agent always explains a postpone or an abandon; for the person the reason is optional (decided 2026-12-12).
        if self.actor == ACTOR and args.state in ("postponed", "abandoned") and not (args.state_reason or "").strip():
            raise TdahError("INVALID_ARGUMENTS", f"give a short state_reason when the item is {args.state}")
        if args.state == "delegated" and not (args.delegated_to or "").strip():
            raise TdahError("INVALID_ARGUMENTS", "say who takes it in delegated_to when the item is delegated")
        guard = self._checked(args.mission_id, "items.write")
        self._require("item", args.id)
        self._require_item_project(args.project_id)
        values = _bools_as_ints(args.model_dump(exclude_unset=True, exclude={"id", "mission_id"}))
        before = self.store.get("item", args.id)
        after = {**before, **values}
        if after["repeat_every"] and after["kind"] not in NEXT_ACTION_KINDS:
            raise TdahError("INVALID_ARGUMENTS", "only a task or a deadline repeats")
        ops = [Op.update("item", args.id, values)]
        if args.state == "done" and before["state"] != "done" and after["repeat_every"]:
            following = next_occurrence({**after, "state": before["state"]}, self.store.today())
            ops.append(Op.insert("item", {**following, "source": before["source"]}))
        return self._write(ops, "item updated", guard)

    def _set_due(self, args: SetDue) -> dict:
        item = self.store.get("item", args.item_id)
        if item is None:
            raise LookupError(f"item {args.item_id} not found")
        if item["state"] != "open":
            raise TdahError("INVALID_ARGUMENTS", "only an open item gets a day")
        return self._write([Op.update("item", args.item_id, {"due_at": args.due_at, "due_uncertain": 0})],
                           "day set")

    def _group_items(self, args: GroupItems) -> dict:
        for item_id in args.item_ids:
            self._require("item", item_id)
        if args.group_id is not None:
            self._require("item_group", args.group_id)
            target, ops = args.group_id, []
        else:
            target, ops = Op.ref("g"), [Op.insert("item_group", {"name": args.group_name}, ref="g")]
        ops += [Op.update("item", item_id, {"group_id": target}) for item_id in args.item_ids]
        return self._write(ops, f"{len(args.item_ids)} item(s) grouped")

    def _put_in_project(self, args: PutInProject) -> dict:
        for item_id in args.item_ids:
            self._require("item", item_id)
        self._require_item_project(args.project_id)
        target, ops = (args.project_id, []) if args.project_id else self._titled_project(args.project_title, {})
        ops += [Op.update("item", item_id, {"project_id": target}) for item_id in args.item_ids]
        receipt = self._write(ops, f"{len(args.item_ids)} item(s) put in the project")
        return {**receipt, "project_id": self.store.get("item", args.item_ids[0])["project_id"]}

    def _set_next_action(self, args: SetNextAction) -> dict:
        self._require("item", args.item_id)
        if args.item_id is not None and self.store.get("item", args.item_id)["state"] == "delegated":
            raise TdahError("INVALID_ARGUMENTS", "this item is someone else's: it is not the person's next action")
        for alternative in args.alternatives:
            if not _may_come_next(self.store.get("item", alternative.item_id)):
                raise TdahError("INVALID_ARGUMENTS",
                                f"alternative {alternative.item_id} is not an open task or deadline")
        group = self.store.set_next_action(self.actor, kind=args.kind, item_id=args.item_id, reason=args.reason,
                                           alternatives=[a.model_dump() for a in args.alternatives])
        changes = self.store.changes(group)
        return {"change_group_id": group, "rows": len(changes), "summary": "next action set",
                "id": changes[0]["entity_id"]}

    def _choose_alternative(self, args: ChooseAlternative) -> dict:
        """The chosen item becomes the next action with its stored reason; in its place among the alternatives goes the
        previous next action's item with its reason. One change group, the person's."""
        current = self.store.next_action()
        stored = current["alternatives"] if current else []
        [chosen] = [a for a in stored if a["item_id"] == args.item_id] or [None]
        if chosen is None or not _may_come_next(self.store.get("item", args.item_id)):
            raise TdahError("INVALID_ARGUMENTS", "this item is not one of the next action's alternatives still open")
        previous = {"item_id": current["item_id"], "reason": current["reason"]} if current["item_id"] else None
        swapped = (previous if alternative is chosen else alternative for alternative in stored)
        alternatives = [alternative for alternative in swapped if alternative is not None]
        group = self.store.set_next_action(self.actor, item_id=args.item_id, reason=chosen["reason"],
                                           alternatives=alternatives)
        return {"change_group_id": group, "rows": 1, "summary": "next action chosen", "id": current["id"]}

    def _upsert_project(self, args: UpsertProject) -> dict:
        fields = args.model_dump(exclude_none=True, exclude={"id", "steps"})
        if args.id is None:
            ops, target, current_steps = [Op.insert("project", fields, ref="p")], Op.ref("p"), []
        else:
            current = self.store.get("project", args.id)
            if current is None:
                raise LookupError(f"project {args.id} not found")
            if not fields and args.steps is None:
                raise TdahError("INVALID_ARGUMENTS", "nothing to change: give at least one field or steps")
            ops = [Op.update("project", args.id, fields)] if fields else []
            target, current_steps = args.id, self.store.steps(args.id)
        kind = (args.kind or current["kind"]) if args.id else args.kind
        if kind != "real_world":
            if args.steps:
                raise TdahError("INVALID_ARGUMENTS", "only a real_world project has steps")
            if current_steps and args.steps is None:
                raise TdahError("INVALID_ARGUMENTS", "a project that is no longer real_world keeps no steps: "
                                                     "give steps [] to clear them in the same change")
        if args.id and kind != "digital" and self.store.rows("mission", project_id=args.id):
            raise TdahError("INVALID_ARGUMENTS", "a project with missions stays digital")
        if args.id and kind != "real_world" and self.store.rows("item", project_id=args.id):
            raise TdahError("INVALID_ARGUMENTS", "a project that holds items stays real_world")
        if args.steps is not None:
            ops += self._step_ops(target, current_steps, args.steps)
        summary = "project created" if args.id is None else "project updated"
        group = self.store.apply(self.actor, ops)
        changes = self.store.changes(group)
        project_id = args.id or changes[0]["entity_id"]
        return {"change_group_id": group, "rows": len(changes), "summary": summary, "id": project_id}

    @staticmethod
    def _step_ops(project, current: list, steps: list) -> list:
        """The ops that turn a project's steps into the given ordered list: kept ids updated, new ones inserted, the
        ones left out deleted."""
        known = {step["id"] for step in current}
        given = [step.id for step in steps if step.id is not None]
        kept = set(given)
        if len(kept) != len(given):
            raise TdahError("INVALID_ARGUMENTS", "each step id is given once")
        if kept - known:
            raise TdahError("INVALID_ARGUMENTS", "a step id must be one of this project's steps")
        ops = [Op.delete("project_step", step["id"]) for step in current if step["id"] not in kept]
        for position, step in enumerate(steps):
            values = {"position": position, "title": step.title, "state": step.state}
            if step.id is None:
                ops.append(Op.insert("project_step", {**values, "project_id": project}))
            else:
                ops.append(Op.update("project_step", step.id, values))
        return ops

    def _create_mission(self, args: CreateMission) -> dict:
        project = self.store.get("project", args.project_id)
        if project is None:
            raise LookupError(f"project {args.project_id} not found")
        if project["kind"] != "digital":
            raise TdahError("INVALID_ARGUMENTS", "a mission is for a digital project only")
        return self._write([Op.insert("mission", args.model_dump())], "mission created")

    def _report_mission_status(self, args: ReportMissionStatus) -> dict:
        current = self.store.get("mission", args.mission_id)
        if current is None:
            raise LookupError(f"mission {args.mission_id} not found")
        if current["result_verified"]:
            raise TdahError("INVALID_ARGUMENTS", "the person verified this result: the mission is closed")
        self._refuse_over_missing_block(current)
        if args.status == "running" and not self._valid_authorisations(args.mission_id):
            message = "the person has granted nothing to this mission yet: it cannot run"
            raise TdahError("TDAH_NOT_AUTHORISED", message, {"message": message, "mission_id": args.mission_id})
        values = {"status": args.status, "status_reason": args.reason, "result": args.result}
        return self._write([Op.update("mission", args.mission_id, values)], f"mission {args.status}")

    def _refuse_over_missing_block(self, mission: dict) -> None:
        """A mission blocked for a missing capability stays so until the person grants it: the refusal stays on its
        card."""
        missing = mission["status_reason"] or ""
        if mission["status"] == "blocked" and missing.startswith(_MISSING):
            capability = missing[len(_MISSING):]
            if not self._valid_authorisations(mission["id"], capability):
                message = f"this mission is blocked until the person grants {capability}: tell them, do not report over it"
                raise TdahError("TDAH_NOT_AUTHORISED", message,
                                {"message": message, "mission_id": mission["id"], "capability": capability})

    def _propose_action(self, args: ProposeAction) -> dict:
        mission = self.store.get("mission", args.mission_id)
        if mission is None:
            raise LookupError(f"mission {args.mission_id} not found")
        if mission["result_verified"]:
            raise TdahError("INVALID_ARGUMENTS", "the person verified this mission's result: it acts for nothing more")
        if args.arguments.get("mission_id", args.mission_id) != args.mission_id:
            raise TdahError("INVALID_ARGUMENTS", "the action's mission_id must be the proposal's")
        self._refuse_over_missing_block(mission)
        arguments = {**args.arguments, "mission_id": args.mission_id}
        try:  # the real tool's own checks, stopped before it writes
            _Frozen(self, args.mission_id, _dry_run).run(args.tool, arguments)
        except _DryRun:
            pass
        else:
            raise AssertionError(f"{args.tool} wrote without going through its mission check")
        confirmation_id = self.store.propose_action(self.actor, args.mission_id, args.tool, arguments, args.reason)
        next_step = ("Nothing was written. The person confirms or rejects it in the TDAH app; you cannot confirm it "
                     "yourself. tdah_get_mission shows their decision.")
        raise TdahError("TDAH_VALIDATION_REQUIRED", f"{args.reason} {next_step}",
                        {"confirmation_id": confirmation_id, "mission_id": args.mission_id, "tool": args.tool,
                         "question": args.reason, "next": next_step})

    def _propose_calendar_event(self, args: ProposeCalendarEvent) -> dict:
        """The relay never writes the person's calendar (it lives on the phone): it checks calendar.write like any
        mission write, then freezes the event for the person's confirmation, every time (spec §5.4)."""
        guard = self._checked(args.mission_id, "calendar.write")
        self._refuse_over_missing_block(self.store.get("mission", args.mission_id))
        arguments = args.model_dump(exclude_none=True, exclude={"reason"})
        confirmation_id = self.store.propose_action(self.actor, args.mission_id, CALENDAR_CREATE, arguments,
                                                    args.reason, guard)
        next_step = ("Nothing is in the calendar yet. The person confirms on the phone, which then creates the "
                     "appointment and reports; read the outcome with tdah_get_mission. Never say it is created before "
                     "that.")
        raise TdahError("TDAH_VALIDATION_REQUIRED", f"{args.reason} {next_step}",
                        {"confirmation_id": confirmation_id, "mission_id": args.mission_id, "tool": CALENDAR_CREATE,
                         "question": args.reason, "next": next_step})

    def _confirm(self, args: Confirm) -> dict:
        """Runs the frozen action once, under its author (the agent, as Budget runs a confirmed write under hermes):
        the person's confirmation lifts the mission's limits for this one action and grants nothing; the capability it
        uses must still be valid, checked again inside the write (a revocation made meanwhile wins)."""
        pending = self.store.open_pending_action(args.confirmation_id)
        if pending is None:
            raise LookupError("confirmation unknown, already used, rejected or expired")
        claim = self.store.claim_pending_action(args.confirmation_id)
        if pending["tool"] == CALENDAR_CREATE:
            return self._claim_calendar_event(pending, claim)

        def guard(conn) -> None:
            _not_verified(conn, pending["mission_id"])
            claim(conn)
        mission_ops = self.store.after_decision(pending, "running", CONFIRMED_REASON)
        receipt = _Frozen(self, pending["mission_id"], guard, actor=pending["actor"],
                          extra_ops=mission_ops).run(pending["tool"], pending["arguments"])
        return {**receipt, "confirmation_id": args.confirmation_id}

    def _claim_calendar_event(self, pending: dict, claim: Callable) -> dict:
        """The person confirmed an appointment: the relay writes no calendar, it hands the frozen event to the phone,
        once, and the mission says it is being created (in a change of the person's). calendar.write is checked again
        inside that change: if it was revoked meanwhile, nothing is claimed and the proposal stays open."""
        mission_id = pending["mission_id"]
        still_authorised = self._still_authorised(mission_id, "calendar.write")

        def guard(conn) -> None:
            _not_verified(conn, mission_id)
            still_authorised(conn)
            claim(conn)
        ops = self.store.after_decision(pending, "running", CALENDAR_CLAIMED_REASON)
        group = self.store.apply(PERSON, ops, guard)
        return {"change_group_id": group if ops else None, "rows": len(ops), "summary": "appointment handed to the phone",
                "confirmation_id": pending["id"], "mission_id": mission_id, "tool": CALENDAR_CREATE,
                "event": calendar_event(pending["arguments"])}

    def _calendar_outcome(self, args: CalendarOutcome) -> dict:
        pending = self._calendar_pending(args.confirmation_id)
        title = pending["arguments"]["title"]
        status, reason = {
            "created": ("running", f"{CALENDAR_CREATED_REASON}{title}, {_french_moment(pending['arguments']['start'])}"),
            "failed": ("needs_decision", CALENDAR_FAILED_REASON + (f" : {args.detail}" if args.detail else "")),
            "unknown": ("needs_decision", CALENDAR_UNKNOWN_REASON),
        }[args.outcome]
        return self._calendar_report(pending, args.outcome, None, status, reason)

    def _calendar_cancelled(self, args: CalendarCancelled) -> dict:
        pending = self._calendar_pending(args.confirmation_id)
        return self._calendar_report(pending, "cancelled", "created", "needs_decision",
                                     f"{CALENDAR_CANCELLED_REASON}{pending['arguments']['title']}")

    def _calendar_pending(self, confirmation_id: str) -> dict:
        pending = self.store.get_pending_action(confirmation_id)
        if pending is None or pending["tool"] != CALENDAR_CREATE:
            raise LookupError("no confirmed appointment waiting for this report")
        return pending

    def _calendar_report(self, pending: dict, outcome: str, after: Optional[str], status: str, reason: str) -> dict:
        """Records the phone's report once, and the mission tells it in a change of the person's: the phone's report is
        the newest fact about the calendar. A mission whose result the person verified is left as it is."""
        mission = self.store.get("mission", pending["mission_id"])
        ops = [] if mission is None or mission["result_verified"] else [
            Op.update("mission", pending["mission_id"], {"status": status, "status_reason": reason})]
        group = self.store.apply(PERSON, ops, self.store.record_calendar_outcome(pending["id"], outcome, after))
        return {"change_group_id": group if ops else None, "rows": len(ops), "summary": f"appointment {outcome}",
                "confirmation_id": pending["id"], "mission_id": pending["mission_id"], "outcome": outcome}

    def _write_mission_document(self, args: WriteMissionDocument) -> dict:
        guard = self._checked(args.mission_id, "document.write")
        [current] = self.store.rows("mission_document", mission_id=args.mission_id) or [None]
        if current is None:
            try:
                return self._write([Op.insert("mission_document", {"mission_id": args.mission_id,
                                                                   "content": args.content})],
                                   "mission document written", guard)
            except sqlite3.IntegrityError:  # another write made the first document meanwhile: rewrite it
                [current] = self.store.rows("mission_document", mission_id=args.mission_id)
        return self._write([Op.update("mission_document", current["id"], {"content": args.content})],
                           "mission document written", guard)

    def _grant_authorisation(self, args: GrantAuthorisation) -> dict:
        """Grants one capability; a capability already validly granted is answered with its row, not granted twice.
        A mission blocked for lacking exactly this capability goes back to needs_decision, in the same change group,
        so the agent can report again (spec §5.2). The mission's status is read again inside the write: if it changed
        meanwhile, the grant is worked out again from the new status rather than overwriting it."""
        for _ in range(_GRANT_ATTEMPTS):
            try:
                return self._try_grant(args)
            except _MissionChanged:
                continue
        raise TdahError("INVALID_ARGUMENTS", f"mission {args.mission_id} keeps changing: try the grant again")

    def _try_grant(self, args: GrantAuthorisation) -> dict:
        mission = self.store.get("mission", args.mission_id)
        if mission is None:
            raise LookupError(f"mission {args.mission_id} not found")
        values = {"mission_id": args.mission_id, "capability": args.capability,
                  "scope": json.dumps(args.scope, ensure_ascii=False, sort_keys=True), "granted_at": self.store._now()}
        ops = [Op.insert("authorisation", values)]
        if (mission["status"], mission["status_reason"]) == ("blocked", f"{_MISSING}{args.capability}"):
            ops.append(Op.update("mission", args.mission_id, {"status": "needs_decision",
                                                              "status_reason": f"{_GRANTED}{args.capability}"}))

        def guard(conn) -> None:
            if conn.execute("SELECT 1 FROM authorisation WHERE mission_id = ? AND capability = ?"
                            " AND revoked_at IS NULL LIMIT 1", (args.mission_id, args.capability)).fetchone():
                raise _AlreadyGranted()
            now = conn.execute("SELECT status, status_reason FROM mission WHERE id = ?", (args.mission_id,)).fetchone()
            if (now["status"], now["status_reason"]) != (mission["status"], mission["status_reason"]):
                raise _MissionChanged()
        try:
            receipt = self._write(ops, "authorisation granted", guard)
        except _AlreadyGranted:
            existing = self._valid_authorisations(args.mission_id, args.capability)[0]
            return {"change_group_id": None, "rows": 0, "summary": "already granted", "id": existing["id"],
                    "authorisation": _authorisation_view(existing)}
        return {**receipt, "authorisation": _authorisation_view(self.store.get("authorisation", receipt["id"]))}

    def _revoke_authorisation(self, args: RevokeAuthorisation) -> dict:
        """Ends one authorisation of this mission. Revoking one already revoked writes nothing and answers its row, so
        a repeated request is harmless."""
        row = self.store.get("authorisation", args.authorisation_id)
        if row is None or row["mission_id"] != args.mission_id:
            raise LookupError(f"authorisation {args.authorisation_id} of mission {args.mission_id} not found")
        if row["revoked_at"] is not None:
            return {"change_group_id": None, "rows": 0, "summary": "already revoked", "id": row["id"],
                    "authorisation": _authorisation_view(row)}
        receipt = self._write([Op.update("authorisation", row["id"], {"revoked_at": self.store._now()})],
                              "authorisation revoked")
        return {**receipt, "authorisation": _authorisation_view(self.store.get("authorisation", row["id"]))}

    def _verify_result(self, args: VerifyResult) -> dict:
        mission = self.store.get("mission", args.mission_id)
        if mission is None:
            raise LookupError(f"mission {args.mission_id} not found")

        def still_done(conn) -> None:  # checked inside the write, so a change made meanwhile wins
            now = conn.execute("SELECT status, result FROM mission WHERE id = ?", (args.mission_id,)).fetchone()
            if args.verified and (now["status"] != "done" or now["result"] is None):
                raise TdahError("INVALID_ARGUMENTS", "only a done mission with a result can be verified")
        summary = "result verified" if args.verified else "result no longer verified"
        return self._write([Op.update("mission", args.mission_id, {"result_verified": int(args.verified)})], summary,
                           still_done)

    def _undo(self, args: Undo) -> dict:
        changes = self.store.changes(args.change_group_id)
        if self.actor == ACTOR:
            self._may_undo_documents(changes)
        self._may_undo_revocations(changes)
        self.store.undo(args.change_group_id, self.actor)
        for change in changes:  # a photo goes with its drop (decided 2026-12-14)
            if change["entity"] == "capture" and change["before"] is None and (change["after"] or {}).get("file_ref"):
                self.photos.delete(change["after"]["file_ref"])
        return {"change_group_id": args.change_group_id, "undone": True}

    # ── Mind map of an idea (spec §12.5) ─────────────────────────────────────

    def _idea(self, project_id: str) -> dict:
        """The idea project whose map is asked for: unknown is TDAH_NOT_FOUND, another kind INVALID_ARGUMENTS."""
        project = self.store.get("project", project_id)
        if project is None:
            raise LookupError(f"project {project_id} not found")
        if project["kind"] != "idea":
            raise TdahError("INVALID_ARGUMENTS", "only a project of kind idea has a map")
        return project

    def _add_idea_node(self, args: AddIdeaNode) -> dict:
        self._idea(args.project_id)
        if args.parent_id is not None:
            parent = self.store.get("idea_node", args.parent_id)
            if parent is None:
                raise LookupError(f"node {args.parent_id} not found")
            if parent["project_id"] != args.project_id:
                raise TdahError("INVALID_ARGUMENTS", "the parent node belongs to another idea")
            if parent["parent_id"] is not None:
                _map_refused("too_deep", "no more than two levels under a branch: add it under the branch's node")
            if parent["branch"] != args.branch:
                raise TdahError("INVALID_ARGUMENTS", f"a sub-node stays in its parent's branch, {parent['branch']}")
        nodes = self.store.rows("idea_node", project_id=args.project_id)
        if len(nodes) >= IDEA_MAP_MAX:
            _map_refused("map_full", f"the map is full ({IDEA_MAP_MAX} nodes): remove a node first")
        siblings = [n["position"] for n in nodes if (n["branch"], n["parent_id"]) == (args.branch, args.parent_id)]
        values = {"project_id": args.project_id, "branch": args.branch, "parent_id": args.parent_id, "label": args.label,
                  "position": max(siblings, default=-1) + 1}
        group = self.store.apply(self.actor, [Op.insert("idea_node", values)])
        return {"node_id": self.store.changes(group)[0]["entity_id"], "change_group_id": group}

    def _idea_node(self, node_id: str) -> dict:
        """A node of a map, whose project must still be of kind idea."""
        node = self.store.get("idea_node", node_id)
        if node is None:
            raise LookupError(f"node {node_id} not found")
        self._idea(node["project_id"])
        return node

    def _rename_idea_node(self, args: RenameIdeaNode) -> dict:
        self._idea_node(args.node_id)
        return {"change_group_id": self.store.apply(self.actor, [Op.update("idea_node", args.node_id,
                                                                           {"label": args.label})])}

    def _remove_idea_node(self, args: RemoveIdeaNode) -> dict:
        """The sub-nodes go first, so an undo puts the node back before them."""
        self._idea_node(args.node_id)
        children = sorted(self.store.rows("idea_node", parent_id=args.node_id), key=lambda n: n["position"])
        ops = [Op.delete("idea_node", child["id"]) for child in children] + [Op.delete("idea_node", args.node_id)]
        return {"change_group_id": self.store.apply(self.actor, ops)}

    def _get_idea_map(self, args: GetIdeaMap) -> dict:
        return idea_map_view(self.store, self._idea(args.project_id))

    # ── Reads ────────────────────────────────────────────────────────────────

    def _list_captures(self, args: ListCaptures) -> dict:
        return {"captures": self.store.rows("capture", **args.model_dump(exclude_none=True))}

    def _list_items(self, args: ListItems) -> dict:
        return {"items": self.store.rows("item", **args.model_dump(exclude_none=True))}

    def _list_groups(self, args: ListGroups) -> dict:
        return {"groups": self.store.rows("item_group")}

    def _list_projects(self, args: ListProjects) -> dict:
        return {"projects": [self._project_view(p)
                             for p in self.store.rows("project", **args.model_dump(exclude_none=True))]}

    def _get_project(self, args: GetProject) -> dict:
        found = self.store.get("project", args.project_id)
        if found is None:
            raise LookupError(f"project {args.project_id} not found")
        return {"project": self._project_view(found)}

    def _project_view(self, project: dict) -> dict:
        """A project with its steps in order, how many are done, and its missions (each saying if it has a document)."""
        steps = self.store.steps(project["id"])
        missions = [{**self._mission_view(m), "has_document": bool(self.store.rows("mission_document",
                                                                                     mission_id=m["id"]))}
                    for m in self.store.rows("mission", project_id=project["id"])]
        return {**project, "steps": steps, "steps_total": len(steps),
                "steps_done": sum(step["state"] == "done" for step in steps), "missions": missions}

    def _may_undo_documents(self, changes: list) -> None:
        """Undoing a document write is writing the document: the agent needs document.write still, and a verified
        document is the person's checked result, left as it is."""
        for change in changes:
            if change["entity"] != "mission_document":
                continue
            mission_id = (change["after"] or change["before"])["mission_id"]
            mission = self.store.get("mission", mission_id)
            if mission and mission["result_verified"]:
                raise TdahError("TDAH_UNDO_REFUSED", "the person verified this mission's document: it stays as it is")
            if not self._valid_authorisations(mission_id, "document.write"):
                message = f"undoing this document write needs the document.write authorisation of mission {mission_id}"
                raise TdahError("TDAH_NOT_AUTHORISED", message,
                                {"message": message, "mission_id": mission_id, "capability": "document.write"})

    def _may_undo_revocations(self, changes: list) -> None:
        """Undoing a revocation makes the row valid again: refused while another valid row holds that capability for
        that mission, so one revocation always ends the capability."""
        for change in changes:
            before, after = change["before"], change["after"]
            if change["entity"] != "authorisation" or not before or not after:
                continue
            if before["revoked_at"] is None and after["revoked_at"] is not None:
                others = [row for row in self._valid_authorisations(after["mission_id"], after["capability"])
                          if row["id"] != change["entity_id"]]
                if others:
                    raise TdahError("TDAH_UNDO_REFUSED", f"mission {after['mission_id']} holds {after['capability']} "
                                                         "again through a later grant: revoke that one instead")

    def _mission_view(self, mission: dict) -> dict:
        authorisations = [_authorisation_view(row) for row in self.store.rows("authorisation", mission_id=mission["id"])]
        shown = {**mission, "status_reason": EXPIRED_REASON} if self.store.question_expired(mission) else mission
        return {**shown, "result_verified": bool(mission["result_verified"]), "authorisations": authorisations}

    def _get_mission(self, args: GetMission) -> dict:
        found = self.store.get("mission", args.mission_id)
        if found is None:
            raise LookupError(f"mission {args.mission_id} not found")
        [document] = self.store.rows("mission_document", mission_id=found["id"]) or [None]
        pending = [{**action, "event": calendar_event(action["arguments"]) if action["tool"] == CALENDAR_CREATE else None}
                   for action in self.store.pending_actions(mission_id=found["id"], open_only=False)]
        return {"mission": {**self._mission_view(found), "document": document, "pending_actions": pending}}

    def _get_next_action(self, args: GetNextAction) -> dict:
        current = self.store.next_action()
        if current is None:
            return {"next_action": None}
        item = self.store.get("item", current["item_id"]) if current["item_id"] else None
        return {"next_action": {**current, "item": item, "alternatives": alternatives_view(self.store, current)}}


def _may_come_next(item: Optional[dict]) -> bool:
    """Whether an item may be an alternative to the next action: it exists, is open, and is a task or a deadline."""
    return item is not None and item["kind"] in NEXT_ACTION_KINDS and item["state"] == "open"


def alternatives_view(store: TdahStore, next_action: dict) -> list:
    """The stored alternatives as the app reads them, in order: each with its item row and reason, only those still
    open tasks or deadlines (filtered on read, nothing written)."""
    shown = []
    for alternative in next_action["alternatives"]:
        item = store.get("item", alternative["item_id"])
        if _may_come_next(item):
            shown.append({"item": item, "reason": alternative["reason"]})
    return shown


def _map_refused(reason: str, message: str) -> None:
    """A map write refused by its size rules, with the reason the app turns into its plain sentence."""
    raise TdahError("INVALID_ARGUMENTS", message, {"message": message, "reason": reason})


def idea_map_view(store: TdahStore, idea: dict) -> dict:
    """An idea's map as the agent and the app read it: the 5 branches in order, each with its nodes and their
    sub-nodes by position."""
    nodes = sorted(store.rows("idea_node", project_id=idea["id"]), key=lambda n: (n["position"], n["created_at"], n["id"]))

    def under(branch: str, parent_id: Optional[str]) -> list:
        return [{"id": n["id"], "label": n["label"], "children": under(branch, n["id"])}
                for n in nodes if n["branch"] == branch and n["parent_id"] == parent_id]
    return {"project_id": idea["id"], "title": idea["title"], "count": len(nodes), "max": IDEA_MAP_MAX,
            "branches": [{"branch": branch, "label": label, "nodes": under(branch, None)}
                         for branch, label in IDEA_BRANCHES]}


def _not_verified(conn, mission_id: str) -> None:
    row = conn.execute("SELECT result_verified FROM mission WHERE id = ?", (mission_id,)).fetchone()
    if row is None or row["result_verified"]:
        raise TdahError("INVALID_ARGUMENTS", "the person verified this mission's result: it acts for nothing more")


class _AlreadyGranted(Exception):
    """A valid row for this mission and capability exists: the grant writes nothing."""


class _MissionChanged(Exception):
    """The mission's status changed between the grant's read and its write: the grant is worked out again."""


def _authorisation_view(row: dict) -> dict:
    return {**row, "valid": row["revoked_at"] is None}


class _DryRun(Exception):
    """Stops a write inside its transaction once every check passed: nothing is written."""


def _dry_run(conn) -> None:
    raise _DryRun()


class _Frozen(TdahTools):
    """Runs one mission write with `guard` after the capability check: for a proposal, a dry run; for the person's
    confirmation, the claim of that one frozen action. Only for the given mission. The capability must be valid at
    both moments (decided 2026-12-17, #80): a capability the person never granted or revoked is refused even with
    their confirmation, and a proposal for it blocks the mission like the write would."""

    def __init__(self, tools: TdahTools, mission_id: str, guard: Callable, actor: str = ACTOR,
                 extra_ops: Optional[list] = None):
        super().__init__(tools.store, actor=actor, photos=tools.photos)
        self._mission_id = mission_id
        self._guard = guard
        self._extra_ops = extra_ops or []

    def _write(self, ops: list, summary: str, guard: Optional[Callable] = None) -> dict:
        """The frozen write, with the mission's new state in the same change group."""
        return super()._write(ops + self._extra_ops, summary, guard)

    def _checked(self, mission_id: Optional[str], capability: str) -> Optional[Callable]:
        if mission_id != self._mission_id:
            raise TdahError("INVALID_ARGUMENTS", "the action's mission_id must be the proposal's")
        if self._guard is _dry_run:
            self._authorise(mission_id, capability)
        still_authorised, guard = self._still_authorised(mission_id, capability), self._guard

        def checked(conn) -> None:
            still_authorised(conn)
            guard(conn)
        return checked


ITEM_CHANGED = "the item changed since it was read"


class _Unchanged(TdahTools):
    """Runs one item write guarded by the item's updated_at as read."""

    def __init__(self, tools: TdahTools, item_id: str, expected_updated_at: str):
        super().__init__(tools.store, actor=tools.actor, photos=tools.photos)
        self._item_id = item_id
        self._expected = expected_updated_at

    def _write(self, ops: list, summary: str, guard: Optional[Callable] = None) -> dict:
        def unchanged(conn) -> None:
            row = conn.execute("SELECT updated_at FROM item WHERE id = ?", (self._item_id,)).fetchone()
            if row is None or row["updated_at"] != self._expected:
                raise TdahError("INVALID_ARGUMENTS", ITEM_CHANGED, {"changed": True})
            if guard is not None:
                guard(conn)
        return super()._write(ops, summary, unchanged)


_instances: dict[str, TdahTools] = {}


def photo_dir(db_path: str) -> str:
    """Photo files live next to the TDAH database, so they share its volume and its backups."""
    return os.path.join(os.path.dirname(os.path.abspath(db_path)), "tdah-photos")


def tools_for(actor: str) -> TdahTools:
    """The tools on the default file, writing as `actor` (the app writes as `user`)."""
    return TdahTools(default_tools().store, actor=actor)


def default_tools() -> TdahTools:
    """The agent's tools on the file named by TDAH_DB_PATH (read at call time), one instance per path."""
    path = os.environ.get("TDAH_DB_PATH", "/data/tdah.db")
    if path not in _instances:
        _instances[path] = TdahTools(TdahStore(path))
    return _instances[path]
