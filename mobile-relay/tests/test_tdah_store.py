"""TDAH storage (SPEC-tdah-hermes §4): its own SQLite file; captures, items and the next action; every write recorded
in change_log so a whole group can be undone; nothing the person dropped is ever deleted by a write."""
import sqlite3
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import tdah_store
from tdah_store import Op, TdahStore, UndoRefused


class Clock:
    def __init__(self):
        self.now = datetime(2026, 12, 13, 9, 0, tzinfo=timezone.utc)

    def __call__(self):
        return self.now


@pytest.fixture
def clock():
    return Clock()


@pytest.fixture
def store(tmp_path, clock):
    return TdahStore(str(tmp_path / "tdah.db"), clock=clock)


def _capture(store, **kw):
    values = {"source": "text", "raw_text": "Appeler le garage avant jeudi", "received_at": "2026-12-13T09:00:00+00:00",
              **kw}
    group = store.apply("agent", [Op.insert("capture", values)])
    return store.changes(group)[0]["entity_id"]


def _item(store, actor="agent", **kw):
    values = {"kind": "task", "title": "Appeler le garage", "source": actor, **kw}
    group = store.apply(actor, [Op.insert("item", values)])
    return store.changes(group)[0]["entity_id"]


# ── Schema ───────────────────────────────────────────────────────────────────

def test_creates_every_table_of_the_spec(store):
    assert {"capture", "item", "item_group", "next_action", "change_log"} <= store.tables()


def test_opening_a_file_made_before_groups_adds_them_and_keeps_its_data(tmp_path):
    path = str(tmp_path / "tdah.db")
    start = tdah_store._SCHEMA.index("CREATE TABLE IF NOT EXISTS item_group")
    without_groups = tdah_store._SCHEMA[:start] + tdah_store._SCHEMA[tdah_store._SCHEMA.index(");", start) + 2:]
    old = sqlite3.connect(path)
    old.executescript(without_groups)
    old.execute("INSERT INTO item (id, kind, title, source, created_at, updated_at)"
                " VALUES ('i1', 'task', 'Appeler le garage', 'user', '2026-12-01', '2026-12-01')")
    old.commit()
    assert "item_group" not in {r[0] for r in old.execute("SELECT name FROM sqlite_master WHERE type = 'table'")}
    old.close()
    store = TdahStore(path)
    assert "item_group" in store.tables()
    assert store.get("item", "i1")["title"] == "Appeler le garage"
    store.apply("agent", [Op.insert("item_group", {"name": "Voiture"}, ref="g"),
                          Op.update("item", "i1", {"group_id": Op.ref("g")})])
    assert store.get("item_group", store.get("item", "i1")["group_id"])["name"] == "Voiture"


def test_opening_a_file_made_before_calendar_outcomes_adds_the_column_and_keeps_its_proposals(tmp_path):
    path = str(tmp_path / "tdah.db")
    store = TdahStore(path)
    pending_id = _propose(store, _mission(store))
    with sqlite3.connect(path) as old:
        old.execute("ALTER TABLE pending_action DROP COLUMN outcome")
    reopened = TdahStore(path)
    [pending] = reopened.pending_actions()
    assert pending["id"] == pending_id and pending["outcome"] is None


def test_an_item_has_no_reminder_until_one_is_set(store):
    item_id = _item(store)
    assert store.get("item", item_id)["remind_at"] is None
    store.apply("agent", [Op.update("item", item_id, {"remind_at": "2026-12-17T15:00"})])
    assert store.get("item", item_id)["remind_at"] == "2026-12-17T15:00"


def test_opening_a_file_made_before_reminders_adds_the_column_and_keeps_its_items(tmp_path):
    path = str(tmp_path / "tdah.db")
    item_id = _item(TdahStore(path))
    with sqlite3.connect(path) as old:
        old.execute("ALTER TABLE item DROP COLUMN remind_at")
    reopened = TdahStore(path)
    item = reopened.get("item", item_id)
    assert item["title"] == "Appeler le garage" and item["remind_at"] is None
    reopened.apply("agent", [Op.update("item", item_id, {"remind_at": "2026-12-17T15:00"})])
    assert reopened.get("item", item_id)["remind_at"] == "2026-12-17T15:00"


