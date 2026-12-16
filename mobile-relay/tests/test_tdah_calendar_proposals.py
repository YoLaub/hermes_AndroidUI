"""Calendar appointments the agent proposes for a mission (issue #73, SPEC-tdah-hermes §5.4): the relay checks
calendar.write and freezes the event; the phone writes it once the person confirms, then reports what happened."""
import sys
from datetime import datetime, timedelta, timezone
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
    {"location": "x" * 201}, {"location": ""}, {"location": "   "},
    {"start": "\u0662\u0660\u0662\u0666-12-18T14:30"}, {"start": "\uff12\uff10\uff12\uff16-12-18T14:30"},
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


# ── The person's confirmation: the phone claims the event, the relay writes no calendar ──

def app(tools):
    return TdahTools(tools.store, actor="user", photos=tools.photos)


def claim(tools, confirmation_id):
    return app(tools).run_app("app_confirm", {"confirmation_id": confirmation_id})


def refused_claim(tools, confirmation_id):
    with pytest.raises(TdahError) as caught:
        claim(tools, confirmation_id)
    return caught.value


def claimed(tools):
    mission_id = granted_mission(tools)
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    return mission_id, confirmation_id, claim(tools, confirmation_id)


def test_confirming_claims_the_frozen_event_once_for_the_phone(tools):
    mission_id, confirmation_id, receipt = claimed(tools)
    assert receipt["event"] == EVENT and receipt["tool"] == "calendar_create"
    assert receipt["confirmation_id"] == confirmation_id and receipt["mission_id"] == mission_id
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("running", "Rendez-vous en cours de création")
    assert found["pending_actions"][0]["status"] == "confirmed"
    changes = tools.store.changes(receipt["change_group_id"])
    assert [(c["entity"], c["actor"]) for c in changes] == [("mission", "user")]
    assert refused_claim(tools, confirmation_id).code == "TDAH_NOT_FOUND"
    assert tools.store.count("item") == 0 and tools.store.count("mission_document") == 0


def test_a_claim_needs_calendar_write_still_and_leaves_the_proposal_open(tools):
    mission_id = granted_mission(tools)
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    [row] = tools.store.rows("authorisation", mission_id=mission_id)
    tools.store.apply("user", [Op.update("authorisation", row["id"], {"revoked_at": "2026-12-16T10:00:00+00:00"})])
    assert refused_claim(tools, confirmation_id).code == "TDAH_NOT_AUTHORISED"
    assert tools.store.open_pending_action(confirmation_id)
    assert mission(tools, mission_id)["status_reason"] == REASON
    grant(tools, mission_id)
    assert claim(tools, confirmation_id)["event"] == EVENT


def test_a_rejected_unknown_or_verified_proposal_is_not_claimed(tools):
    mission_id = granted_mission(tools)
    rejected = propose(tools, mission_id).payload["confirmation_id"]
    assert tools.store.reject_pending_action(rejected)
    assert refused_claim(tools, rejected).code == "TDAH_NOT_FOUND"
    assert refused_claim(tools, "nope").code == "TDAH_NOT_FOUND"
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    tools.store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    assert refused_claim(tools, confirmation_id).code == "INVALID_ARGUMENTS"
    assert tools.store.open_pending_action(confirmation_id)


def test_the_agent_cannot_claim(tools):
    mission_id = granted_mission(tools)
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    with pytest.raises(TdahError) as caught:
        tools.run_app("app_confirm", {"confirmation_id": confirmation_id})
    assert caught.value.code == "TDAH_NOT_AUTHORISED" and tools.store.open_pending_action(confirmation_id)


def test_a_claim_does_not_overwrite_a_newer_report(tools):
    mission_id = granted_mission(tools)
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="needs_decision", reason="Plus récent")
    receipt = claim(tools, confirmation_id)
    assert receipt["event"] == EVENT and receipt["change_group_id"] is None
    assert mission(tools, mission_id)["status_reason"] == "Plus récent"
    assert mission(tools, mission_id)["pending_actions"][0]["status"] == "confirmed"


# ── The phone reports what happened ──────────────────────────────────────────

def report(tools, confirmation_id, outcome, **extra):
    return app(tools).run_app("app_calendar_outcome", {"confirmation_id": confirmation_id, "outcome": outcome, **extra})


def refused_report(tools, confirmation_id, outcome="created", **extra):
    with pytest.raises(TdahError) as caught:
        report(tools, confirmation_id, outcome, **extra)
    return caught.value


