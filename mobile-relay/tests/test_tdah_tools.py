"""The TDAH agent's tools (SPEC-tdah-hermes §5.1): direct undoable writes with a receipt, honest errors, and only
the `tdah` profile may use them."""
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from tdah_store import Op, TdahStore
from tdah_tools import TOOLS, TdahError, TdahTools


@pytest.fixture
def tools(tmp_path):
    return TdahTools(TdahStore(str(tmp_path / "tdah.db")))


def call(tools, tool, /, **args):
    return tools.call("tdah", tool, args)


def error_of(tools, tool, /, profile="tdah", **args):
    with pytest.raises(TdahError) as caught:
        tools.call(profile, tool, args)
    return caught.value


def new_item(tools, **kw):
    return call(tools, "tdah_create_item", **{"kind": "task", "title": "Appeler le garage", **kw})["id"]


# ── Contract ─────────────────────────────────────────────────────────────────

def test_every_tool_of_this_step_is_exposed_with_a_json_schema():
    names = {tool["name"] for tool in TOOLS}
    assert names == {"tdah_add_capture", "tdah_update_capture", "tdah_create_item", "tdah_update_item",
                     "tdah_group_items", "tdah_set_next_action", "tdah_list_captures", "tdah_list_items",
                     "tdah_get_next_action", "tdah_undo", "tdah_add_capture_with_items", "tdah_list_groups",
                     "tdah_upsert_project", "tdah_list_projects", "tdah_create_mission",
                     "tdah_report_mission_status", "tdah_get_mission", "tdah_write_mission_document",
                     "tdah_propose_action", "tdah_propose_calendar_event", "tdah_get_idea_map",
                     "tdah_add_idea_node", "tdah_rename_idea_node", "tdah_remove_idea_node",
                     "tdah_put_in_project"}
    assert all(tool["description"] and tool["inputSchema"]["type"] == "object" for tool in TOOLS)


def test_only_the_tdah_profile_may_use_them(tools):
    for profile in ("john", "mario", "", None):
        assert error_of(tools, "tdah_list_items", profile=profile).code == "PROFILE_DENIED"


def test_unknown_tool_and_bad_arguments_are_invalid(tools):
    assert error_of(tools, "tdah_delete_item", id="x").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_create_item", kind="task").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_create_item", kind="task", title="x", extra=1).code == "INVALID_ARGUMENTS"


# ── Captures ─────────────────────────────────────────────────────────────────

def test_a_capture_is_stored_as_received_with_a_receipt(tools):
    receipt = call(tools, "tdah_add_capture", source="voice", raw_text="Penser au garage avant jeudi")
    assert receipt["change_group_id"] and receipt["rows"] == 1
    [capture] = call(tools, "tdah_list_captures")["captures"]
    assert capture["id"] == receipt["id"] and capture["status"] == "new" and capture["source"] == "voice"


def test_a_capture_can_be_kept_as_is_without_making_a_task(tools):
    capture_id = call(tools, "tdah_add_capture", source="text", raw_text="Une idée en l'air")["id"]
    call(tools, "tdah_update_capture", id=capture_id, status="kept")
    assert call(tools, "tdah_list_captures", status="kept")["captures"][0]["id"] == capture_id
    assert call(tools, "tdah_list_items")["items"] == []


def test_only_a_photo_capture_has_a_file(tools):
    assert error_of(tools, "tdah_add_capture", source="voice", raw_text="x", file_ref="a.m4a").code \
        == "INVALID_ARGUMENTS"


JPEG = b"\xff\xd8\xff\xe0" + b"\x00" * 64


def test_a_photo_capture_points_to_a_photo_the_relay_stored(tools):
    ref = tools.photos.save(JPEG, "image/jpeg")
    receipt = call(tools, "tdah_add_capture_with_items", source="photo", raw_text="Courrier de la mairie",
                   file_ref=ref, items=[{"kind": "task", "title": "Renouveler la carte d'identité"}])
    assert tools.store.get("capture", receipt["id"])["file_ref"] == ref
    assert error_of(tools, "tdah_add_capture", source="photo", raw_text="x").code == "INVALID_ARGUMENTS"
    for unknown in ("0" * 32 + ".jpg", "uploads/ticket.jpg", "../tdah.db"):
        assert error_of(tools, "tdah_add_capture", source="photo", file_ref=unknown).code == "INVALID_ARGUMENTS"
        assert error_of(tools, "tdah_add_capture_with_items", source="photo", file_ref=unknown, items=[]).code \
            == "INVALID_ARGUMENTS"


def test_a_photo_belongs_to_one_drop_only(tools):
    ref = tools.photos.save(JPEG, "image/jpeg")
    call(tools, "tdah_add_capture", source="photo", file_ref=ref)
    assert error_of(tools, "tdah_add_capture", source="photo", file_ref=ref).code == "INVALID_ARGUMENTS"


def test_undoing_a_photo_drop_deletes_its_file_and_a_later_change_does_not(tools):
    ref = tools.photos.save(JPEG, "image/jpeg")
    receipt = call(tools, "tdah_add_capture_with_items", source="photo", file_ref=ref,
                   items=[{"kind": "task", "title": "Renouveler la carte d'identité"}])
    later = call(tools, "tdah_set_next_action", item_id=receipt["item_ids"][0], reason="Seule tâche ouverte.")
    call(tools, "tdah_undo", change_group_id=later["change_group_id"])
    assert tools.photos.exists(ref)
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    assert not tools.photos.exists(ref)


def test_a_refused_undo_keeps_the_photo(tools):
    ref = tools.photos.save(JPEG, "image/jpeg")
    receipt = call(tools, "tdah_add_capture", source="photo", file_ref=ref)
    call(tools, "tdah_update_capture", id=receipt["id"], status="kept")
    assert error_of(tools, "tdah_undo", change_group_id=receipt["change_group_id"]).code == "TDAH_UNDO_REFUSED"
    assert tools.photos.exists(ref)


# ── One drop, one change group ───────────────────────────────────────────────

def drop(tools, items, **kw):
    return call(tools, "tdah_add_capture_with_items",
                **{"source": "text", "raw_text": "garage jeudi, et une app de jardinage", "items": items, **kw})


def test_a_drop_stores_the_capture_its_items_and_its_status_in_one_change_group(tools):
    receipt = drop(tools, [{"kind": "task", "title": "Garage", "due_at": "2026-12-17"},
                           {"kind": "idea", "title": "App de jardinage"}])
    [capture] = call(tools, "tdah_list_captures")["captures"]
    items = call(tools, "tdah_list_items")["items"]
    assert capture["id"] == receipt["id"] and capture["status"] == "processed"
    assert {i["capture_id"] for i in items} == {capture["id"]} and {i["kind"] for i in items} == {"task", "idea"}
    assert sorted(receipt["item_ids"]) == sorted(i["id"] for i in items) and receipt["rows"] == 4
    [group] = tools.store.change_groups()
    assert group["change_group_id"] == receipt["change_group_id"] and group["titles"] == ["Garage", "App de jardinage"]
    assert group["counts"] == {"capture": {"insert": 1, "update": 1}, "item": {"insert": 2}}


def test_a_drop_without_items_is_kept(tools):
    receipt = drop(tools, [])
    assert call(tools, "tdah_list_captures")["captures"][0]["status"] == "kept" and receipt["item_ids"] == []
    assert call(tools, "tdah_list_items")["items"] == []


def test_a_drop_follows_the_item_rules_and_writes_nothing_when_one_item_breaks_them(tools):
    drop(tools, [{"kind": "deadline", "title": "Dossier", "due_uncertain": True, "due_hint": "début de semaine ?"}])
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["due_uncertain"] == 1 and item["due_at"] is None and item["due_hint"] == "début de semaine ?"
    bad = [{"kind": "task", "title": "ok"}, {"kind": "task", "title": "x", "due_uncertain": True, "due_at": "2026-12-14"}]
    error = error_of(tools, "tdah_add_capture_with_items", source="text", raw_text="y", items=bad)
    assert error.code == "INVALID_ARGUMENTS" and "due_hint" in error.message
    assert error_of(tools, "tdah_add_capture_with_items", source="text", items=[{"kind": "task", "title": "x",
                                                                                  "capture_id": "c"}]).code \
        == "INVALID_ARGUMENTS"
    assert len(call(tools, "tdah_list_captures")["captures"]) == 1 and len(call(tools, "tdah_list_items")["items"]) == 1


def test_the_drop_tool_schema_has_no_reference_to_resolve(tools):
    [tool] = [t for t in TOOLS if t["name"] == "tdah_add_capture_with_items"]
    assert "$ref" not in str(tool["inputSchema"]) and "$defs" not in tool["inputSchema"]
    assert tool["inputSchema"]["properties"]["items"]["items"]["properties"]["kind"]["enum"]


def test_undoing_a_drop_removes_the_capture_and_its_items_together(tools):
    receipt = drop(tools, [{"kind": "task", "title": "Garage"}, {"kind": "idea", "title": "App"}])
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    assert call(tools, "tdah_list_captures")["captures"] == [] and call(tools, "tdah_list_items")["items"] == []


def test_a_drop_whose_item_changed_since_cannot_be_undone(tools):
    receipt = drop(tools, [{"kind": "task", "title": "Garage"}])
    call(tools, "tdah_update_item", id=receipt["item_ids"][0], state="done")
    assert error_of(tools, "tdah_undo", change_group_id=receipt["change_group_id"]).code == "TDAH_UNDO_REFUSED"
    assert len(call(tools, "tdah_list_captures")["captures"]) == 1 and len(call(tools, "tdah_list_items")["items"]) == 1


# ── Items ────────────────────────────────────────────────────────────────────

def test_a_task_and_an_idea_from_one_capture_stay_distinct(tools):
    capture_id = call(tools, "tdah_add_capture", source="text", raw_text="garage jeudi, et une app de jardinage")["id"]
    new_item(tools, capture_id=capture_id)
    new_item(tools, kind="idea", title="App de jardinage", capture_id=capture_id)
    assert {i["kind"] for i in call(tools, "tdah_list_items")["items"]} == {"task", "idea"}
    assert [i["title"] for i in call(tools, "tdah_list_items", kind="idea")["items"]] == ["App de jardinage"]


def test_an_uncertain_date_keeps_the_words_and_no_date(tools):
    item_id = new_item(tools, due_uncertain=True, due_hint="début de semaine prochaine ?")
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["id"] == item_id and item["due_uncertain"] == 1 and item["due_at"] is None
    error = error_of(tools, "tdah_create_item", kind="task", title="x", due_uncertain=True, due_at="2026-12-14")
    assert error.code == "INVALID_ARGUMENTS" and "due_hint" in error.message


def test_dates_are_checked(tools):
    assert error_of(tools, "tdah_create_item", kind="deadline", title="x", due_at="jeudi").code == "INVALID_ARGUMENTS"
    new_item(tools, due_at="2026-12-17")
    new_item(tools, due_at="2026-12-17T09:00")


def test_the_agent_gives_a_reason_when_it_postpones_or_abandons(tools):
    item_id = new_item(tools)
    for state in ("postponed", "abandoned"):
        assert error_of(tools, "tdah_update_item", id=item_id, state=state).code == "INVALID_ARGUMENTS"
    call(tools, "tdah_update_item", id=item_id, state="postponed", state_reason="Il manque le devis",
         postponed_until="2026-12-19")
    assert call(tools, "tdah_list_items", state="postponed")["items"][0]["state_reason"] == "Il manque le devis"