def test_an_item_has_no_duration_until_one_is_set(store):
    item_id = _item(store)
    assert store.get("item", item_id)["duration_min"] is None
    store.apply("agent", [Op.update("item", item_id, {"duration_min": 5})])
    assert store.get("item", item_id)["duration_min"] == 5


@pytest.mark.parametrize("minutes", [0, -5, 481])
def test_a_duration_is_whole_minutes_from_1_to_480(store, minutes):
    item_id = _item(store)
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("agent", [Op.update("item", item_id, {"duration_min": minutes})])
    assert store.get("item", item_id)["duration_min"] is None


def test_opening_a_file_made_before_item_projects_adds_the_column_and_keeps_its_items(tmp_path):
    path = str(tmp_path / "tdah.db")
    item_id = _item(TdahStore(path))
    with sqlite3.connect(path) as old:
        old.execute("ALTER TABLE item DROP COLUMN project_id")
    reopened = TdahStore(path)
    item = reopened.get("item", item_id)
    assert item["title"] == "Appeler le garage" and item["project_id"] is None
    with pytest.raises(sqlite3.IntegrityError):
        reopened.apply("agent", [Op.update("item", item_id, {"project_id": "missing"})])


def test_opening_a_file_made_before_durations_adds_the_column_and_keeps_its_items(tmp_path):
    path = str(tmp_path / "tdah.db")
    item_id = _item(TdahStore(path))
    with sqlite3.connect(path) as old:
        old.execute("ALTER TABLE item DROP COLUMN duration_min")
    reopened = TdahStore(path)
    item = reopened.get("item", item_id)
    assert item["title"] == "Appeler le garage" and item["duration_min"] is None
    reopened.apply("agent", [Op.update("item", item_id, {"duration_min": 480})])
    assert reopened.get("item", item_id)["duration_min"] == 480
    with pytest.raises(sqlite3.IntegrityError):
        reopened.apply("agent", [Op.update("item", item_id, {"duration_min": 481})])


def test_a_pending_action_outcome_is_one_of_the_phones_reports(store):
    pending_id = _propose(store, _mission(store))
    with pytest.raises(sqlite3.IntegrityError), store._connect() as conn:
        conn.execute("UPDATE pending_action SET outcome = 'maybe' WHERE id = ?", (pending_id,))


def test_the_file_is_its_own(tmp_path):
    path = tmp_path / "tdah.db"
    TdahStore(str(path))
    assert path.exists()


def test_capture_source_is_text_voice_or_photo(store):
    with pytest.raises(sqlite3.IntegrityError):
        _capture(store, source="email")


def test_only_a_photo_capture_carries_a_file(store):
    _capture(store, source="photo", file_ref="uploads/ticket.jpg")
    with pytest.raises(sqlite3.IntegrityError):
        _capture(store, source="voice", file_ref="audio/note.m4a")


def test_capture_starts_new_and_can_be_kept_as_is(store):
    capture_id = _capture(store)
    assert store.get("capture", capture_id)["status"] == "new"
    store.apply("agent", [Op.update("capture", capture_id, {"status": "kept"})])
    assert store.get("capture", capture_id)["status"] == "kept"


def test_item_defaults(store):
    row = store.get("item", _item(store))
    assert row["state"] == "open" and row["due_uncertain"] == 0 and row["due_at"] is None
    assert row["note"] == "" and row["group_id"] is None and row["capture_id"] is None


def test_item_kind_and_state_are_closed_lists(store):
    with pytest.raises(sqlite3.IntegrityError):
        _item(store, kind="habit")
    with pytest.raises(sqlite3.IntegrityError):
        _item(store, state="deleted")


def test_an_uncertain_due_date_never_carries_a_precise_date(store):
    item_id = _item(store, due_uncertain=1, due_hint="début de semaine prochaine ?")
    assert store.get("item", item_id)["due_hint"] == "début de semaine prochaine ?"
    with pytest.raises(sqlite3.IntegrityError):
        _item(store, due_uncertain=1, due_at="2026-12-14")


def test_an_item_can_point_to_its_capture_in_the_same_group(store):
    group = store.apply("agent", [
        Op.insert("capture", {"source": "text", "raw_text": "garage + idée d'app", "received_at": "2026-12-13"},
                  ref="c"),
        Op.insert("item", {"kind": "task", "title": "Appeler le garage", "source": "agent", "capture_id": Op.ref("c")}),
        Op.insert("item", {"kind": "idea", "title": "App de jardinage", "source": "agent", "capture_id": Op.ref("c")}),
    ])
    capture_id = store.changes(group)[0]["entity_id"]
    assert sorted(row["kind"] for row in store.rows("item", capture_id=capture_id)) == ["idea", "task"]