@pytest.mark.parametrize("outcome, extra, status, reason", [
    ("created", {}, "running", "Rendez-vous créé : Dentiste, le 18 décembre 2026 à 14 h 30"),
    ("failed", {}, "needs_decision", "Le rendez-vous n'a pas pu être créé"),
    ("failed", {"detail": "Calendrier introuvable"}, "needs_decision",
     "Le rendez-vous n'a pas pu être créé : Calendrier introuvable"),
    ("unknown", {}, "needs_decision", "Je ne sais pas si le rendez-vous a été créé : vérifie ton calendrier"),
])
def test_the_phone_reports_the_outcome_once_and_the_mission_tells_it(tools, outcome, extra, status, reason):
    mission_id, confirmation_id, _ = claimed(tools)
    receipt = report(tools, confirmation_id, outcome, **extra)
    assert receipt["outcome"] == outcome and receipt["confirmation_id"] == confirmation_id
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == (status, reason)
    assert found["pending_actions"][0]["outcome"] == outcome
    assert [(c["entity"], c["actor"]) for c in tools.store.changes(receipt["change_group_id"])] == [("mission", "user")]
    assert refused_report(tools, confirmation_id, outcome).code == "TDAH_NOT_FOUND"
    assert mission(tools, mission_id)["status_reason"] == reason


def test_a_whole_hour_reads_naturally(tools):
    mission_id = granted_mission(tools)
    confirmation_id = propose(tools, mission_id, start="2026-01-05T09:00", end="2026-01-05T10:00").payload[
        "confirmation_id"]
    claim(tools, confirmation_id)
    report(tools, confirmation_id, "created")
    assert mission(tools, mission_id)["status_reason"] == "Rendez-vous créé : Dentiste, le 5 janvier 2026 à 9 h"


def test_an_outcome_needs_a_claimed_appointment(tools):
    mission_id = granted_mission(tools)
    open_one = propose(tools, mission_id).payload["confirmation_id"]
    assert refused_report(tools, open_one).code == "TDAH_NOT_FOUND"
    assert refused_report(tools, "nope").code == "TDAH_NOT_FOUND"
    assert tools.store.reject_pending_action(open_one)
    assert refused_report(tools, open_one).code == "TDAH_NOT_FOUND"
    grant(tools, mission_id, "items.write")
    other = error_of(tools, "tdah_propose_action", mission_id=mission_id, tool="tdah_create_item",
                     arguments={"kind": "task", "title": "x"}, reason="Ok ?").payload["confirmation_id"]
    claim(tools, other)
    assert refused_report(tools, other).code == "TDAH_NOT_FOUND"


@pytest.mark.parametrize("outcome, extra", [
    ("maybe", {}), ("failed", {"detail": "   "}), ("failed", {"detail": "x" * 301}),
    ("created", {"detail": "Ok"}), ("unknown", {"detail": "Plantage"}), ("failed", {"event_id": "42"}),
])
def test_an_outcome_is_one_of_three_with_a_detail_only_on_failure(tools, outcome, extra):
    mission_id, confirmation_id, _ = claimed(tools)
    assert refused_report(tools, confirmation_id, outcome, **extra).code == "INVALID_ARGUMENTS"
    assert mission(tools, mission_id)["pending_actions"][0]["outcome"] is None


def test_the_agent_cannot_report_an_outcome(tools):
    _, confirmation_id, _ = claimed(tools)
    assert "app_calendar_outcome" not in {tool["name"] for tool in TOOLS}
    with pytest.raises(TdahError) as caught:
        tools.run_app("app_calendar_outcome", {"confirmation_id": confirmation_id, "outcome": "created"})
    assert caught.value.code == "TDAH_NOT_AUTHORISED"
    assert error_of(tools, "app_calendar_outcome", confirmation_id=confirmation_id, outcome="created").code \
        == "INVALID_ARGUMENTS"


def test_an_outcome_leaves_a_verified_mission_as_it_is(tools):
    mission_id, confirmation_id, _ = claimed(tools)
    tools.store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    receipt = report(tools, confirmation_id, "created")
    assert receipt["change_group_id"] is None
    found = mission(tools, mission_id)
    assert found["status_reason"] == "Rendez-vous en cours de création" and found["pending_actions"][0]["outcome"] \
        == "created"


# ── The person cancels an appointment the phone created ──────────────────────

def cancel(tools, confirmation_id):
    return app(tools).run_app("app_calendar_cancelled", {"confirmation_id": confirmation_id})