def test_delegating_names_who_takes_it(tools):
    item_id = new_item(tools)
    for missing in ({}, {"delegated_to": "  "}):
        assert error_of(tools, "tdah_update_item", id=item_id, state="delegated", **missing).code == "INVALID_ARGUMENTS"
    call(tools, "tdah_update_item", id=item_id, state="delegated", delegated_to="Léa")
    assert call(tools, "tdah_list_items", state="delegated")["items"][0]["delegated_to"] == "Léa"


def test_unknown_rows_are_not_found(tools):
    assert error_of(tools, "tdah_update_item", id="missing", title="x").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_create_item", kind="task", title="x", capture_id="missing").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_set_next_action", item_id="missing", reason="x").code == "TDAH_NOT_FOUND"


def test_there_is_no_tool_to_delete(tools):
    assert not any("delete" in tool["name"] for tool in TOOLS)


def test_grouping_creates_the_group_once_and_can_be_undone(tools):
    a, b = new_item(tools), new_item(tools, title="Envoyer l'attestation")
    receipt = call(tools, "tdah_group_items", item_ids=[a, b], group_name="Paperasse santé")
    items = call(tools, "tdah_list_items")["items"]
    assert len({i["group_id"] for i in items}) == 1 and receipt["rows"] == 3
    c = new_item(tools, title="Mutuelle")
    reuse = call(tools, "tdah_group_items", item_ids=[c], group_id=items[0]["group_id"])
    assert len({i["group_id"] for i in call(tools, "tdah_list_items")["items"]}) == 1
    assert len(call(tools, "tdah_list_groups")["groups"]) == 1 and reuse["rows"] == 1
    call(tools, "tdah_undo", change_group_id=reuse["change_group_id"])
    assert tools.store.get("item", c)["group_id"] is None
    assert len(call(tools, "tdah_list_groups")["groups"]) == 1
    assert error_of(tools, "tdah_group_items", item_ids=[c], group_id="missing").code == "TDAH_NOT_FOUND"


def test_the_agent_lists_the_groups_to_pick_an_existing_one(tools):
    assert call(tools, "tdah_list_groups") == {"groups": []}
    a = new_item(tools)
    call(tools, "tdah_group_items", item_ids=[a], group_name="Paperasse santé")
    [group] = call(tools, "tdah_list_groups")["groups"]
    assert group["name"] == "Paperasse santé" and group["id"] == call(tools, "tdah_list_items")["items"][0]["group_id"]
    assert error_of(tools, "tdah_list_groups", profile="john").code == "PROFILE_DENIED"


def test_a_grouping_receipt_names_the_group_new_or_existing_even_once_undone(tools):
    a, b = new_item(tools), new_item(tools, title="Mutuelle")
    first = call(tools, "tdah_group_items", item_ids=[a], group_name="Paperasse santé")
    group_id = call(tools, "tdah_list_items")["items"][0]["group_id"]
    second = call(tools, "tdah_group_items", item_ids=[b], group_id=group_id)
    call(tools, "tdah_undo", change_group_id=second["change_group_id"])
    by_id = {g["change_group_id"]: g for g in tools.store.change_groups()}
    assert by_id[first["change_group_id"]]["groups"] == ["Paperasse santé"]
    assert by_id[second["change_group_id"]]["groups"] == ["Paperasse santé"]
    created = [g for g in by_id.values() if g["counts"].get("item") == {"insert": 1}]
    assert all(g["groups"] == [] for g in created)


def test_grouping_needs_exactly_one_of_name_or_group(tools):
    a = new_item(tools)
    assert error_of(tools, "tdah_group_items", item_ids=[a]).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_group_items", item_ids=[a], group_name="x", group_id="y").code == "INVALID_ARGUMENTS"


# ── Items in a project (spec §12.7) ──────────────────────────────────────────

def projects(tools):
    return call(tools, "tdah_list_projects")["projects"]


def test_a_drop_puts_its_items_in_a_project_it_creates_in_one_receipt(tools):
    receipt = drop(tools, [{"kind": "task", "title": "Bûche", "project_title": "Préparer Noël"},
                           {"kind": "task", "title": "Laver les nappes", "project_title": "préparer noël "},
                           {"kind": "task", "title": "Garage"}])
    [project] = projects(tools)
    assert (project["title"], project["kind"], project["state"]) == ("Préparer Noël", "real_world", "planned")
    items = {i["title"]: i["project_id"] for i in call(tools, "tdah_list_items")["items"]}
    assert items == {"Bûche": project["id"], "Laver les nappes": project["id"], "Garage": None}
    assert call(tools, "tdah_list_captures")["captures"][0]["id"] == receipt["id"]
    [group] = tools.store.change_groups()
    assert group["projects"] == ["Préparer Noël"]
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    assert projects(tools) == [] and call(tools, "tdah_list_items")["items"] == []


def test_a_drop_reuses_a_project_by_id_or_by_the_title_of_one_still_open(tools):
    home = call(tools, "tdah_upsert_project", title="Maison propre", kind="real_world")["id"]
    drop(tools, [{"kind": "task", "title": "Vitres", "project_id": home},
                 {"kind": "task", "title": "Poussières", "project_title": "maison propre"}])
    assert len(projects(tools)) == 1
    assert {i["project_id"] for i in call(tools, "tdah_list_items")["items"]} == {home}
    call(tools, "tdah_upsert_project", id=home, state="done")
    drop(tools, [{"kind": "task", "title": "Cellier", "project_title": "Maison propre"}])
    assert len(projects(tools)) == 2


def test_a_long_family_list_fits_in_one_drop(tools):
    receipt = drop(tools, [{"kind": "task", "title": f"Tâche {n}"} for n in range(28)])
    assert len(receipt["item_ids"]) == 28


def test_existing_items_even_done_go_into_a_project_and_back(tools):
    a, b = new_item(tools), new_item(tools, title="Bûche")
    call(tools, "tdah_update_item", id=b, state="done")
    receipt = call(tools, "tdah_put_in_project", item_ids=[a, b], project_title="Préparer Noël")
    [project] = projects(tools)
    assert receipt["project_id"] == project["id"]
    assert {i["project_id"] for i in call(tools, "tdah_list_items")["items"]} == {project["id"]}
    assert tools.store.change_groups()[0]["projects"] == ["Préparer Noël"]
    call(tools, "tdah_update_item", id=a, project_id=None)
    assert tools.store.get("item", a)["project_id"] is None
    call(tools, "tdah_put_in_project", item_ids=[a], project_id=project["id"])
    assert tools.store.get("item", a)["project_id"] == project["id"]


def test_an_item_receipt_names_no_project_when_it_did_not_move(tools):
    a = new_item(tools)
    call(tools, "tdah_put_in_project", item_ids=[a], project_title="Préparer Noël")
    call(tools, "tdah_update_item", id=a, state="done")
    assert tools.store.change_groups()[0]["projects"] == []


def test_a_project_target_is_exactly_one_that_exists(tools):
    a = new_item(tools)
    assert error_of(tools, "tdah_put_in_project", item_ids=[a]).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_put_in_project", item_ids=[a], project_id="x",
                    project_title="y").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_put_in_project", item_ids=[a], project_title="  ").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_put_in_project", item_ids=[a], project_id="missing").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_put_in_project", item_ids=["missing"], project_title="y").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_create_item", kind="task", title="x", project_id="missing").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_update_item", id=a, project_id="missing").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_add_capture_with_items", source="text", raw_text="y", items=[
        {"kind": "task", "title": "x", "project_id": "p", "project_title": "q"}]).code == "INVALID_ARGUMENTS"
    assert projects(tools) == []


def test_only_a_real_world_project_holds_items_and_it_stays_one(tools):
    idea = call(tools, "tdah_upsert_project", title="App de jardinage", kind="idea")["id"]
    a = new_item(tools)
    assert error_of(tools, "tdah_put_in_project", item_ids=[a], project_id=idea).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_create_item", kind="task", title="x", project_id=idea).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_update_item", id=a, project_id=idea).code == "INVALID_ARGUMENTS"
    home = call(tools, "tdah_put_in_project", item_ids=[a], project_title="Maison propre")["project_id"]
    assert error_of(tools, "tdah_upsert_project", id=home, kind="digital").code == "INVALID_ARGUMENTS"


def test_a_triage_is_set_only_when_the_person_asks(tools):
    [tool] = [t for t in TOOLS if t["name"] == "tdah_set_next_action"]
    assert "only when the person asks" in tool["description"] and "too much" not in tool["description"]


# ── Reminders at a chosen time (#97, spec §8.1) ──────────────────────────────

def test_an_item_is_created_with_the_reminder_the_person_asked_for(tools):
    item_id = new_item(tools, remind_at="2026-12-17T15:00")
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["id"] == item_id and item["remind_at"] == "2026-12-17T15:00"
    assert tools.store.get("item", new_item(tools, title="Sans rappel"))["remind_at"] is None


def test_a_reminder_is_set_and_cleared_as_logged_undoable_changes(tools):
    item_id = new_item(tools)
    set_receipt = call(tools, "tdah_update_item", id=item_id, remind_at="2026-12-17T15:00")
    [change] = tools.store.changes(set_receipt["change_group_id"])
    assert change["before"]["remind_at"] is None and change["after"]["remind_at"] == "2026-12-17T15:00"
    clear_receipt = call(tools, "tdah_update_item", id=item_id, remind_at=None)
    assert tools.store.get("item", item_id)["remind_at"] is None
    call(tools, "tdah_undo", change_group_id=clear_receipt["change_group_id"])
    assert tools.store.get("item", item_id)["remind_at"] == "2026-12-17T15:00"
    call(tools, "tdah_undo", change_group_id=set_receipt["change_group_id"])
    assert tools.store.get("item", item_id)["remind_at"] is None


def test_changing_another_field_keeps_the_reminder(tools):
    item_id = new_item(tools, remind_at="2026-12-17T15:00")
    call(tools, "tdah_update_item", id=item_id, title="Appeler le garage Dupont")
    assert tools.store.get("item", item_id)["remind_at"] == "2026-12-17T15:00"


@pytest.mark.parametrize("name", ["tdah_create_item", "tdah_update_item"])
def test_the_agent_is_told_to_set_a_reminder_only_at_the_persons_request(name):
    [tool] = [t for t in TOOLS if t["name"] == name]
    told = " ".join(tool["inputSchema"]["properties"]["remind_at"]["description"].split()).lower()
    assert "only when the person asked" in told and "local" in told and "never invent" in told
    assert "yyyy-mm-ddthh:mm" in told


@pytest.mark.parametrize("remind_at", [
    "", "2026-12-17", "2026-12-17T15:00:00", "2026-12-17T15:00+01:00", "2026-12-17T15:00Z", "2026-12-17 15:00",
    "2026-02-30T10:00", "2026-12-17T24:00", "2026-12-17T25:00", "2026-12-17T15:60", "demain 15h", 1734447600,
    "\u0662\u0660\u0662\u0666-12-17T15:00", "\uff12\uff10\uff12\uff16-12-17T15:00",
])
def test_a_reminder_is_a_real_local_wall_clock_time(tools, remind_at):
    assert error_of(tools, "tdah_create_item", kind="task", title="x", remind_at=remind_at).code == "INVALID_ARGUMENTS"
    item_id = new_item(tools)
    assert error_of(tools, "tdah_update_item", id=item_id, remind_at=remind_at).code == "INVALID_ARGUMENTS"
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["remind_at"] is None and len(tools.store.change_groups()) == 1