def test_a_capture_inserted_in_a_group_can_be_triaged_in_the_same_group(store):
    group = store.apply("agent", [
        Op.insert("capture", {"source": "text", "raw_text": "garage", "received_at": "2026-12-13"}, ref="c"),
        Op.insert("item", {"kind": "task", "title": "Appeler le garage", "source": "agent", "capture_id": Op.ref("c")}),
        Op.update("capture", Op.ref("c"), {"status": "processed"}),
    ])
    [capture] = store.rows("capture")
    assert capture["status"] == "processed" and [c["entity_id"] for c in store.changes(group)][::2] == [capture["id"]] * 2
    store.undo(group, "user")
    assert store.rows("capture") == [] and store.rows("item") == []


def test_an_item_must_reference_an_existing_capture(store):
    with pytest.raises(sqlite3.IntegrityError):
        _item(store, capture_id="missing")


# ── Next action ──────────────────────────────────────────────────────────────

def test_next_action_on_an_item_has_a_reason(store):
    item_id = _item(store)
    store.set_next_action("agent", item_id=item_id, reason="Cinq minutes suffisent, et le délai se ferme vendredi.")
    current = store.next_action()
    assert current["kind"] == "item" and current["item_id"] == item_id and current["chosen_by"] == "agent"
    with pytest.raises(sqlite3.IntegrityError):
        store.set_next_action("agent", item_id=item_id, reason="")


def test_next_action_can_be_a_triage_with_the_agent(store):
    store.set_next_action("agent", kind="triage", reason="14 éléments en attente : on en trie 5 ensemble ?")
    assert store.next_action()["kind"] == "triage" and store.next_action()["item_id"] is None
    with pytest.raises(sqlite3.IntegrityError):
        store.set_next_action("agent", kind="triage", item_id=_item(store), reason="x")


def test_there_is_only_one_current_next_action_and_the_person_can_change_it(store):
    first, second = _item(store), _item(store, title="Relire le devis")
    store.set_next_action("agent", item_id=first, reason="Échéance vendredi.")
    store.set_next_action("user", item_id=second, reason="Choisie par toi.")
    assert store.count("next_action") == 1
    assert store.next_action()["item_id"] == second and store.next_action()["chosen_by"] == "user"


def test_changing_the_next_action_can_be_undone(store):
    first, second = _item(store), _item(store, title="Relire le devis")
    store.set_next_action("agent", item_id=first, reason="Échéance vendredi.")
    group = store.set_next_action("user", item_id=second, reason="Choisie par toi.")
    store.undo(group, "user")
    assert store.next_action()["item_id"] == first and store.next_action()["chosen_by"] == "agent"


def test_a_next_action_keeps_its_alternatives_in_order_and_a_new_one_without_them_keeps_none(store):
    first, second, third = _item(store), _item(store), _item(store)
    alternatives = [{"item_id": third, "reason": "Puis le dossier."}, {"item_id": second, "reason": "Ensuite."}]
    store.set_next_action("agent", item_id=first, reason="Échéance vendredi.", alternatives=alternatives)
    assert store.next_action()["alternatives"] == alternatives
    store.set_next_action("agent", item_id=second, reason="Seule tâche ouverte.")
    assert store.next_action()["alternatives"] == []


def test_alternatives_change_in_the_next_actions_change_group_and_come_back_on_undo(store):
    first, second = _item(store), _item(store)
    kept = [{"item_id": second, "reason": "Ensuite."}]
    store.set_next_action("agent", item_id=first, reason="Échéance vendredi.", alternatives=kept)
    group = store.set_next_action("agent", kind="triage", reason="Trop de choses : on trie ?")
    [change] = store.changes(group)
    assert change["entity"] == "next_action"
    store.undo(group, "user")
    assert store.next_action()["item_id"] == first and store.next_action()["alternatives"] == kept


