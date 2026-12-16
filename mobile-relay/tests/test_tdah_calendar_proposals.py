"""Calendar appointments the agent proposes for a mission (issue #73, SPEC-tdah-hermes §5.4): the relay checks
calendar.write and freezes the event; the phone writes it once the person confirms, then reports what happened."""
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from tdah_store import Op, TdahStore
from tdah_tools import TOOLS, TdahError, TdahTools

REASON = "Je propose ce rendez-vous chez le dentiste : tu valides ?"
EVENT = {"title": "Dentiste", "start": "2026-12-18T14:30", "end": "2026-12-18T15:00", "location": "12 rue Haute"}


@pytest.fixture
def tools(tmp_path):
    return TdahTools(TdahStore(str(tmp_path / "tdah.db")))


def call(tools, tool, /, **args):
    return tools.call("tdah", tool, args)


def error_of(tools, tool, /, **args):
    with pytest.raises(TdahError) as caught:
        tools.call("tdah", tool, args)
    return caught.value


def new_mission(tools):
    project_id = call(tools, "tdah_upsert_project", title="Soins", kind="digital", outcome="Un rendez-vous pris")["id"]
    return call(tools, "tdah_create_mission", project_id=project_id, goal="Prendre rendez-vous",
                limits="Rien sans mon accord")["id"]


def grant(tools, mission_id, capability="calendar.write"):
    group = tools.store.apply("user", [Op.insert("authorisation", {
        "mission_id": mission_id, "capability": capability, "granted_at": "2026-12-16T09:00:00+00:00"})])
    return tools.store.changes(group)[0]["entity_id"]


def mission(tools, mission_id):
    return call(tools, "tdah_get_mission", mission_id=mission_id)["mission"]


def propose(tools, mission_id, /, reason=REASON, **event):
    return error_of(tools, "tdah_propose_calendar_event", mission_id=mission_id, reason=reason, **{**EVENT, **event})


def granted_mission(tools):
    mission_id = new_mission(tools)
    grant(tools, mission_id)
    return mission_id


# ── The agent's proposal ─────────────────────────────────────────────────────

def test_the_tool_is_offered_and_tells_the_agent_nothing_is_created_yet():
    [tool] = [t for t in TOOLS if t["name"] == "tdah_propose_calendar_event"]
    description = tool["description"]
    assert "nothing is created" in description.lower() and "tdah_get_mission" in description
    assert set(tool["inputSchema"]["required"]) == {"mission_id", "title", "start", "end", "reason"}
    assert "location" in tool["inputSchema"]["properties"]


def test_a_granted_proposal_writes_nothing_and_freezes_the_event(tools):
    mission_id = granted_mission(tools)
    refused = propose(tools, mission_id)
    assert refused.code == "TDAH_VALIDATION_REQUIRED"
    assert refused.payload["confirmation_id"] and refused.payload["question"] == REASON
    assert refused.payload["mission_id"] == mission_id and refused.payload["tool"] == "calendar_create"
    [pending] = tools.store.pending_actions()
    assert pending["id"] == refused.payload["confirmation_id"] and pending["tool"] == "calendar_create"
    assert pending["arguments"] == {**EVENT, "mission_id": mission_id}
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("needs_decision", REASON)


def test_a_proposal_without_calendar_write_blocks_the_mission(tools):
    mission_id = new_mission(tools)
    grant(tools, mission_id, "items.write")
    refused = propose(tools, mission_id)
    assert refused.code == "TDAH_NOT_AUTHORISED" and refused.payload["capability"] == "calendar.write"
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("blocked", "Autorisation manquante : calendar.write")
    assert tools.store.pending_actions(open_only=False) == []


def test_a_revoked_calendar_write_counts_as_missing(tools):
    mission_id = new_mission(tools)
    aid = grant(tools, mission_id)
    tools.store.apply("user", [Op.update("authorisation", aid, {"revoked_at": "2026-12-16T10:00:00+00:00"})])
    assert propose(tools, mission_id).code == "TDAH_NOT_AUTHORISED"


def test_a_proposal_for_an_unknown_or_verified_mission_is_refused(tools):
    assert propose(tools, "nope").code == "TDAH_NOT_FOUND"
    mission_id = granted_mission(tools)
    tools.store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    assert propose(tools, mission_id).code == "INVALID_ARGUMENTS"
    assert tools.store.pending_actions(open_only=False) == []


def test_a_proposal_does_not_clear_a_block_for_another_missing_authorisation(tools):
    mission_id = granted_mission(tools)
    error_of(tools, "tdah_write_mission_document", mission_id=mission_id, content="Madame")
    assert propose(tools, mission_id).code == "TDAH_NOT_AUTHORISED"
    assert mission(tools, mission_id)["status_reason"] == "Autorisation manquante : document.write"
    assert tools.store.pending_actions(open_only=False) == []


@pytest.mark.parametrize("event", [
    {"title": ""}, {"title": "   "}, {"title": "x" * 201},
    {"start": "2026-12-18"}, {"start": "2026-12-18T14:30:00"}, {"start": "2026-12-18T14:30+01:00"},
    {"start": "2026-12-18T14:30Z"}, {"start": "2026-02-30T10:00"}, {"start": "2026-12-18T25:00"},
    {"end": "2026-12-18T14:30"}, {"end": "2026-12-18T14:00"}, {"end": "2026-12-19T14:31"},
    {"location": "x" * 201},
])
def test_the_event_must_be_a_real_local_slot(tools, event):
    mission_id = granted_mission(tools)
    assert propose(tools, mission_id, **event).code == "INVALID_ARGUMENTS"
    assert tools.store.pending_actions(open_only=False) == []


def test_the_reason_is_a_real_question(tools):
    mission_id = granted_mission(tools)
    for reason in ("", "   ", "x" * 1001):
        assert propose(tools, mission_id, reason=reason).code == "INVALID_ARGUMENTS"


def test_a_full_day_and_no_location_are_accepted(tools):
    mission_id = granted_mission(tools)
    args = {k: v for k, v in EVENT.items() if k != "location"}
    with pytest.raises(TdahError) as caught:
        call(tools, "tdah_propose_calendar_event", mission_id=mission_id, reason=REASON,
             **{**args, "start": "2026-12-18T00:00", "end": "2026-12-19T00:00"})
    assert caught.value.code == "TDAH_VALIDATION_REQUIRED"
    assert "location" not in tools.store.pending_actions()[0]["arguments"]


def test_a_revocation_made_during_the_proposal_wins(tools, monkeypatch):
    mission_id = granted_mission(tools)
    authorise = tools._authorise

    def then_revoke(mission, capability):
        authorise(mission, capability)
        [row] = tools.store.rows("authorisation", mission_id=mission_id)
        tools.store.apply("user", [Op.update("authorisation", row["id"], {"revoked_at": "2026-12-16T10:00:00+00:00"})])
    monkeypatch.setattr(tools, "_authorise", then_revoke)
    assert propose(tools, mission_id).code == "TDAH_NOT_AUTHORISED"
    assert tools.store.pending_actions(open_only=False) == []
    assert mission(tools, mission_id)["status_reason"] is None


def test_the_mission_lists_the_proposed_appointment(tools):
    mission_id = granted_mission(tools)
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    [shown] = mission(tools, mission_id)["pending_actions"]
    assert (shown["id"], shown["tool"], shown["status"], shown["reason"]) == (confirmation_id, "calendar_create",
                                                                              "open", REASON)
    assert shown["event"] == EVENT