def test_a_reminder_for_a_missions_item_needs_items_write(tools):
    mission_id = new_mission(tools)["id"]
    item_id = new_item(tools)
    refused = error_of(tools, "tdah_update_item", id=item_id, remind_at="2026-12-17T15:00", mission_id=mission_id)
    assert refused.code == "TDAH_NOT_AUTHORISED" and refused.payload["capability"] == "items.write"
    assert tools.store.get("item", item_id)["remind_at"] is None
    grant(tools, mission_id, "items.write")
    call(tools, "tdah_update_item", id=item_id, remind_at="2026-12-17T15:00", mission_id=mission_id)
    assert tools.store.get("item", item_id)["remind_at"] == "2026-12-17T15:00"


# ── Duration (#93, spec §12.4) ───────────────────────────────────────────────

def test_an_item_is_created_with_its_duration_or_none(tools):
    item_id = new_item(tools, duration_min=5)
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["id"] == item_id and item["duration_min"] == 5
    assert tools.store.get("item", new_item(tools, title="Sans durée"))["duration_min"] is None


def test_a_duration_is_set_and_cleared_as_logged_undoable_changes(tools):
    item_id = new_item(tools)
    set_receipt = call(tools, "tdah_update_item", id=item_id, duration_min=30)
    [change] = tools.store.changes(set_receipt["change_group_id"])
    assert change["before"]["duration_min"] is None and change["after"]["duration_min"] == 30
    clear_receipt = call(tools, "tdah_update_item", id=item_id, duration_min=None)
    assert tools.store.get("item", item_id)["duration_min"] is None
    call(tools, "tdah_undo", change_group_id=clear_receipt["change_group_id"])
    assert tools.store.get("item", item_id)["duration_min"] == 30
    call(tools, "tdah_undo", change_group_id=set_receipt["change_group_id"])
    assert tools.store.get("item", item_id)["duration_min"] is None


def test_changing_another_field_keeps_the_duration(tools):
    item_id = new_item(tools, duration_min=5)
    call(tools, "tdah_update_item", id=item_id, title="Appeler le garage Dupont")
    assert tools.store.get("item", item_id)["duration_min"] == 5


@pytest.mark.parametrize("name", ["tdah_create_item", "tdah_update_item", "tdah_add_capture_with_items"])
def test_the_agent_is_told_a_duration_is_never_a_guess(name):
    [tool] = [t for t in TOOLS if t["name"] == name]
    properties = tool["inputSchema"]["properties"]
    if name == "tdah_add_capture_with_items":
        properties = properties["items"]["items"]["properties"]
    told = " ".join(properties["duration_min"]["description"].split()).lower()
    assert "only when" in told and "plain" in told and "the person said" in told and "never a guess" in told
    assert "minutes" in told
    assert ("null to clear" in told) == (name == "tdah_update_item")


@pytest.mark.parametrize("minutes", [0, -1, 481, 5.0, 2.5, "5", "5 min", True, False, []])
def test_a_duration_is_whole_minutes_from_1_to_480(tools, minutes):
    assert error_of(tools, "tdah_create_item", kind="task", title="x", duration_min=minutes).code == "INVALID_ARGUMENTS"
    item_id = new_item(tools)
    assert error_of(tools, "tdah_update_item", id=item_id, duration_min=minutes).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_add_capture_with_items", source="text", raw_text="x",
                    items=[{"kind": "task", "title": "x", "duration_min": minutes}]).code == "INVALID_ARGUMENTS"
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["duration_min"] is None and len(tools.store.change_groups()) == 1


@pytest.mark.parametrize("minutes", [1, 480])
def test_a_duration_may_be_one_minute_or_a_whole_day_of_eight_hours(tools, minutes):
    assert tools.store.get("item", new_item(tools, duration_min=minutes))["duration_min"] == minutes


def test_a_drop_may_carry_a_duration_on_its_items(tools):
    receipt = call(tools, "tdah_add_capture_with_items", source="text", raw_text="Envoyer un message à Paul",
                   items=[{"kind": "task", "title": "Envoyer un message à Paul", "duration_min": 5}])
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["duration_min"] == 5 and receipt["item_ids"] == [item["id"]]


def test_a_duration_for_a_missions_item_needs_items_write(tools):
    mission_id = new_mission(tools)["id"]
    item_id = new_item(tools)
    refused = error_of(tools, "tdah_update_item", id=item_id, duration_min=5, mission_id=mission_id)
    assert refused.code == "TDAH_NOT_AUTHORISED" and tools.store.get("item", item_id)["duration_min"] is None
    grant(tools, mission_id, "items.write")
    call(tools, "tdah_update_item", id=item_id, duration_min=5, mission_id=mission_id)
    assert tools.store.get("item", item_id)["duration_min"] == 5


def test_the_next_action_read_by_the_agent_carries_its_items_duration(tools):
    item_id = new_item(tools, duration_min=5)
    call(tools, "tdah_set_next_action", item_id=item_id, reason="Un message suffit")
    assert call(tools, "tdah_get_next_action")["next_action"]["item"]["duration_min"] == 5


# ── Next action ──────────────────────────────────────────────────────────────

def test_the_agent_sets_the_next_action_with_a_reason(tools):
    item_id = new_item(tools)
    call(tools, "tdah_set_next_action", item_id=item_id, reason="Cinq minutes suffisent.")
    current = call(tools, "tdah_get_next_action")["next_action"]
    assert current["item_id"] == item_id and current["chosen_by"] == "agent" and current["item"]["title"]
    assert error_of(tools, "tdah_set_next_action", item_id=item_id, reason="").code == "INVALID_ARGUMENTS"


def test_the_next_action_can_be_a_triage(tools):
    call(tools, "tdah_set_next_action", kind="triage", reason="14 éléments en attente : on en trie 5 ensemble ?")
    current = call(tools, "tdah_get_next_action")["next_action"]
    assert current["kind"] == "triage" and current["item"] is None
    assert error_of(tools, "tdah_set_next_action", kind="item", reason="x").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_set_next_action", kind="triage", item_id=new_item(tools), reason="x").code \
        == "INVALID_ARGUMENTS"


def test_no_next_action_yet(tools):
    assert call(tools, "tdah_get_next_action") == {"next_action": None}


# ── Next action alternatives (#93, spec §12.4) ───────────────────────────────

def _alt(item_id, reason="Ensuite, la plus proche."):
    return {"item_id": item_id, "reason": reason}


def test_the_agent_stores_up_to_three_alternatives_with_their_reasons(tools):
    first, *others = [new_item(tools, title=f"Tâche {n}") for n in range(4)]
    receipt = call(tools, "tdah_set_next_action", item_id=first, reason="Échéance vendredi.",
                   alternatives=[_alt(others[2], "Puis le dossier."), _alt(others[0]), _alt(others[1], "Simple.")])
    assert len(tools.store.changes(receipt["change_group_id"])) == 1
    current = call(tools, "tdah_get_next_action")["next_action"]
    assert [(a["item"]["id"], a["reason"]) for a in current["alternatives"]] == [
        (others[2], "Puis le dossier."), (others[0], "Ensuite, la plus proche."), (others[1], "Simple.")]
    assert current["alternatives"][0]["item"]["title"] == "Tâche 3"


def test_a_next_action_set_without_alternatives_has_none(tools):
    first, second = new_item(tools), new_item(tools)
    call(tools, "tdah_set_next_action", item_id=first, reason="Échéance vendredi.", alternatives=[_alt(second)])
    call(tools, "tdah_set_next_action", item_id=second, reason="Seule tâche ouverte.")
    assert call(tools, "tdah_get_next_action")["next_action"]["alternatives"] == []
    call(tools, "tdah_set_next_action", kind="triage", reason="On trie ?", alternatives=[])
    assert call(tools, "tdah_get_next_action")["next_action"]["alternatives"] == []


def test_undoing_a_next_action_brings_its_alternatives_back(tools):
    first, second = new_item(tools), new_item(tools)
    call(tools, "tdah_set_next_action", item_id=first, reason="Échéance vendredi.", alternatives=[_alt(second)])
    receipt = call(tools, "tdah_set_next_action", item_id=second, reason="Seule tâche ouverte.")
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    [alternative] = call(tools, "tdah_get_next_action")["next_action"]["alternatives"]
    assert alternative["item"]["id"] == second


def test_alternatives_read_back_are_only_the_ones_still_open_tasks(tools):
    first, done, later = new_item(tools), new_item(tools, title="Faite"), new_item(tools, title="Plus tard")
    call(tools, "tdah_set_next_action", item_id=first, reason="Échéance vendredi.",
         alternatives=[_alt(done), _alt(later)])
    groups_before = len(tools.store.change_groups())
    call(tools, "tdah_update_item", id=done, state="done")
    shown = call(tools, "tdah_get_next_action")["next_action"]["alternatives"]
    assert [a["item"]["id"] for a in shown] == [later]
    assert len(tools.store.change_groups()) == groups_before + 1  # reading wrote nothing
    assert len(tools.store.next_action()["alternatives"]) == 2


def test_alternatives_must_be_open_tasks_or_deadlines_other_than_the_next_action_each_once(tools):
    first, second = new_item(tools), new_item(tools)
    idea = new_item(tools, kind="idea", title="Une idée")
    thought = new_item(tools, kind="thought", title="Une pensée")
    closed = new_item(tools, title="Faite")
    call(tools, "tdah_update_item", id=closed, state="done")
    refused = [
        [_alt("unknown-item")],
        [_alt(idea)],
        [_alt(thought)],
        [_alt(closed)],
        [_alt(first)],
        [_alt(second), _alt(second, "Encore.")],
        [_alt(second, "")],
        [_alt(second, "   ")],
        [_alt(second), _alt(idea), _alt(thought), _alt(closed)],
        [{"item_id": second}],
        [{"item_id": second, "reason": "x", "extra": 1}],
        [second],
    ]
    for alternatives in refused:
        error = error_of(tools, "tdah_set_next_action", item_id=first, reason="x", alternatives=alternatives)
        assert error.code == "INVALID_ARGUMENTS", alternatives
    assert tools.store.next_action() is None


def test_the_agent_is_told_which_alternatives_to_give(tools):
    [tool] = [t for t in TOOLS if t["name"] == "tdah_set_next_action"]
    told = " ".join(tool["inputSchema"]["properties"]["alternatives"]["description"].split()).lower()
    assert "up to 3" in told and "open tasks or deadlines" in told and "come next by the same rules" in told
    assert "never an idea" in told
    assert "true reason" in told and "in french" in told and "triage" in told
    assert "without alternatives, none are kept" in told


def test_an_open_deadline_may_be_an_alternative_like_a_task(tools):
    first = new_item(tools)
    deadline = new_item(tools, kind="deadline", title="Dossier à rendre", due_at="2026-12-21")
    call(tools, "tdah_set_next_action", item_id=first, reason="En retard.",
         alternatives=[_alt(deadline, "Puis le dossier, à rendre lundi.")])
    [shown] = call(tools, "tdah_get_next_action")["next_action"]["alternatives"]
    assert shown["item"]["id"] == deadline and shown["reason"] == "Puis le dossier, à rendre lundi."
    app(tools).run_app("app_choose_alternative", {"item_id": deadline})
    assert tools.store.next_action()["item_id"] == deadline