def test_opening_a_file_made_before_alternatives_adds_them_empty_and_keeps_the_next_action(tmp_path):
    path = str(tmp_path / "tdah.db")
    old_store = TdahStore(path)
    item_id = _item(old_store)
    old_store.set_next_action("agent", item_id=item_id, reason="Échéance vendredi.")
    with sqlite3.connect(path) as old:
        old.execute("ALTER TABLE next_action DROP COLUMN alternatives")
    reopened = TdahStore(path)
    assert reopened.next_action()["item_id"] == item_id and reopened.next_action()["alternatives"] == []


def test_no_next_action_yet(store):
    assert store.next_action() is None


# ── Nothing deleted silently ─────────────────────────────────────────────────

def test_captures_and_items_cannot_be_deleted_by_a_write(store):
    capture_id, item_id = _capture(store), _item(store)
    with pytest.raises(ValueError):
        store.apply("agent", [Op.delete("item", item_id)])
    with pytest.raises(ValueError):
        store.apply("user", [Op.delete("capture", capture_id)])
    assert store.get("item", item_id) and store.get("capture", capture_id)


def test_abandoning_is_a_state_with_an_optional_reason(store):
    item_id = _item(store)
    store.apply("user", [Op.update("item", item_id, {"state": "abandoned"})])
    assert store.get("item", item_id)["state"] == "abandoned" and store.get("item", item_id)["state_reason"] is None
    store.apply("user", [Op.update("item", item_id, {"state": "abandoned", "state_reason": "Plus utile"})])
    assert store.get("item", item_id)["state_reason"] == "Plus utile"


def test_grouping_puts_an_item_in_a_group(store):
    item_id = _item(store)
    store.apply("agent", [Op.insert("item_group", {"name": "Paperasse santé"}, ref="g"),
                          Op.update("item", item_id, {"group_id": Op.ref("g")})])
    group_id = store.get("item", item_id)["group_id"]
    assert store.get("item_group", group_id)["name"] == "Paperasse santé"


# ── Writes, history and undo ─────────────────────────────────────────────────

def test_unknown_entity_or_column_is_rejected_before_touching_sql(store):
    with pytest.raises(ValueError):
        store.apply("user", [Op.insert("budget", {"name": "x"})])
    with pytest.raises(ValueError):
        store.apply("user", [Op.insert("item", {"kind": "task", "title": "x", "source": "user", "drop table": 1})])


def test_actor_is_user_or_agent(store):
    with pytest.raises(ValueError):
        store.apply("hermes", [Op.insert("item", {"kind": "task", "title": "x", "source": "agent"})])


def test_a_group_is_all_or_nothing(store):
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("agent", [Op.insert("item", {"kind": "task", "title": "ok", "source": "agent"}),
                              Op.insert("item", {"kind": "nope", "title": "bad", "source": "agent"})])
    assert store.count("item") == 0


def test_every_write_records_who_and_before_after(store):
    item_id = _item(store)
    group = store.apply("user", [Op.update("item", item_id, {"state": "postponed", "postponed_until": "2026-12-19"})])
    [entry] = store.changes(group)
    assert entry["actor"] == "user" and entry["before"]["state"] == "open" and entry["after"]["state"] == "postponed"


def test_undo_restores_the_state_before_the_group(store):
    item_id = _item(store)
    group = store.apply("user", [Op.update("item", item_id, {"state": "abandoned", "state_reason": "Plus utile"})])
    store.undo(group, "user")
    row = store.get("item", item_id)
    assert row["state"] == "open" and row["state_reason"] is None


def test_undo_restores_an_item_that_other_rows_point_to(store):
    item_id = _item(store)
    store.set_next_action("agent", item_id=item_id, reason="Échéance vendredi.")
    group = store.apply("user", [Op.update("item", item_id, {"state": "postponed", "postponed_until": "2026-12-14"})])
    store.undo(group, "user")
    row = store.get("item", item_id)
    assert row["state"] == "open" and row["postponed_until"] is None
    assert store.next_action()["item_id"] == item_id


def test_undo_is_refused_when_unknown_repeated_or_overtaken(store):
    item_id = _item(store)
    first = store.apply("user", [Op.update("item", item_id, {"state": "postponed"})])
    store.apply("agent", [Op.update("item", item_id, {"title": "Appeler le garage (CT)"})])
    with pytest.raises(UndoRefused):
        store.undo(first, "user")
    with pytest.raises(UndoRefused):
        store.undo("unknown", "user")
    last = store.apply("user", [Op.update("item", item_id, {"state": "done"})])
    store.undo(last, "user")
    with pytest.raises(UndoRefused):
        store.undo(last, "user")