def refused_cancel(tools, confirmation_id):
    with pytest.raises(TdahError) as caught:
        cancel(tools, confirmation_id)
    return caught.value


def test_a_created_appointment_is_cancelled_once(tools):
    mission_id, confirmation_id, _ = claimed(tools)
    report(tools, confirmation_id, "created")
    receipt = cancel(tools, confirmation_id)
    assert receipt["outcome"] == "cancelled" and receipt["confirmation_id"] == confirmation_id
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("needs_decision", "Rendez-vous annulé : Dentiste")
    assert found["pending_actions"][0]["outcome"] == "cancelled"
    assert [(c["entity"], c["actor"]) for c in tools.store.changes(receipt["change_group_id"])] == [("mission", "user")]
    assert refused_cancel(tools, confirmation_id).code == "TDAH_NOT_FOUND"


@pytest.mark.parametrize("before", [None, "failed", "unknown"])
def test_only_a_created_appointment_can_be_cancelled(tools, before):
    mission_id, confirmation_id, _ = claimed(tools)
    if before:
        report(tools, confirmation_id, before)
    assert refused_cancel(tools, confirmation_id).code == "TDAH_NOT_FOUND"
    assert mission(tools, mission_id)["pending_actions"][0]["outcome"] == before


def test_the_agent_cannot_cancel(tools):
    _, confirmation_id, _ = claimed(tools)
    report(tools, confirmation_id, "created")
    with pytest.raises(TdahError) as caught:
        tools.run_app("app_calendar_cancelled", {"confirmation_id": confirmation_id})
    assert caught.value.code == "TDAH_NOT_AUTHORISED"
    assert "app_calendar_cancelled" not in {tool["name"] for tool in TOOLS}


# ── Rejection and expiry, as for every proposal ──────────────────────────────

def test_a_rejected_appointment_is_never_handed_to_the_phone(tools):
    mission_id = granted_mission(tools)
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    assert tools.store.reject_pending_action(confirmation_id)
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("needs_decision", "Action refusée")
    assert found["pending_actions"][0]["status"] == "rejected"
    assert refused_claim(tools, confirmation_id).code == "TDAH_NOT_FOUND"
    assert refused_report(tools, confirmation_id).code == "TDAH_NOT_FOUND"


def test_an_appointment_expires_after_seven_days(tmp_path):
    now = [datetime(2026, 12, 16, 9, 0, tzinfo=timezone.utc)]
    tools = TdahTools(TdahStore(str(tmp_path / "tdah.db"), clock=lambda: now[0]))
    mission_id = granted_mission(tools)
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    now[0] += timedelta(days=7, seconds=1)
    assert tools.store.pending_actions() == []
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("needs_decision", "Proposition expirée")
    assert found["pending_actions"][0]["status"] == "expired"
    assert refused_claim(tools, confirmation_id).code == "TDAH_NOT_FOUND"
    assert not tools.store.reject_pending_action(confirmation_id)


# ── The person's decisions are not the agent's to undo ───────────────────────

def agent_undo_refused(tools, group):
    with pytest.raises(TdahError) as caught:
        call(tools, "tdah_undo", change_group_id=group)
    return caught.value.code


def test_the_agent_cannot_undo_what_the_person_and_the_phone_decided(tools):
    mission_id, confirmation_id, claim_receipt = claimed(tools)
    created = report(tools, confirmation_id, "created")
    cancelled = cancel(tools, confirmation_id)
    groups = [cancelled["change_group_id"], created["change_group_id"], claim_receipt["change_group_id"]]
    for group in groups:  # newest first
        assert agent_undo_refused(tools, group) == "TDAH_UNDO_REFUSED"
        app(tools).run("tdah_undo", {"change_group_id": group})
    assert mission(tools, mission_id)["status_reason"] == REASON


def test_the_agent_cannot_undo_a_failed_report_nor_a_rejection(tools):
    _, confirmation_id, _ = claimed(tools)
    failed = report(tools, confirmation_id, "failed")
    assert agent_undo_refused(tools, failed["change_group_id"]) == "TDAH_UNDO_REFUSED"
    mission_id = granted_mission(tools)
    assert tools.store.reject_pending_action(propose(tools, mission_id).payload["confirmation_id"])
    [rejection] = [g for g in tools.store.change_groups() if g["actor"] == "user"][:1]
    assert agent_undo_refused(tools, rejection["change_group_id"]) == "TDAH_UNDO_REFUSED"