def test_an_alternative_turned_into_an_idea_or_a_thought_is_no_longer_shown(tools):
    first, second, third = new_item(tools), new_item(tools, kind="deadline"), new_item(tools)
    call(tools, "tdah_set_next_action", item_id=first, reason="En retard.", alternatives=[_alt(second), _alt(third)])
    call(tools, "tdah_update_item", id=second, kind="idea")
    call(tools, "tdah_update_item", id=third, kind="thought")
    assert call(tools, "tdah_get_next_action")["next_action"]["alternatives"] == []


def test_more_than_three_alternatives_are_refused(tools):
    first, *others = [new_item(tools, title=f"Tâche {n}") for n in range(5)]
    error = error_of(tools, "tdah_set_next_action", item_id=first, reason="x", alternatives=[_alt(i) for i in others])
    assert error.code == "INVALID_ARGUMENTS" and tools.store.next_action() is None


def test_a_triage_has_no_alternatives(tools):
    error = error_of(tools, "tdah_set_next_action", kind="triage", reason="On trie ?",
                     alternatives=[_alt(new_item(tools))])
    assert error.code == "INVALID_ARGUMENTS" and tools.store.next_action() is None


# ── Undo ─────────────────────────────────────────────────────────────────────

def test_a_receipt_can_be_undone_once(tools):
    item_id = new_item(tools)
    receipt = call(tools, "tdah_update_item", id=item_id, state="done")
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    assert call(tools, "tdah_list_items")["items"][0]["state"] == "open"
    assert error_of(tools, "tdah_undo", change_group_id=receipt["change_group_id"]).code == "TDAH_UNDO_REFUSED"


def test_undoing_a_grouping_restores_every_item(tools):
    a, b = new_item(tools), new_item(tools, title="Envoyer l'attestation")
    receipt = call(tools, "tdah_group_items", item_ids=[a, b], group_name="Paperasse santé")
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    assert {i["group_id"] for i in call(tools, "tdah_list_items")["items"]} == {None}
    assert call(tools, "tdah_list_groups") == {"groups": []}


# ── Projects (T-20) ──────────────────────────────────────────────────────────

def projects(tools, **filters):
    return call(tools, "tdah_list_projects", **filters)["projects"]


def test_an_idea_is_explored_with_its_sheet_and_no_commitment(tools):
    receipt = call(tools, "tdah_upsert_project", title="Jardiner sur le balcon", kind="idea",
                   interest="Manger ses tomates", unknowns="Exposition du balcon")
    assert receipt["change_group_id"] and receipt["summary"] == "project created"
    [project] = projects(tools)
    assert project["id"] == receipt["id"] and project["state"] == "exploring"
    assert project["interest"] == "Manger ses tomates" and project["steps"] == []
    assert call(tools, "tdah_list_items")["items"] == []


def test_creating_needs_a_title_and_a_kind(tools):
    assert error_of(tools, "tdah_upsert_project", title="Bureau").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_upsert_project", kind="idea").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_upsert_project", title="Bureau", kind="hobby").code == "INVALID_ARGUMENTS"


def test_a_real_world_project_has_ordered_steps_counted_done(tools):
    project_id = call(tools, "tdah_upsert_project", title="Ranger le bureau", kind="real_world", state="planned",
                      steps=[{"title": "Vider"}, {"title": "Trier", "state": "done"}, {"title": "Ranger"}])["id"]
    [project] = projects(tools)
    assert [s["title"] for s in project["steps"]] == ["Vider", "Trier", "Ranger"]
    assert project["steps_done"] == 1 and project["steps_total"] == 3 and project["state"] == "planned"
    assert project["id"] == project_id


def test_given_steps_become_the_whole_ordered_list(tools):
    project_id = call(tools, "tdah_upsert_project", title="Bureau", kind="real_world",
                      steps=[{"title": "Vider"}, {"title": "Trier"}])["id"]
    vider, trier = projects(tools)[0]["steps"]
    call(tools, "tdah_upsert_project", id=project_id,
         steps=[{"id": trier["id"], "title": "Trier", "state": "done"}, {"title": "Ranger"}])
    steps = projects(tools)[0]["steps"]
    assert [(s["title"], s["state"]) for s in steps] == [("Trier", "done"), ("Ranger", "todo")]
    assert steps[0]["id"] == trier["id"]


def test_an_update_changes_only_the_given_fields_and_keeps_the_steps(tools):
    project_id = call(tools, "tdah_upsert_project", title="Bureau", kind="real_world", outcome="Un bureau vide",
                      steps=[{"title": "Vider"}])["id"]
    receipt = call(tools, "tdah_upsert_project", id=project_id, limits="Pas de nouveaux meubles")
    assert receipt["summary"] == "project updated" and receipt["id"] == project_id
    [project] = projects(tools)
    assert project["outcome"] == "Un bureau vide" and project["limits"] == "Pas de nouveaux meubles"
    assert [s["title"] for s in project["steps"]] == ["Vider"]


def test_only_a_real_world_project_has_steps(tools):
    assert error_of(tools, "tdah_upsert_project", title="Balcon", kind="idea",
                    steps=[{"title": "Acheter"}]).code == "INVALID_ARGUMENTS"
    project_id = call(tools, "tdah_upsert_project", title="Balcon", kind="idea")["id"]
    assert error_of(tools, "tdah_upsert_project", id=project_id, steps=[{"title": "x"}]).code == "INVALID_ARGUMENTS"
    call(tools, "tdah_upsert_project", id=project_id, kind="real_world", state="planned", steps=[{"title": "Acheter"}])
    assert projects(tools)[0]["steps_total"] == 1


def test_a_step_id_must_be_one_of_this_project(tools):
    first = call(tools, "tdah_upsert_project", title="A", kind="real_world", steps=[{"title": "a"}])["id"]
    second = call(tools, "tdah_upsert_project", title="B", kind="real_world")["id"]
    step_of_first = projects(tools)[0]["steps"][0]["id"]
    assert error_of(tools, "tdah_upsert_project", id=second,
                    steps=[{"id": step_of_first, "title": "a"}]).code == "INVALID_ARGUMENTS"
    assert projects(tools)[0]["steps"][0]["id"] == step_of_first and first


def test_an_unknown_project_or_an_empty_update_is_refused(tools):
    assert error_of(tools, "tdah_upsert_project", id="nope", title="x").code == "TDAH_NOT_FOUND"
    project_id = call(tools, "tdah_upsert_project", title="Bureau", kind="idea")["id"]
    assert error_of(tools, "tdah_upsert_project", id=project_id).code == "INVALID_ARGUMENTS"


def test_a_project_change_is_undone_whole(tools):
    project_id = call(tools, "tdah_upsert_project", title="Bureau", kind="real_world",
                      steps=[{"title": "Vider"}])["id"]
    receipt = call(tools, "tdah_upsert_project", id=project_id, state="abandoned", steps=[{"title": "Autre"}])
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    [project] = projects(tools)
    assert project["state"] == "exploring" and [s["title"] for s in project["steps"]] == ["Vider"]


def test_projects_can_be_listed_by_state_and_kind(tools):
    call(tools, "tdah_upsert_project", title="Balcon", kind="idea")
    call(tools, "tdah_upsert_project", title="Bureau", kind="real_world", state="planned")
    assert [p["title"] for p in projects(tools, kind="idea")] == ["Balcon"]
    assert [p["title"] for p in projects(tools, state="planned")] == ["Bureau"]


def test_a_project_leaves_real_world_only_with_its_steps_cleared(tools):
    project_id = call(tools, "tdah_upsert_project", title="Bureau", kind="real_world", steps=[{"title": "Vider"}])["id"]
    assert error_of(tools, "tdah_upsert_project", id=project_id, kind="idea").code == "INVALID_ARGUMENTS"
    assert projects(tools)[0]["kind"] == "real_world"
    call(tools, "tdah_upsert_project", id=project_id, kind="idea", steps=[])
    [project] = projects(tools)
    assert project["kind"] == "idea" and project["steps_total"] == 0


def test_a_step_id_is_given_once(tools):
    project_id = call(tools, "tdah_upsert_project", title="Bureau", kind="real_world",
                      steps=[{"title": "a"}, {"title": "b"}])["id"]
    first = projects(tools)[0]["steps"][0]["id"]
    assert error_of(tools, "tdah_upsert_project", id=project_id,
                    steps=[{"id": first, "title": "x"}, {"id": first, "title": "y"}]).code == "INVALID_ARGUMENTS"
    assert [s["title"] for s in projects(tools)[0]["steps"]] == ["a", "b"]


def test_undoing_a_project_is_refused_while_a_later_change_depends_on_it(tools):
    created = call(tools, "tdah_upsert_project", title="Bureau", kind="real_world", steps=[{"title": "Vider"}])
    call(tools, "tdah_upsert_project", id=created["id"], steps=[{"title": "Autre"}])
    assert error_of(tools, "tdah_undo", change_group_id=created["change_group_id"]).code == "TDAH_UNDO_REFUSED"
    assert [s["title"] for s in projects(tools)[0]["steps"]] == ["Autre"]


# ── Missions (T-21) ──────────────────────────────────────────────────────────

def new_mission(tools, **kw):
    project_id = call(tools, "tdah_upsert_project", title="Lettre au bailleur", kind="digital",
                      outcome="Une lettre prête à envoyer")["id"]
    return call(tools, "tdah_create_mission", **{"project_id": project_id, "goal": "Rédiger la lettre",
                                                 "limits": "Ne rien envoyer", **kw})


def mission(tools, mission_id):
    return call(tools, "tdah_get_mission", mission_id=mission_id)["mission"]


def test_a_mission_starts_waiting_for_the_person_with_a_receipt(tools):
    receipt = new_mission(tools)
    assert receipt["change_group_id"] and receipt["summary"] == "mission created"
    found = mission(tools, receipt["id"])
    assert found["status"] == "needs_decision" and found["goal"] == "Rédiger la lettre"
    assert found["limits"] == "Ne rien envoyer" and found["authorisations"] == []
    assert found["result_verified"] is False


def test_a_mission_is_only_for_a_digital_project(tools):
    idea = call(tools, "tdah_upsert_project", title="Balcon", kind="idea")["id"]
    assert error_of(tools, "tdah_create_mission", project_id=idea, goal="x").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_create_mission", project_id="nope", goal="x").code == "TDAH_NOT_FOUND"


def test_a_status_report_always_gives_a_reason(tools):
    mission_id = new_mission(tools)["id"]
    assert error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="running").code \
        == "INVALID_ARGUMENTS"
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="blocked",
         reason="Il me manque l'adresse du bailleur")
    found = mission(tools, mission_id)
    assert found["status"] == "blocked" and found["status_reason"] == "Il me manque l'adresse du bailleur"


def test_done_carries_the_result_and_only_done_does(tools):
    mission_id = new_mission(tools)["id"]
    assert error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="done",
                    reason="Fini").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="running", reason="Je rédige",
                    result="x").code == "INVALID_ARGUMENTS"
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="done", reason="Lettre rédigée",
         result="La lettre est dans le document")
    found = mission(tools, mission_id)
    assert found["status"] == "done" and found["result"] == "La lettre est dans le document"
    assert found["result_verified"] is False