def test_change_log_is_kept_90_days(store, clock):
    item_id = _item(store)
    group = store.apply("user", [Op.update("item", item_id, {"state": "done"})])
    clock.now += timedelta(days=89)
    assert store.purge_change_log() == 0
    clock.now += timedelta(days=2)
    assert store.purge_change_log() == 2
    with pytest.raises(UndoRefused):
        store.undo(group, "user")
    assert store.get("item", item_id)["state"] == "done"


def test_the_app_token_is_stored_as_a_hash_and_a_new_one_revokes_the_old(store):
    first = store.issue_app_token()
    assert store.verify_app_token(first)
    assert not store.verify_app_token("") and not store.verify_app_token("wrong")
    with sqlite3.connect(store.path) as conn:
        assert first not in {row[0] for row in conn.execute("SELECT token_hash FROM app_token")}
    second = store.issue_app_token()
    assert store.verify_app_token(second) and not store.verify_app_token(first)


# ── Projects (T-20, spec §4 project) ─────────────────────────────────────────

def _project(store, **kw):
    group = store.apply("agent", [Op.insert("project", {"title": "Bureau", "kind": "real_world", **kw})])
    return store.changes(group)[0]["entity_id"]


def test_project_and_its_steps_are_tables(store):
    assert {"project", "project_step"} <= store.tables()


def test_project_defaults_to_exploring_with_an_empty_sheet(store):
    project = store.get("project", _project(store, kind="idea"))
    assert project["state"] == "exploring"
    assert all(project[f] == "" for f in ("outcome", "limits", "interest", "benefits", "constraints", "unknowns",
                                          "first_action"))


def test_project_kind_and_state_are_closed_lists(store):
    with pytest.raises(sqlite3.IntegrityError):
        _project(store, kind="hobby")
    with pytest.raises(sqlite3.IntegrityError):
        _project(store, state="paused")
    for state in ("exploring", "planned", "delegated", "done", "abandoned"):
        _project(store, state=state)


def test_steps_belong_to_an_existing_project_in_order(store):
    project_id = _project(store)
    store.apply("agent", [Op.insert("project_step", {"project_id": project_id, "position": 1, "title": "Vider"}),
                          Op.insert("project_step", {"project_id": project_id, "position": 0, "title": "Mesurer"})])
    assert [s["title"] for s in store.steps(project_id)] == ["Mesurer", "Vider"]
    assert store.steps(project_id)[0]["state"] == "todo"
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("agent", [Op.insert("project_step", {"project_id": "nope", "position": 0, "title": "x"})])
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("agent", [Op.insert("project_step", {"project_id": project_id, "position": 2, "title": "x",
                                                         "state": "running"})])


def test_a_project_is_never_deleted_by_a_write(store):
    project_id = _project(store)
    with pytest.raises(ValueError):
        store.apply("user", [Op.delete("project", project_id)])


def test_a_project_with_its_steps_is_undone_as_one_group(store):
    group = store.apply("agent", [Op.insert("project", {"title": "Bureau", "kind": "real_world"}, ref="p"),
                                  Op.insert("project_step", {"project_id": Op.ref("p"), "position": 0,
                                                             "title": "Mesurer"})])
    store.undo(group, "user")
    assert store.count("project") == 0 and store.count("project_step") == 0


def test_opening_a_file_made_before_projects_adds_them_and_keeps_its_data(tmp_path):
    path = str(tmp_path / "tdah.db")
    start = tdah_store._SCHEMA.index("CREATE TABLE IF NOT EXISTS project (")
    end = tdah_store._SCHEMA.index("CREATE TABLE IF NOT EXISTS change_log")
    old = sqlite3.connect(path)
    old.executescript(tdah_store._SCHEMA[:start] + tdah_store._SCHEMA[end:])
    old.execute("INSERT INTO item (id, kind, title, source, created_at, updated_at)"
                " VALUES ('i1', 'task', 'Appeler le garage', 'user', '2026-12-01', '2026-12-01')")
    old.commit()
    old.close()
    store = TdahStore(path)
    assert {"project", "project_step"} <= store.tables()
    assert store.get("item", "i1")["title"] == "Appeler le garage"
    _project(store)
    assert store.count("project") == 1


