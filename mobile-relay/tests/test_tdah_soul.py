"""The `tdah` profile's rules (hermes-profiles/tdah/SOUL.md) name only tools the relay really offers, and name the
ones a mission needs, so the agent is never taught a tool that does not exist or left without one it must use."""
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from tdah_tools import TOOLS  # noqa: E402

SOUL = (Path(__file__).resolve().parents[2] / "hermes-profiles" / "tdah" / "SOUL.md").read_text(encoding="utf-8")
OFFERED = {tool["name"] for tool in TOOLS}


def test_every_tool_the_profile_names_is_offered_by_the_relay():
    named = set(re.findall(r"\btdah_[a-z_]+\b", SOUL))
    assert named - OFFERED == set()


def test_the_profile_teaches_the_mission_tools():
    for name in ("tdah_upsert_project", "tdah_list_projects", "tdah_create_mission", "tdah_report_mission_status",
                 "tdah_get_mission", "tdah_write_mission_document", "tdah_propose_action"):
        assert name in SOUL, name


def test_the_profile_tells_the_agent_to_give_the_mission_id():
    assert "mission_id" in SOUL


def _paragraph_with(text: str) -> str:
    return next(block for block in SOUL.split("\n- ") if text in block)


def test_the_mission_id_rule_names_the_tools_that_take_it():
    rule = _paragraph_with("mission_id")
    assert "tdah_create_item" in rule and "tdah_update_item" in rule
    assert "tdah_add_capture_with_items" in rule  # never used for a mission's items: it skips the check


def test_a_proposal_answer_is_named_so_it_is_not_taken_for_a_failure():
    assert "TDAH_VALIDATION_REQUIRED" in _paragraph_with("tdah_propose_action")


def test_the_profile_teaches_the_calendar_tool_and_its_honest_outcome():
    rule = _paragraph_with("tdah_propose_calendar_event")
    assert "TDAH_VALIDATION_REQUIRED" in rule and "tdah_get_mission" in rule
    assert "« écrire dans ton calendrier »" in rule  # the authorisation it needs, in plain words


def test_the_profile_no_longer_says_the_calendar_has_no_tool():
    assert "have no tool yet" not in SOUL


def test_a_proposal_is_taught_to_need_the_access_it_would_use():
    rule = _paragraph_with("tdah_propose_action")
    assert "authorisation" in rule and "TDAH_NOT_AUTHORISED" in rule  # a proposal lifts a limit, never a missing access


def test_reporting_done_asks_the_person_to_check_the_result():
    rule = _paragraph_with("Report `done`")
    assert "« J’ai vérifié »" in rule  # the person's own check, named as the app shows it


def test_the_reminder_rule_names_the_tools_that_set_and_clear_it():
    rule = _paragraph_with("rappelle-moi")
    assert "tdah_create_item" in rule and "tdah_update_item" in rule
    assert "« rappelle-moi" in rule  # the person's own words that call for it


def test_the_reminder_rule_never_invents_a_time_nor_promises_an_unstored_reminder():
    rule = " ".join(_paragraph_with("rappelle-moi").split()).lower()
    assert "never a time he did not give" in rule
    assert "the phone sends the reminder, not you" in rule
    assert "never promise a reminder you did not store" in rule


def test_the_profile_does_not_say_it_cannot_remind():
    tools_section = SOUL.split("## Your tools")[1].split("\n## ")[0]
    assert "no scheduler" not in SOUL  # « rappelle-moi » must not be answered « I have no scheduler »
    assert "remind_at" in tools_section


def test_the_reminder_rule_names_the_drop_tool_too():
    assert "tdah_add_capture_with_items" in _paragraph_with("rappelle-moi")


def test_the_duration_rule_names_the_tools_and_never_guesses():
    rule = " ".join(_paragraph_with("duration_min").split()).lower()
    assert "tdah_create_item" in rule and "tdah_update_item" in rule and "tdah_add_capture_with_items" in rule
    assert "« un message suffit »" in rule  # plain, so it may be set
    assert "he said" in rule and "never a guess" in rule


def test_the_next_action_is_stored_with_up_to_three_alternatives_each_with_a_true_reason():
    rule = " ".join(_paragraph_with("alternatives").split()).lower()
    assert "tdah_set_next_action" in rule and "up to 3" in rule
    assert "same rules" in rule and "true reason in french" in rule
    assert "a task or a deadline" in rule and "never an idea" in rule and "not a deadline" not in rule
    assert "triage" in rule  # a triage takes none


def test_the_map_rule_names_its_tools_and_when_to_use_them():
    rule = " ".join(_paragraph_with("tdah_add_idea_node").split())
    for name in ("tdah_get_idea_map", "tdah_add_idea_node", "tdah_rename_idea_node", "tdah_remove_idea_node"):
        assert name in rule, name
    assert "explores an idea" in rule and "asks for its map" in rule


def test_the_map_rule_keeps_his_words_and_commits_to_nothing():
    rule = " ".join(_paragraph_with("tdah_add_idea_node").split()).lower()
    assert "his own words" in rule and "one node per thought" in rule and "right branch" in rule
    assert "commits to nothing" in rule and "never create an item, a project or a step from it" in rule


def test_the_map_rule_states_its_limits_and_says_so_plainly_when_full():
    rule = " ".join(_paragraph_with("tdah_add_idea_node").split())
    assert "3 levels" in rule and "30 nodes" in rule
    assert "too_deep" in rule and "map_full" in rule and "say so plainly" in rule


def test_the_three_project_kinds_stay_listed_together():
    kinds = _paragraph_with("A project is one of three kinds")
    assert "`idea`" in kinds and "`real_world`" in kinds and "`digital`" in kinds


def test_the_number_of_open_tasks_never_calls_for_a_triage():
    assert "Over 7 open tasks" not in SOUL
    rule = " ".join(_paragraph_with("How to choose").split())
    assert "however many" in rule and "only when he asks" in rule


def test_a_drop_or_a_request_for_the_next_action_brings_no_question():
    rule = " ".join(_paragraph_with("Do not end").split())
    assert "« Choisis ma prochaine action. »" in rule and "a drop" in rule and "question" in rule


def test_every_task_goes_into_a_project_the_agent_picks_itself():
    rule = " ".join(_paragraph_with("project_title").split())
    assert "tdah_list_projects" in rule and "tdah_add_capture_with_items" in rule and "tdah_put_in_project" in rule
    assert "Do not ask him which project" in rule


def test_each_line_of_a_list_is_its_own_item():
    assert "one item per line" in " ".join(SOUL.split())


def test_the_repeat_rule_names_its_fields_and_waits_for_the_day():
    rule = " ".join(_paragraph_with("repeat_every").split())
    assert "repeat_fixed" in rule and "chaque semaine" in rule
    assert "never add a repetition he did not" in rule
    assert "before its `due_at`" in " ".join(_paragraph_with("How to choose").split())


def test_a_task_noted_for_someone_else_is_delegated_never_his_next_action():
    rule = " ".join(_paragraph_with("delegated_to").split())
    assert "never his next action" in rule