def test_the_agent_can_never_set_todo_verify_a_result_or_grant(tools):
    mission_id = new_mission(tools)["id"]
    assert error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="todo",
                    reason="x").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="done", reason="x",
                    result="y", result_verified=True).code == "INVALID_ARGUMENTS"
    names = {tool["name"] for tool in TOOLS}
    assert not any("grant" in name or "authoris" in name or "verif" in name for name in names)


def test_a_verified_result_is_not_reported_over(tools):
    mission_id = new_mission(tools)["id"]
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="done", reason="ok", result="La lettre")
    tools.store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    assert error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="running",
                    reason="Je reprends").code == "INVALID_ARGUMENTS"


def test_the_mission_shows_its_authorisations_and_which_are_valid(tools):
    mission_id = new_mission(tools)["id"]
    for capability, revoked in (("document.write", None), ("calendar.write", "2026-12-16T10:00:00+00:00")):
        tools.store.apply("user", [Op.insert("authorisation", {"mission_id": mission_id, "capability": capability,
                                                               "granted_at": "2026-12-16T09:00:00+00:00",
                                                               "revoked_at": revoked})])
    found = mission(tools, mission_id)
    assert [(a["capability"], a["valid"]) for a in found["authorisations"]] == [("document.write", True),
                                                                                 ("calendar.write", False)]


def test_a_mission_report_is_undoable_and_projects_list_their_missions(tools):
    mission_id = new_mission(tools)["id"]
    tools.store.apply("user", [Op.insert("authorisation", {"mission_id": mission_id, "capability": "document.write",
                                                           "granted_at": "2026-12-16T09:00:00+00:00"})])
    receipt = call(tools, "tdah_report_mission_status", mission_id=mission_id, status="running", reason="Je rédige")
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    assert mission(tools, mission_id)["status"] == "needs_decision"
    [project] = projects(tools)
    assert [m["id"] for m in project["missions"]] == [mission_id]


def test_an_unknown_mission_is_not_found(tools):
    assert error_of(tools, "tdah_get_mission", mission_id="nope").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_report_mission_status", mission_id="nope", status="running",
                    reason="x").code == "TDAH_NOT_FOUND"


def test_a_project_with_missions_stays_digital(tools):
    mission_id = new_mission(tools)["id"]
    project_id = call(tools, "tdah_get_mission", mission_id=mission_id)["mission"]["project_id"]
    assert error_of(tools, "tdah_upsert_project", id=project_id, kind="idea").code == "INVALID_ARGUMENTS"
    assert projects(tools)[0]["kind"] == "digital"


def test_a_blank_reason_or_result_is_no_reason(tools):
    mission_id = new_mission(tools)["id"]
    assert error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="running",
                    reason="   ").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="done", reason="ok",
                    result=" ").code == "INVALID_ARGUMENTS"
    assert mission(tools, mission_id)["status"] == "needs_decision"


def test_a_person_only_write_by_the_agent_is_a_coded_refusal(tools, monkeypatch):
    def refuse(_args):
        raise PermissionError("only the person grants or revokes an authorisation")
    monkeypatch.setitem(tools._handlers, "tdah_list_projects", refuse)
    assert error_of(tools, "tdah_list_projects").code == "TDAH_NOT_AUTHORISED"


# ── Independent authorisation check (T-22, spec §5.2) ────────────────────────

def grant(tools, mission_id, capability, revoked_at=None):
    group = tools.store.apply("user", [Op.insert("authorisation", {
        "mission_id": mission_id, "capability": capability, "granted_at": "2026-12-16T09:00:00+00:00",
        "revoked_at": revoked_at})])
    return tools.store.changes(group)[0]["entity_id"]


def test_an_item_for_a_mission_needs_items_write(tools):
    mission_id = new_mission(tools)["id"]
    refused = error_of(tools, "tdah_create_item", kind="task", title="Relire la lettre", mission_id=mission_id)
    assert refused.code == "TDAH_NOT_AUTHORISED"
    assert refused.payload["capability"] == "items.write" and refused.payload["mission_id"] == mission_id
    assert call(tools, "tdah_list_items")["items"] == []
    found = mission(tools, mission_id)
    assert found["status"] == "blocked" and "items.write" in found["status_reason"]


def test_a_valid_authorisation_lets_the_write_through(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "items.write")
    item_id = new_item(tools, mission_id=mission_id)
    call(tools, "tdah_update_item", id=item_id, title="Relire la lettre", mission_id=mission_id)
    assert call(tools, "tdah_list_items")["items"][0]["title"] == "Relire la lettre"


def test_a_revoked_or_other_capability_does_not_count(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "items.write", revoked_at="2026-12-16T10:00:00+00:00")
    grant(tools, mission_id, "document.write")
    item_id = new_item(tools)
    assert error_of(tools, "tdah_update_item", id=item_id, title="x",
                    mission_id=mission_id).code == "TDAH_NOT_AUTHORISED"
    assert call(tools, "tdah_list_items")["items"][0]["title"] == "Appeler le garage"


def test_an_authorisation_of_another_mission_does_not_count(tools):
    first, second = new_mission(tools)["id"], new_mission(tools)["id"]
    grant(tools, first, "items.write")
    assert error_of(tools, "tdah_create_item", kind="task", title="x",
                    mission_id=second).code == "TDAH_NOT_AUTHORISED"


def test_an_unknown_or_verified_mission_acts_for_nothing(tools):
    assert error_of(tools, "tdah_create_item", kind="task", title="x", mission_id="nope").code == "TDAH_NOT_FOUND"
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "items.write")
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="done", reason="ok", result="La lettre")
    tools.store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    assert error_of(tools, "tdah_create_item", kind="task", title="x",
                    mission_id=mission_id).code == "INVALID_ARGUMENTS"
    assert call(tools, "tdah_list_items")["items"] == []


def test_a_mission_runs_only_once_the_person_granted_something(tools):
    mission_id = new_mission(tools)["id"]
    refused = error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status="running", reason="Je rédige")
    assert refused.code == "TDAH_NOT_AUTHORISED"
    assert mission(tools, mission_id)["status"] == "needs_decision"
    grant(tools, mission_id, "document.write")
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="running", reason="Je rédige")
    assert mission(tools, mission_id)["status"] == "running"


def test_the_refusal_tells_the_agent_what_is_missing(tools):
    mission_id = new_mission(tools)["id"]
    refused = error_of(tools, "tdah_create_item", kind="task", title="x", mission_id=mission_id)
    assert refused.payload["message"] and "items.write" in refused.payload["message"]


def test_a_block_for_a_missing_authorisation_stays_until_the_person_grants_it(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "document.write")
    error_of(tools, "tdah_create_item", kind="task", title="x", mission_id=mission_id)
    for status, extra in (("running", {}), ("needs_decision", {}), ("done", {"result": "La lettre"})):
        refused = error_of(tools, "tdah_report_mission_status", mission_id=mission_id, status=status,
                           reason="Je continue", **extra)
        assert refused.code == "TDAH_NOT_AUTHORISED"
    found = mission(tools, mission_id)
    assert found["status"] == "blocked" and "items.write" in found["status_reason"]
    grant(tools, mission_id, "items.write")
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="running", reason="Je reprends")
    assert mission(tools, mission_id)["status"] == "running"


def test_a_revocation_between_the_check_and_the_write_wins(tools, monkeypatch):
    mission_id = new_mission(tools)["id"]
    authorisation_id = grant(tools, mission_id, "items.write")
    check = tools._valid_authorisations

    def revoke_after_check(*args):
        found = check(*args)
        tools.store.apply("user", [Op.update("authorisation", authorisation_id,
                                             {"revoked_at": "2026-12-16T10:00:00+00:00"})])
        return found
    monkeypatch.setattr(tools, "_valid_authorisations", revoke_after_check)
    assert error_of(tools, "tdah_create_item", kind="task", title="x",
                    mission_id=mission_id).code == "TDAH_NOT_AUTHORISED"
    assert call(tools, "tdah_list_items")["items"] == []


# ── Mission document (T-37) ──────────────────────────────────────────────────

def write_document(tools, mission_id, content):
    return call(tools, "tdah_write_mission_document", mission_id=mission_id, content=content)


def test_the_mission_document_needs_document_write(tools):
    mission_id = new_mission(tools)["id"]
    refused = error_of(tools, "tdah_write_mission_document", mission_id=mission_id, content="Madame, Monsieur,")
    assert refused.code == "TDAH_NOT_AUTHORISED" and refused.payload["capability"] == "document.write"
    found = mission(tools, mission_id)
    assert found["document"] is None and found["status"] == "blocked"


def test_a_granted_mission_writes_and_rewrites_its_document(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "document.write")
    receipt = write_document(tools, mission_id, "Madame, Monsieur,")
    assert receipt["change_group_id"] and receipt["summary"] == "mission document written"
    write_document(tools, mission_id, "Madame, Monsieur,\n\nJe vous écris")
    assert mission(tools, mission_id)["document"]["content"] == "Madame, Monsieur,\n\nJe vous écris"
    assert tools.store.count("mission_document") == 1


def test_rewriting_the_document_is_undone_to_the_previous_text(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "document.write")
    write_document(tools, mission_id, "Premier jet")
    second = write_document(tools, mission_id, "Second jet")
    call(tools, "tdah_undo", change_group_id=second["change_group_id"])
    assert mission(tools, mission_id)["document"]["content"] == "Premier jet"


def test_items_write_or_another_missions_grant_does_not_write_the_document(tools):
    first, second = new_mission(tools)["id"], new_mission(tools)["id"]
    grant(tools, first, "items.write")
    grant(tools, second, "document.write")
    assert error_of(tools, "tdah_write_mission_document", mission_id=first,
                    content="x").code == "TDAH_NOT_AUTHORISED"
    assert mission(tools, first)["document"] is None


def test_a_revocation_meanwhile_stops_the_document_write(tools, monkeypatch):
    mission_id = new_mission(tools)["id"]
    authorisation_id = grant(tools, mission_id, "document.write")
    check = tools._valid_authorisations

    def revoke_after_check(*args):
        found = check(*args)
        tools.store.apply("user", [Op.update("authorisation", authorisation_id,
                                             {"revoked_at": "2026-12-16T10:00:00+00:00"})])
        return found
    monkeypatch.setattr(tools, "_valid_authorisations", revoke_after_check)
    assert error_of(tools, "tdah_write_mission_document", mission_id=mission_id,
                    content="x").code == "TDAH_NOT_AUTHORISED"
    assert tools.store.count("mission_document") == 0


def test_an_empty_or_unknown_mission_document_write_is_refused(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "document.write")
    assert error_of(tools, "tdah_write_mission_document", mission_id=mission_id,
                    content="   ").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_write_mission_document", mission_id="nope", content="x").code == "TDAH_NOT_FOUND"


def test_a_verified_document_is_not_undone_by_the_agent(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "document.write")
    write_document(tools, mission_id, "v1")
    second = write_document(tools, mission_id, "v2")
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="done", reason="ok", result="La lettre")
    tools.store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    assert error_of(tools, "tdah_write_mission_document", mission_id=mission_id,
                    content="v3").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_undo", change_group_id=second["change_group_id"]).code == "TDAH_UNDO_REFUSED"
    assert mission(tools, mission_id)["document"]["content"] == "v2"