# ── Missions and authorisations (T-21, spec §4 mission, authorisation) ───────

def _mission(store, project_id=None, **kw):
    project_id = project_id or _project(store, kind="digital")
    group = store.apply("agent", [Op.insert("mission", {"project_id": project_id, "goal": "Lettre au bailleur", **kw})])
    return store.changes(group)[0]["entity_id"]


def test_mission_and_authorisation_are_tables(store):
    assert {"mission", "authorisation"} <= store.tables()


def test_a_mission_starts_waiting_for_a_decision_unverified(store):
    mission = store.get("mission", _mission(store))
    assert mission["status"] == "needs_decision" and mission["result_verified"] == 0 and mission["result"] is None


def test_mission_status_is_a_closed_list_and_belongs_to_a_project(store):
    with pytest.raises(sqlite3.IntegrityError):
        _mission(store, status="paused")
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("agent", [Op.insert("mission", {"project_id": "nope", "goal": "x"})])
    for status in ("todo", "running", "needs_decision", "blocked", "done", "failed"):
        _mission(store, status=status)


def test_a_mission_is_never_deleted_by_a_write(store):
    mission_id = _mission(store)
    with pytest.raises(ValueError):
        store.apply("user", [Op.delete("mission", mission_id)])


def test_an_authorisation_names_one_capability_of_the_list(store):
    mission_id = _mission(store)
    for capability in ("document.write", "items.write", "calendar.read", "calendar.write"):
        store.apply("user", [Op.insert("authorisation", {"mission_id": mission_id, "capability": capability,
                                                         "granted_at": "2026-12-16T09:00:00+00:00"})])
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("user", [Op.insert("authorisation", {"mission_id": mission_id, "capability": "web.post",
                                                         "granted_at": "2026-12-16T09:00:00+00:00"})])
    assert store.rows("authorisation", mission_id=mission_id)[0]["scope"] == "{}"


def test_only_the_person_grants_or_revokes_an_authorisation(store):
    mission_id = _mission(store)
    grant = {"mission_id": mission_id, "capability": "document.write", "granted_at": "2026-12-16T09:00:00+00:00"}
    with pytest.raises(PermissionError):
        store.apply("agent", [Op.insert("authorisation", grant)])
    group = store.apply("user", [Op.insert("authorisation", grant)])
    authorisation_id = store.changes(group)[0]["entity_id"]
    with pytest.raises(PermissionError):
        store.apply("agent", [Op.update("authorisation", authorisation_id, {"revoked_at": "2026-12-16T10:00:00+00:00"})])
    with pytest.raises(UndoRefused):
        store.undo(group, "agent")
    assert store.count("authorisation") == 1


def test_only_the_person_marks_a_result_verified(store):
    mission_id = _mission(store)
    with pytest.raises(PermissionError):
        store.apply("agent", [Op.update("mission", mission_id, {"result_verified": 1})])
    with pytest.raises(PermissionError):
        _mission(store, result_verified=1)
    verified = store.apply("user", [Op.update("mission", mission_id, {"result_verified": 1})])
    assert store.get("mission", mission_id)["result_verified"] == 1
    with pytest.raises(UndoRefused):
        store.undo(verified, "agent")
    store.undo(verified, "user")
    assert store.get("mission", mission_id)["result_verified"] == 0


def test_a_mission_has_at_most_one_document_never_deleted(store):
    mission_id = _mission(store)
    group = store.apply("agent", [Op.insert("mission_document", {"mission_id": mission_id, "content": "Brouillon"})])
    document_id = store.changes(group)[0]["entity_id"]
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("agent", [Op.insert("mission_document", {"mission_id": mission_id, "content": "Autre"})])
    with pytest.raises(ValueError):
        store.apply("user", [Op.delete("mission_document", document_id)])


# ── Pending actions (T-23, spec §5.2): frozen, confirmed once by the person ──

def _propose(store, mission_id, reason="Hors limites : écrire au bailleur"):
    return store.propose_action("agent", mission_id, "tdah_create_item",
                                {"kind": "task", "title": "Envoyer", "mission_id": mission_id}, reason)