def test_undoing_a_document_write_needs_document_write_still(tools):
    mission_id = new_mission(tools)["id"]
    authorisation_id = grant(tools, mission_id, "document.write")
    first = write_document(tools, mission_id, "v1")
    tools.store.apply("user", [Op.update("authorisation", authorisation_id, {"revoked_at": "2026-12-16T10:00:00+00:00"})])
    assert error_of(tools, "tdah_undo", change_group_id=first["change_group_id"]).code == "TDAH_NOT_AUTHORISED"
    assert mission(tools, mission_id)["document"]["content"] == "v1"


def test_a_first_write_racing_another_becomes_an_update(tools, monkeypatch):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "document.write")
    rows = tools.store.rows

    def nothing_yet_once(entity, **equals):
        if entity == "mission_document" and not getattr(nothing_yet_once, "done", False):
            nothing_yet_once.done = True
            tools.store.apply("agent", [Op.insert("mission_document", {"mission_id": mission_id, "content": "autre"})])
            return []
        return rows(entity, **equals)
    monkeypatch.setattr(tools.store, "rows", nothing_yet_once)
    write_document(tools, mission_id, "le mien")
    monkeypatch.setattr(tools.store, "rows", rows)
    assert mission(tools, mission_id)["document"]["content"] == "le mien"


def test_projects_list_their_missions_without_the_full_document(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "document.write")
    write_document(tools, mission_id, "x" * 1000)
    [listed] = projects(tools)[0]["missions"]
    assert "document" not in listed and listed["has_document"] is True


# ── The app's own actions (T-24, issue #71) ──────────────────────────────────

def test_the_apps_own_actions_are_no_mcp_tools_and_the_agent_cannot_run_them(tools):
    from tdah_tools import APP_MODELS
    assert not set(APP_MODELS) & {tool["name"] for tool in TOOLS}
    assert error_of(tools, "app_get_project", project_id="x").code == "INVALID_ARGUMENTS"
    for name in APP_MODELS:
        with pytest.raises(TdahError) as caught:
            tools.run_app(name, {})
        assert caught.value.code == "TDAH_NOT_AUTHORISED"


def test_one_project_is_shaped_as_in_the_list(tmp_path):
    person = TdahTools(TdahStore(str(tmp_path / "tdah.db")), actor="user")
    project_id = call(TdahTools(person.store), "tdah_upsert_project", title="Bureau", kind="real_world",
                      steps=[{"title": "Vider"}])["id"]
    assert person.run_app("app_get_project", {"project_id": project_id})["project"] == projects(person)[0]


def change_mission_after_reading(monkeypatch, store, mission_id, values):
    """Makes the mission change right after the action read it, as a report arriving between read and write would."""
    read = store.get
    done = []

    def get(entity, entity_id):
        row = read(entity, entity_id)
        if entity == "mission" and entity_id == mission_id and not done:
            done.append(True)
            store.apply("agent", [Op.update("mission", mission_id, values)])
        return row
    monkeypatch.setattr(store, "get", get)


def test_a_grant_does_not_overwrite_a_status_reported_meanwhile(tools, monkeypatch):
    person = TdahTools(tools.store, actor="user")
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "items.write")
    with pytest.raises(TdahError):
        call(tools, "tdah_write_mission_document", mission_id=mission_id, content="Madame")
    change_mission_after_reading(monkeypatch, tools.store, mission_id, {"status": "running", "status_reason": "Je trie"})
    person.run_app("app_grant_authorisation", {"mission_id": mission_id, "capability": "document.write"})
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("running", "Je trie")
    assert [a["capability"] for a in found["authorisations"] if a["valid"]] == ["items.write", "document.write"]


def test_a_verification_checks_the_result_again_inside_the_write(tools, monkeypatch):
    person = TdahTools(tools.store, actor="user")
    mission_id = new_mission(tools)["id"]
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="done", reason="ok", result="La lettre")
    change_mission_after_reading(monkeypatch, tools.store, mission_id,
                                 {"status": "needs_decision", "status_reason": "Je reprends", "result": None})
    with pytest.raises(TdahError) as caught:
        person.run_app("app_verify_result", {"mission_id": mission_id, "verified": True})
    assert caught.value.code == "INVALID_ARGUMENTS"
    assert mission(tools, mission_id)["result_verified"] is False


# ── Confirmation beyond limits (T-23, spec §5.2) ─────────────────────────────

BEYOND = "Envoyer la lettre dépasse mes limites : je te demande"


CAPABILITY_OF = {"tdah_create_item": "items.write", "tdah_update_item": "items.write",
                 "tdah_write_mission_document": "document.write"}


def propose(tools, mission_id, /, tool="tdah_create_item", reason=BEYOND, arguments=None, granted=True):
    """Proposes a mission write; with `granted`, the capability it would use is granted first if it is not valid
    already (a proposal needs it, decided 2026-12-17, #80)."""
    capability = CAPABILITY_OF.get(tool)
    if granted and capability and tools.store.get("mission", mission_id) and not tools.store.rows(
            "authorisation", mission_id=mission_id, capability=capability, revoked_at=None):
        grant(tools, mission_id, capability)
    return error_of(tools, "tdah_propose_action", mission_id=mission_id, tool=tool,
                    arguments=arguments or {"kind": "task", "title": "Envoyer la lettre"}, reason=reason)


def test_a_proposal_writes_nothing_and_waits_for_the_persons_confirmation(tools):
    mission_id = new_mission(tools)["id"]
    refused = propose(tools, mission_id)
    assert refused.code == "TDAH_VALIDATION_REQUIRED"
    assert refused.payload["confirmation_id"] and refused.payload["question"] == BEYOND
    assert refused.payload["mission_id"] == mission_id and refused.payload["tool"] == "tdah_create_item"
    assert call(tools, "tdah_list_items")["items"] == []
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("needs_decision", BEYOND)
    [pending] = tools.store.pending_actions()
    assert pending["id"] == refused.payload["confirmation_id"]
    assert pending["arguments"] == {"kind": "task", "title": "Envoyer la lettre", "mission_id": mission_id}


def test_a_proposal_needs_the_capability_its_write_would_use(tools):
    mission_id = new_mission(tools)["id"]
    refused = propose(tools, mission_id, tool="tdah_write_mission_document", arguments={"content": "Madame, Monsieur"},
                      granted=False)
    assert refused.code == "TDAH_NOT_AUTHORISED" and refused.payload["capability"] == "document.write"
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("blocked", "Autorisation manquante : document.write")
    assert tools.store.pending_actions(open_only=False) == []


def test_a_proposal_for_a_revoked_capability_is_refused(tools):
    mission_id = new_mission(tools)["id"]
    grant(tools, mission_id, "items.write", revoked_at="2026-12-16T10:00:00+00:00")
    assert propose(tools, mission_id, granted=False).code == "TDAH_NOT_AUTHORISED"
    assert tools.store.pending_actions(open_only=False) == [] and tools.store.count("item") == 0


def test_a_confirmation_is_refused_once_the_capability_was_revoked(tools):
    mission_id = new_mission(tools)["id"]
    authorisation_id = grant(tools, mission_id, "items.write")
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    tools.store.apply("user", [Op.update("authorisation", authorisation_id,
                                         {"revoked_at": "2026-12-16T10:00:00+00:00"})])
    assert refused_confirm(tools, confirmation_id).code == "TDAH_NOT_AUTHORISED"
    assert tools.store.count("item") == 0
    assert [p["id"] for p in tools.store.pending_actions()] == [confirmation_id]


def test_a_proposal_is_checked_like_the_real_write(tools):
    mission_id = new_mission(tools)["id"]
    item_id = new_item(tools)
    for tool, arguments in [("tdah_create_item", {"kind": "task"}),
                            ("tdah_create_item", {"kind": "task", "title": "x", "due_at": "jeudi"}),
                            ("tdah_update_item", {"id": item_id, "state": "abandoned"}),
                            ("tdah_write_mission_document", {"content": "   "}),
                            ("tdah_create_item", {"kind": "task", "title": "x", "mission_id": "another"}),
                            ("tdah_undo", {"change_group_id": "x"}),
                            ("tdah_upsert_project", {"title": "x", "kind": "idea"})]:
        refused = propose(tools, mission_id, tool=tool, arguments=arguments)
        assert refused.code == "INVALID_ARGUMENTS", (tool, arguments)
    assert propose(tools, mission_id, tool="tdah_update_item", arguments={"id": "nope", "title": "x"}).code == "TDAH_NOT_FOUND"
    assert propose(tools, mission_id, reason="  ").code == "INVALID_ARGUMENTS"
    assert tools.store.pending_actions(open_only=False) == []
    assert mission(tools, mission_id)["status"] == "needs_decision" and mission(tools, mission_id)["status_reason"] is None


def test_a_proposal_for_an_unknown_or_verified_mission_is_refused(tools):
    assert propose(tools, "nope").code == "TDAH_NOT_FOUND"
    mission_id = new_mission(tools)["id"]
    tools.store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    assert propose(tools, mission_id).code == "INVALID_ARGUMENTS"
    assert tools.store.pending_actions(open_only=False) == []


def test_a_proposal_does_not_clear_a_block_for_a_missing_authorisation(tools):
    mission_id = new_mission(tools)["id"]
    error_of(tools, "tdah_create_item", kind="task", title="x", mission_id=mission_id)
    assert propose(tools, mission_id, granted=False).code == "TDAH_NOT_AUTHORISED"
    assert mission(tools, mission_id)["status"] == "blocked" and tools.store.pending_actions() == []


def app(tools):
    return TdahTools(tools.store, actor="user", photos=tools.photos)


def confirm(tools, confirmation_id):
    return app(tools).run_app("app_confirm", {"confirmation_id": confirmation_id})


def refused_confirm(tools, confirmation_id):
    with pytest.raises(TdahError) as caught:
        confirm(tools, confirmation_id)
    return caught.value


def test_the_persons_confirmation_runs_the_frozen_action_once_as_one_undoable_change(tools):
    mission_id = new_mission(tools)["id"]
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    receipt = confirm(tools, confirmation_id)
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["title"] == "Envoyer la lettre" and receipt["id"] == item["id"]
    [change] = [c for c in tools.store.changes(receipt["change_group_id"]) if c["entity"] == "item"]
    assert change["actor"] == "agent" and item["source"] == "agent"
    assert refused_confirm(tools, confirmation_id).code == "TDAH_NOT_FOUND"
    assert tools.store.count("item") == 1 and tools.store.pending_actions() == []
    tools.store.undo(receipt["change_group_id"], "user")
    assert tools.store.count("item") == 0


def test_a_confirmation_grants_nothing(tools):
    mission_id = new_mission(tools)["id"]
    confirmation_id = propose(tools, mission_id, tool="tdah_write_mission_document",
                              arguments={"content": "Madame, Monsieur"}).payload["confirmation_id"]
    confirm(tools, confirmation_id)
    assert mission(tools, mission_id)["document"]["content"] == "Madame, Monsieur"
    assert [a["capability"] for a in mission(tools, mission_id)["authorisations"]] == ["document.write"]


def test_a_frozen_update_runs_with_its_frozen_arguments(tools):
    mission_id = new_mission(tools)["id"]
    item_id = new_item(tools)
    confirmation_id = propose(tools, mission_id, tool="tdah_update_item", arguments={
        "id": item_id, "state": "abandoned", "state_reason": "Plus utile"}).payload["confirmation_id"]
    confirm(tools, confirmation_id)
    found = tools.store.get("item", item_id)
    assert (found["state"], found["state_reason"]) == ("abandoned", "Plus utile")