def test_a_proposal_freezes_the_action_and_puts_the_mission_waiting_in_one_logged_change(store):
    mission_id = _mission(store, status="running")
    pending_id = _propose(store, mission_id)
    [pending] = store.pending_actions()
    assert pending["id"] == pending_id and pending["mission_id"] == mission_id
    assert pending["tool"] == "tdah_create_item" and pending["arguments"]["title"] == "Envoyer"
    assert pending["reason"] == "Hors limites : écrire au bailleur" and pending["status"] == "open"
    assert pending["created_at"] == "2026-12-13T09:00:00.000000+00:00"
    mission = store.get("mission", mission_id)
    assert (mission["status"], mission["status_reason"]) == ("needs_decision", "Hors limites : écrire au bailleur")
    assert store.count("item") == 0
    [entry] = store.changes(store.change_groups()[0]["change_group_id"])
    assert entry["entity"] == "mission" and entry["actor"] == "agent"


def test_a_pending_action_is_not_an_undoable_entity(store):
    assert "pending_action" in store.tables() and "pending_action" not in tdah_store.ENTITIES


def test_a_pending_action_is_claimed_once_inside_the_write(store):
    mission_id = _mission(store)
    pending_id = _propose(store, mission_id)
    assert store.open_pending_action(pending_id)["tool"] == "tdah_create_item"
    store.apply("agent", [Op.insert("item", {"kind": "task", "title": "Envoyer", "source": "agent"})],
                store.claim_pending_action(pending_id))
    assert store.open_pending_action(pending_id) is None
    with pytest.raises(LookupError):
        store.apply("agent", [Op.insert("item", {"kind": "task", "title": "Encore", "source": "agent"})],
                    store.claim_pending_action(pending_id))
    assert store.count("item") == 1
    assert store.pending_actions() == []
    [done] = store.pending_actions(mission_id=mission_id, open_only=False)
    assert done["status"] == "confirmed" and done["decided_at"]


def test_a_failed_write_leaves_the_pending_action_open(store):
    pending_id = _propose(store, _mission(store))
    with pytest.raises(sqlite3.IntegrityError):
        store.apply("agent", [Op.insert("item", {"kind": "nope", "title": "x", "source": "agent"})],
                    store.claim_pending_action(pending_id))
    assert store.open_pending_action(pending_id) is not None


def test_a_rejected_pending_action_can_no_longer_be_confirmed(store):
    mission_id = _mission(store)
    pending_id = _propose(store, mission_id)
    assert store.reject_pending_action(pending_id)
    assert not store.reject_pending_action(pending_id) and not store.reject_pending_action("nope")
    assert store.open_pending_action(pending_id) is None
    with pytest.raises(LookupError):
        store.apply("agent", [], store.claim_pending_action(pending_id))
    [rejected] = store.pending_actions(mission_id=mission_id, open_only=False)
    assert rejected["status"] == "rejected"


def test_a_pending_action_expires_after_7_days(store, clock):
    mission_id = _mission(store)
    pending_id = _propose(store, mission_id)
    clock.now += timedelta(days=6, hours=23)
    assert store.open_pending_action(pending_id) is not None
    clock.now += timedelta(hours=1)
    assert store.open_pending_action(pending_id) is None and store.pending_actions() == []
    assert not store.reject_pending_action(pending_id)
    [expired] = store.pending_actions(mission_id=mission_id, open_only=False)
    assert expired["status"] == "expired"


def test_a_proposal_waiting_for_the_person_cannot_be_undone(store, clock):
    mission_id = _mission(store)
    _propose(store, mission_id)
    group = store.change_groups()[0]["change_group_id"]
    for actor in ("agent", "user"):
        with pytest.raises(UndoRefused):
            store.undo(group, actor)
    assert store.get("mission", mission_id)["status_reason"] == "Hors limites : écrire au bailleur"
    clock.now += timedelta(days=8)
    store.undo(group, "agent")
    assert store.get("mission", mission_id)["status_reason"] is None


def test_undoing_a_mission_creation_removes_its_decided_proposals_in_the_same_transaction(store):
    project_id = _project(store, kind="digital")
    created = store.apply("agent", [Op.insert("mission", {"project_id": project_id, "goal": "Lettre"})])
    mission_id = store.changes(created)[0]["entity_id"]
    store.reject_pending_action(_propose(store, mission_id))
    for group in [g["change_group_id"] for g in store.change_groups()][:2]:  # the rejection, then the proposal
        store.undo(group, "user")
    grant = store.apply("user", [Op.insert("authorisation", {"mission_id": mission_id, "capability": "items.write",
                                                             "granted_at": "2026-12-13T09:00:00+00:00"})])
    with pytest.raises(UndoRefused):
        store.undo(created, "user")
    assert store.get("mission", mission_id) and len(store.pending_actions(open_only=False)) == 1
    store.undo(grant, "user")
    store.undo(created, "user")
    assert store.count("mission") == 0 and store.pending_actions(open_only=False) == []