def test_a_rejected_or_unknown_action_is_never_confirmed(tools):
    mission_id = new_mission(tools)["id"]
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    assert tools.store.reject_pending_action(confirmation_id)
    assert refused_confirm(tools, confirmation_id).code == "TDAH_NOT_FOUND"
    assert refused_confirm(tools, "nope").code == "TDAH_NOT_FOUND"
    assert tools.store.count("item") == 0


def test_a_confirmation_is_refused_once_the_mission_was_verified(tools):
    mission_id = new_mission(tools)["id"]
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    tools.store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    assert refused_confirm(tools, confirmation_id).code == "INVALID_ARGUMENTS"
    assert tools.store.count("item") == 0


def test_the_agent_can_neither_see_nor_run_the_confirmation(tools):
    from tdah_tools import APP_MODELS
    mission_id = new_mission(tools)["id"]
    confirmation_id = propose(tools, mission_id).payload["confirmation_id"]
    assert "app_confirm" in APP_MODELS
    assert not {"app_confirm", "tdah_confirm"} & {tool["name"] for tool in TOOLS}
    for name in ("app_confirm", "tdah_confirm"):
        assert error_of(tools, name, confirmation_id=confirmation_id).code == "INVALID_ARGUMENTS"
    with pytest.raises(TdahError) as caught:
        tools.run_app("app_confirm", {"confirmation_id": confirmation_id})
    assert caught.value.code == "TDAH_NOT_AUTHORISED"
    assert tools.store.count("item") == 0 and tools.store.open_pending_action(confirmation_id)


def test_the_mission_shows_its_pending_actions_and_the_persons_decision(tools):
    mission_id = new_mission(tools)["id"]
    first = propose(tools, mission_id).payload["confirmation_id"]
    second = propose(tools, mission_id, reason="Autre question").payload["confirmation_id"]
    shown = mission(tools, mission_id)["pending_actions"]
    assert [(p["id"], p["status"], p["reason"]) for p in shown] == [(first, "open", BEYOND),
                                                                   (second, "open", "Autre question")]
    assert shown[0]["tool"] == "tdah_create_item" and shown[0]["arguments"]["title"] == "Envoyer la lettre"
    confirm(tools, first)
    tools.store.reject_pending_action(second)
    assert [p["status"] for p in mission(tools, mission_id)["pending_actions"]] == ["confirmed", "rejected"]
    assert mission(tools, new_mission(tools)["id"])["pending_actions"] == []


# ── The mission tells the truth after the person's decision (decided 2026-12-16) ──

def test_a_confirmation_sets_the_mission_running_in_the_same_change(tools):
    mission_id = new_mission(tools)["id"]
    receipt = confirm(tools, propose(tools, mission_id).payload["confirmation_id"])
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("running", "Action confirmée")
    assert {c["entity"] for c in tools.store.changes(receipt["change_group_id"])} == {"item", "mission"}
    tools.store.undo(receipt["change_group_id"], "user")
    assert (mission(tools, mission_id)["status"], mission(tools, mission_id)["status_reason"]) == ("needs_decision",
                                                                                                  BEYOND)


def test_a_rejection_puts_the_mission_back_to_the_agent_in_a_logged_change(tools):
    mission_id = new_mission(tools)["id"]
    assert tools.store.reject_pending_action(propose(tools, mission_id).payload["confirmation_id"])
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("needs_decision", "Action refusée")
    [group] = [g for g in tools.store.change_groups() if g["actor"] == "user" and "authorisation" not in g["counts"]]
    assert group["counts"] == {"mission": {"update": 1}}


def test_a_decision_does_not_overwrite_a_newer_report(tools):
    mission_id = new_mission(tools)["id"]
    first = propose(tools, mission_id).payload["confirmation_id"]
    second = propose(tools, mission_id, reason="Autre question").payload["confirmation_id"]
    confirm(tools, first)
    assert mission(tools, mission_id)["status_reason"] == "Autre question"
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="needs_decision", reason="Plus récent")
    tools.store.reject_pending_action(second)
    assert mission(tools, mission_id)["status_reason"] == "Plus récent"


def test_an_expired_question_no_longer_shows_on_the_mission(tmp_path):
    now = [datetime(2026, 12, 16, 9, 0, tzinfo=timezone.utc)]
    tools = TdahTools(TdahStore(str(tmp_path / "tdah.db"), clock=lambda: now[0]))
    mission_id = new_mission(tools)["id"]
    propose(tools, mission_id)
    now[0] += timedelta(days=8)
    found = mission(tools, mission_id)
    assert (found["status"], found["status_reason"]) == ("needs_decision", "Proposition expirée")
    assert projects(tools)[0]["missions"][0]["status_reason"] == "Proposition expirée"
    assert tools.store.get("mission", mission_id)["status_reason"] == BEYOND
    call(tools, "tdah_report_mission_status", mission_id=mission_id, status="needs_decision", reason="Nouveau")
    assert mission(tools, mission_id)["status_reason"] == "Nouveau"


# ── Undoing a mission's creation after proposals (#118) ──────────────────────

def undo_as_person(tools, group):
    return TdahTools(tools.store, actor="user", photos=tools.photos).run("tdah_undo", {"change_group_id": group})


def test_a_mission_with_decided_proposals_can_be_undone_to_nothing(tools):
    mission_id = new_mission(tools)["id"]
    confirm(tools, propose(tools, mission_id).payload["confirmation_id"])
    assert tools.store.reject_pending_action(propose(tools, mission_id, reason="Autre").payload["confirmation_id"])
    for group in [g["change_group_id"] for g in tools.store.change_groups()]:  # newest first
        assert undo_as_person(tools, group)["undone"]
    assert tools.store.count("mission") == 0 and tools.store.count("project") == 0
    assert tools.store.count("item") == 0 and tools.store.pending_actions(open_only=False) == []


def test_a_mission_with_an_expired_proposal_can_be_undone(tmp_path):
    now = [datetime(2026, 12, 16, 9, 0, tzinfo=timezone.utc)]
    tools = TdahTools(TdahStore(str(tmp_path / "tdah.db"), clock=lambda: now[0]))
    new_mission(tools)
    propose(tools, tools.store.rows("mission")[0]["id"])
    now[0] += timedelta(days=8)
    for group in [g["change_group_id"] for g in tools.store.change_groups()]:
        assert undo_as_person(tools, group)["undone"]
    assert tools.store.count("mission") == 0 and tools.store.pending_actions(open_only=False) == []


def test_a_mission_waiting_for_the_persons_decision_cannot_be_undone(tools):
    receipt = new_mission(tools)
    confirmation_id = propose(tools, receipt["id"]).payload["confirmation_id"]
    for undoer in (tools, app(tools)):
        with pytest.raises(TdahError) as caught:
            undoer.run("tdah_undo", {"change_group_id": receipt["change_group_id"]})
        assert caught.value.code == "TDAH_UNDO_REFUSED"
        assert "confirm or reject" in caught.value.message and "FOREIGN KEY" not in caught.value.message
    assert tools.store.get("mission", receipt["id"]) and tools.store.open_pending_action(confirmation_id)


def test_a_drop_may_carry_a_reminder_on_its_items(tools):
    receipt = call(tools, "tdah_add_capture_with_items", source="text", raw_text="Appeler le garage, rappelle-moi à 15 h",
                   items=[{"kind": "task", "title": "Appeler le garage", "remind_at": "2026-12-17T15:00"}])
    [item] = call(tools, "tdah_list_items")["items"]
    assert item["remind_at"] == "2026-12-17T15:00" and receipt["item_ids"] == [item["id"]]
    assert error_of(tools, "tdah_add_capture_with_items", source="text", raw_text="x",
                    items=[{"kind": "task", "title": "x", "remind_at": "demain 15h"}]).code == "INVALID_ARGUMENTS"


# ── The person picks a day for an uncertain date (#93, spec §12.4) ───────────

def test_the_person_sets_a_firm_day_keeping_their_words_in_one_undoable_change(tools):
    item_id = new_item(tools, due_uncertain=True, due_hint="début de semaine prochaine")
    receipt = app(tools).run_app("app_set_due", {"item_id": item_id, "due_at": "2026-12-21"})
    [change] = tools.store.changes(receipt["change_group_id"])
    assert change["actor"] == "user"
    item = tools.store.get("item", item_id)
    assert (item["due_at"], item["due_uncertain"], item["due_hint"]) == ("2026-12-21", 0, "début de semaine prochaine")
    call(app(tools), "tdah_undo", change_group_id=receipt["change_group_id"])
    item = tools.store.get("item", item_id)
    assert (item["due_at"], item["due_uncertain"]) == (None, 1)


@pytest.mark.parametrize("due_at", ["", "2026-02-30", "2026-12-21T10:00", "21/12/2026", "2026-1-5", 20261221, None,
                                    "٢٠٢٦-12-21", "２０２６-12-21"])
def test_the_day_is_a_real_date(tools, due_at):
    item_id = new_item(tools, due_uncertain=True, due_hint="bientôt")
    with pytest.raises(TdahError) as caught:
        app(tools).run_app("app_set_due", {"item_id": item_id, "due_at": due_at})
    assert caught.value.code == "INVALID_ARGUMENTS" and tools.store.get("item", item_id)["due_uncertain"] == 1


def test_a_day_is_set_only_on_an_open_item_that_exists(tools):
    with pytest.raises(TdahError) as caught:
        app(tools).run_app("app_set_due", {"item_id": "nope", "due_at": "2026-12-21"})
    assert caught.value.code == "TDAH_NOT_FOUND"
    item_id = new_item(tools, due_uncertain=True, due_hint="bientôt")
    call(tools, "tdah_update_item", id=item_id, state="done")
    with pytest.raises(TdahError) as caught:
        app(tools).run_app("app_set_due", {"item_id": item_id, "due_at": "2026-12-21"})
    assert caught.value.code == "INVALID_ARGUMENTS" and tools.store.get("item", item_id)["due_at"] is None


# ── The person picks one of the alternatives (#93, spec §12.4) ───────────────

def _with_alternatives(tools):
    first, second, third = (new_item(tools, title=t) for t in ("Garage", "Dossier", "Bureau"))
    call(tools, "tdah_set_next_action", item_id=first, reason="Échéance vendredi.",
         alternatives=[_alt(second, "Puis le dossier."), _alt(third, "Simple.")])
    return first, second, third


def test_the_person_makes_an_alternative_the_next_action_with_its_reason(tools):
    first, second, third = _with_alternatives(tools)
    receipt = app(tools).run_app("app_choose_alternative", {"item_id": third})
    [change] = tools.store.changes(receipt["change_group_id"])
    assert change["actor"] == "user"
    current = call(tools, "tdah_get_next_action")["next_action"]
    assert (current["item_id"], current["reason"], current["chosen_by"]) == (third, "Simple.", "user")
    assert [(a["item"]["id"], a["reason"]) for a in current["alternatives"]] == [
        (second, "Puis le dossier."), (first, "Échéance vendredi.")]


def test_choosing_an_alternative_can_be_undone(tools):
    first, second, third = _with_alternatives(tools)
    receipt = app(tools).run_app("app_choose_alternative", {"item_id": second})
    call(app(tools), "tdah_undo", change_group_id=receipt["change_group_id"])
    current = call(tools, "tdah_get_next_action")["next_action"]
    assert (current["item_id"], current["chosen_by"]) == (first, "agent")
    assert [a["item"]["id"] for a in current["alternatives"]] == [second, third]


def test_only_a_stored_alternative_still_an_open_task_can_be_chosen(tools):
    first, second, third = _with_alternatives(tools)
    other = new_item(tools, title="Autre")
    call(tools, "tdah_update_item", id=third, state="done")
    for item_id in (other, first, third, "nope"):
        with pytest.raises(TdahError) as caught:
            app(tools).run_app("app_choose_alternative", {"item_id": item_id})
        assert caught.value.code == "INVALID_ARGUMENTS", item_id
    call(tools, "tdah_update_item", id=second, kind="idea")
    with pytest.raises(TdahError) as caught:
        app(tools).run_app("app_choose_alternative", {"item_id": second})
    assert caught.value.code == "INVALID_ARGUMENTS"
    assert tools.store.next_action()["item_id"] == first


def test_nothing_to_choose_without_a_next_action_or_after_a_triage(tools):
    item_id = new_item(tools)
    with pytest.raises(TdahError) as caught:
        app(tools).run_app("app_choose_alternative", {"item_id": item_id})
    assert caught.value.code == "INVALID_ARGUMENTS"
    call(tools, "tdah_set_next_action", kind="triage", reason="On trie ?")
    with pytest.raises(TdahError) as caught:
        app(tools).run_app("app_choose_alternative", {"item_id": item_id})
    assert caught.value.code == "INVALID_ARGUMENTS"


# ── Mind map of an idea (spec §12.5, #105) ───────────────────────────────────

BRANCHES = [("interest", "Intérêt"), ("benefits", "Bénéfices"), ("constraints", "Contraintes"),
            ("unknowns", "Inconnues"), ("first_action", "Première action")]


def new_idea(tools, title="Jardinage"):
    return call(tools, "tdah_upsert_project", title=title, kind="idea")["id"]


def add_node(tools, project_id, branch="unknowns", label="Faut-il des photos ?", **kw):
    return call(tools, "tdah_add_idea_node", project_id=project_id, branch=branch, label=label, **kw)


def idea_map(tools, project_id):
    return call(tools, "tdah_get_idea_map", project_id=project_id)


def test_an_empty_map_has_the_five_branches_in_order(tools):
    idea = new_idea(tools)
    assert idea_map(tools, idea) == {
        "project_id": idea, "title": "Jardinage", "count": 0, "max": 30,
        "branches": [{"branch": branch, "label": label, "nodes": []} for branch, label in BRANCHES]}


def test_a_node_goes_last_under_its_branch_or_parent_in_one_undoable_change(tools):
    idea = new_idea(tools)
    first = add_node(tools, idea, label="  Faut-il des photos ?  ")
    assert set(first) == {"node_id", "change_group_id"}
    second = add_node(tools, idea, label="Quel budget ?")
    child = add_node(tools, idea, label="Moins de 50 €", parent_id=second["node_id"])
    shown = idea_map(tools, idea)
    assert shown["count"] == 3
    [unknowns] = [b for b in shown["branches"] if b["branch"] == "unknowns"]
    assert unknowns["nodes"] == [
        {"id": first["node_id"], "label": "Faut-il des photos ?", "children": []},
        {"id": second["node_id"], "label": "Quel budget ?",
         "children": [{"id": child["node_id"], "label": "Moins de 50 €", "children": []}]}]
    [entry] = tools.store.changes(child["change_group_id"])
    assert (entry["actor"], entry["entity"]) == ("agent", "idea_node")
    call(tools, "tdah_undo", change_group_id=child["change_group_id"])
    assert idea_map(tools, idea)["count"] == 2


def test_only_an_idea_project_has_a_map(tools):
    task = call(tools, "tdah_upsert_project", title="Bureau", kind="real_world")["id"]
    assert error_of(tools, "tdah_get_idea_map", project_id=task).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_add_idea_node", project_id=task, branch="interest", label="x").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_get_idea_map", project_id="nope").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_add_idea_node", project_id="nope", branch="interest", label="x").code == "TDAH_NOT_FOUND"


@pytest.mark.parametrize("label", ["", "   ", "x" * 121, None, 5])
def test_a_label_is_one_to_120_characters_once_trimmed(tools, label):
    idea = new_idea(tools)
    assert error_of(tools, "tdah_add_idea_node", project_id=idea, branch="interest", label=label).code == \
        "INVALID_ARGUMENTS"
    assert add_node(tools, idea, label=" " + "x" * 120 + " ")["node_id"]


def test_a_branch_is_one_of_the_five(tools):
    idea = new_idea(tools)
    assert error_of(tools, "tdah_add_idea_node", project_id=idea, branch="other", label="x").code == "INVALID_ARGUMENTS"


def test_a_sub_node_stays_under_its_parents_branch_and_idea(tools):
    idea, other = new_idea(tools), new_idea(tools, "Vélo")
    parent = add_node(tools, idea)["node_id"]
    assert error_of(tools, "tdah_add_idea_node", project_id=idea, branch="benefits", label="x",
                    parent_id=parent).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_add_idea_node", project_id=other, branch="unknowns", label="x",
                    parent_id=parent).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_add_idea_node", project_id=idea, branch="unknowns", label="x",
                    parent_id="nope").code == "TDAH_NOT_FOUND"


def test_no_more_than_two_levels_under_a_branch(tools):
    idea = new_idea(tools)
    parent = add_node(tools, idea)["node_id"]
    child = add_node(tools, idea, parent_id=parent)["node_id"]
    refused = error_of(tools, "tdah_add_idea_node", project_id=idea, branch="unknowns", label="x", parent_id=child)
    assert refused.code == "INVALID_ARGUMENTS" and refused.payload["reason"] == "too_deep"
    assert idea_map(tools, idea)["count"] == 2


def test_the_thirty_first_node_is_refused_as_map_full(tools):
    idea = new_idea(tools)
    for i in range(30):
        add_node(tools, idea, label=f"Nœud {i}")
    refused = error_of(tools, "tdah_add_idea_node", project_id=idea, branch="interest", label="Un de trop")
    assert refused.code == "INVALID_ARGUMENTS" and refused.payload["reason"] == "map_full"
    assert idea_map(tools, idea)["count"] == 30


def test_a_node_is_renamed_in_one_undoable_change(tools):
    idea = new_idea(tools)
    node = add_node(tools, idea)["node_id"]
    receipt = call(tools, "tdah_rename_idea_node", node_id=node, label="  Des photos ou pas ?  ")
    assert set(receipt) == {"change_group_id"}
    assert idea_map(tools, idea)["branches"][3]["nodes"][0]["label"] == "Des photos ou pas ?"
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    assert idea_map(tools, idea)["branches"][3]["nodes"][0]["label"] == "Faut-il des photos ?"


def test_a_rename_needs_a_real_label_and_node(tools):
    node = add_node(tools, new_idea(tools))["node_id"]
    for label in ("", "  ", "x" * 121):
        assert error_of(tools, "tdah_rename_idea_node", node_id=node, label=label).code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_rename_idea_node", node_id="nope", label="x").code == "TDAH_NOT_FOUND"
    assert error_of(tools, "tdah_remove_idea_node", node_id="nope").code == "TDAH_NOT_FOUND"


def test_removing_a_node_removes_its_sub_nodes_and_one_undo_brings_them_all_back(tools):
    idea = new_idea(tools)
    kept = add_node(tools, idea, label="Quelle saison ?")["node_id"]
    parent = add_node(tools, idea)["node_id"]
    children = [add_node(tools, idea, label=f"Idée {i}", parent_id=parent)["node_id"] for i in range(2)]
    before = idea_map(tools, idea)
    receipt = call(tools, "tdah_remove_idea_node", node_id=parent)
    assert set(receipt) == {"change_group_id"}
    assert {c["entity_id"] for c in tools.store.changes(receipt["change_group_id"])} == {parent, *children}
    after = idea_map(tools, idea)
    assert after["count"] == 1 and [n["id"] for n in after["branches"][3]["nodes"]] == [kept]
    call(tools, "tdah_undo", change_group_id=receipt["change_group_id"])
    assert idea_map(tools, idea) == before


def test_undoing_an_add_is_refused_once_a_sub_node_was_added_under_it(tools):
    idea = new_idea(tools)
    added = add_node(tools, idea)
    add_node(tools, idea, label="Moins de 50 €", parent_id=added["node_id"])
    assert error_of(tools, "tdah_undo", change_group_id=added["change_group_id"]).code == "TDAH_UNDO_REFUSED"
    assert idea_map(tools, idea)["count"] == 2


def test_undoing_an_add_is_refused_once_the_node_was_renamed(tools):
    idea = new_idea(tools)
    added = add_node(tools, idea)
    call(tools, "tdah_rename_idea_node", node_id=added["node_id"], label="Des photos ?")
    assert error_of(tools, "tdah_undo", change_group_id=added["change_group_id"]).code == "TDAH_UNDO_REFUSED"


def test_undoing_a_removal_that_would_overfill_the_map_is_refused(tools):
    idea = new_idea(tools)
    first = add_node(tools, idea)["node_id"]
    for i in range(29):
        add_node(tools, idea, label=f"Nœud {i}")
    removed = call(tools, "tdah_remove_idea_node", node_id=first)
    add_node(tools, idea, label="Le trentième")
    assert error_of(tools, "tdah_undo", change_group_id=removed["change_group_id"]).code == "TDAH_UNDO_REFUSED"
    assert idea_map(tools, idea)["count"] == 30


def test_a_node_of_a_project_no_longer_an_idea_is_left_alone(tools):
    idea = new_idea(tools)
    node = add_node(tools, idea)["node_id"]
    call(tools, "tdah_upsert_project", id=idea, kind="digital")
    assert error_of(tools, "tdah_rename_idea_node", node_id=node, label="x").code == "INVALID_ARGUMENTS"
    assert error_of(tools, "tdah_remove_idea_node", node_id=node).code == "INVALID_ARGUMENTS"


def test_the_persons_map_actions_are_app_only_and_logged_as_theirs(tools):
    from tdah_tools import APP_MODELS
    names = {"app_get_idea_map", "app_add_idea_node", "app_rename_idea_node", "app_remove_idea_node"}
    assert names <= set(APP_MODELS) and not names & {tool["name"] for tool in TOOLS}
    idea = new_idea(tools)
    person = app(tools)
    node = person.run_app("app_add_idea_node", {"project_id": idea, "branch": "interest", "label": "x"})["node_id"]
    renamed = person.run_app("app_rename_idea_node", {"node_id": node, "label": "y"})
    assert [c["actor"] for c in tools.store.changes(renamed["change_group_id"])] == ["user"]
    assert person.run_app("app_get_idea_map", {"project_id": idea}) == idea_map(tools, idea)
    person.run_app("app_remove_idea_node", {"node_id": node})
    assert idea_map(tools, idea)["count"] == 0


def test_the_map_never_rewrites_the_ideas_sheet(tools):
    idea = call(tools, "tdah_upsert_project", title="Jardinage", kind="idea", unknowns="La météo")["id"]
    node = add_node(tools, idea)["node_id"]
    call(tools, "tdah_rename_idea_node", node_id=node, label="Des photos ?")
    call(tools, "tdah_remove_idea_node", node_id=node)
    assert tools.store.get("project", idea)["unknowns"] == "La météo"