def test_decided_proposals_go_with_the_change_log_purge(store, clock):
    mission_id = _mission(store)
    confirmed, rejected, expired = (_propose(store, mission_id, reason=r) for r in ("Un", "Deux", "Trois"))
    store.apply("agent", [], store.claim_pending_action(confirmed))
    store.reject_pending_action(rejected)
    clock.now += tdah_store.CHANGE_LOG_RETENTION - timedelta(minutes=1)
    store.purge_change_log()
    assert len(store.pending_actions(open_only=False)) == 3
    clock.now += timedelta(minutes=2)
    store.purge_change_log()
    assert [p["id"] for p in store.pending_actions(open_only=False)] == [expired]


# ── Mind map of an idea (spec §12.5, #105) ───────────────────────────────────

def _node(store, project_id, actor="agent", **kw):
    values = {"project_id": project_id, "branch": "unknowns", "label": "Faut-il des photos ?", "position": 0, **kw}
    group = store.apply(actor, [Op.insert("idea_node", values)])
    return store.changes(group)[0]["entity_id"]


def test_an_idea_node_is_a_logged_undoable_row(store):
    idea = _project(store, kind="idea", title="Jardinage")
    node_id = _node(store, idea)
    row = store.get("idea_node", node_id)
    assert (row["project_id"], row["branch"], row["parent_id"], row["label"], row["position"]) == (
        idea, "unknowns", None, "Faut-il des photos ?", 0)
    assert row["created_at"] and row["updated_at"]
    [group] = store.change_groups(limit=1)
    store.undo(group["change_group_id"], "user")
    assert store.get("idea_node", node_id) is None


@pytest.mark.parametrize("values", [{"branch": "other"}, {"label": ""}, {"label": "   "}, {"label": "x" * 121}])
def test_the_schema_refuses_a_node_outside_the_rules(store, values):
    idea = _project(store, kind="idea", title="Jardinage")
    with pytest.raises(sqlite3.IntegrityError):
        _node(store, idea, **values)


def test_a_node_points_to_a_real_project_and_parent(store):
    idea = _project(store, kind="idea", title="Jardinage")
    with pytest.raises(sqlite3.IntegrityError):
        _node(store, "nope")
    with pytest.raises(sqlite3.IntegrityError):
        _node(store, idea, parent_id="nope")


def test_undoing_a_node_with_a_child_added_since_is_refused(store):
    idea = _project(store, kind="idea", title="Jardinage")
    parent = _node(store, idea)
    added = store.change_groups(limit=1)[0]["change_group_id"]
    _node(store, idea, parent_id=parent)
    with pytest.raises(UndoRefused):
        store.undo(added, "user")
    assert store.get("idea_node", parent)


def test_the_schema_holds_at_most_thirty_nodes_per_idea_even_on_undo(store):
    idea, other = _project(store, kind="idea", title="Jardinage"), _project(store, kind="idea", title="Vélo")
    nodes = [_node(store, idea, position=i) for i in range(30)]
    _node(store, other)
    with pytest.raises(sqlite3.IntegrityError):
        _node(store, idea, position=30)
    removed = store.apply("user", [Op.delete("idea_node", nodes[0])])
    _node(store, idea, position=30)
    with pytest.raises(UndoRefused):
        store.undo(removed, "user")
    assert store.count("idea_node") == 31


def test_opening_a_file_made_before_maps_adds_the_table_and_keeps_its_projects(tmp_path):
    path = str(tmp_path / "tdah.db")
    project_id = _project(TdahStore(path), kind="idea", title="Jardinage")
    with sqlite3.connect(path) as old:
        old.execute("DROP TABLE idea_node")
    reopened = TdahStore(path)
    assert reopened.get("project", project_id)["title"] == "Jardinage"
    assert reopened.get("idea_node", _node(reopened, project_id))["project_id"] == project_id
