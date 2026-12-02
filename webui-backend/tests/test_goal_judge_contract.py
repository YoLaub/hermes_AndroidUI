"""The WebUI goal bridge must keep working with the installed Hermes judge.

hermes_cli.goals.judge_goal returns (verdict, reason, parse_failed) since the
parse-failure auto-pause landed; older releases returned (verdict, reason).
Unpacking two values from three raised inside the turn hook, the error was
swallowed, and no goal_continue event ever reached the client.
"""
import json

import pytest

import api.goals as goals


class _FakeState:
    def __init__(self, goal, status="active", turns_used=0, max_turns=20):
        self.goal = goal
        self.status = status
        self.turns_used = turns_used
        self.max_turns = max_turns
        self.last_turn_at = None
        self.last_verdict = None
        self.last_reason = None
        self.paused_reason = None

    def to_json(self):
        return json.dumps(self.__dict__)

    @classmethod
    def from_json(cls, raw):
        data = json.loads(raw)
        state = cls(data["goal"])
        state.__dict__.update(data)
        return state


class _FakeDB:
    def __init__(self):
        self.meta = {}

    def get_meta(self, key):
        return self.meta.get(key)

    def set_meta(self, key, value):
        self.meta[key] = value


@pytest.fixture
def bridge(monkeypatch, tmp_path):
    db = _FakeDB()
    db.set_meta("goal:sid1", _FakeState("list every town").to_json())
    monkeypatch.setattr(goals, "GoalState", _FakeState)
    monkeypatch.setattr(goals, "GoalManager", object)  # not the native manager: the profile adapter is used
    monkeypatch.setattr(goals, "_NativeGoalManager", object)
    monkeypatch.setattr(goals, "CONTINUATION_PROMPT_TEMPLATE", "[Continuing toward your standing goal] {goal}")
    monkeypatch.setattr(goals, "_profile_db", lambda _home: db)
    return db


def _manager(tmp_path):
    return goals._ProfileGoalManager("sid1", profile_home=tmp_path)


@pytest.mark.parametrize("judge_result", [
    ("continue", "12 towns left", False),  # current Hermes
    ("continue", "12 towns left"),         # older Hermes
])
def test_a_continue_verdict_asks_for_the_next_turn(bridge, tmp_path, monkeypatch, judge_result):
    monkeypatch.setattr(goals, "judge_goal", lambda *_a, **_k: judge_result)
    decision = _manager(tmp_path).evaluate_after_turn("did 3 towns")
    assert decision["should_continue"] is True
    assert decision["continuation_prompt"] == "[Continuing toward your standing goal] list every town"
    assert decision["message"] == "↻ Continuing toward goal (1/20): 12 towns left"
    assert json.loads(bridge.get_meta("goal:sid1"))["turns_used"] == 1


def test_a_done_verdict_from_the_current_judge_ends_the_goal(bridge, tmp_path, monkeypatch):
    monkeypatch.setattr(goals, "judge_goal", lambda *_a, **_k: ("done", "all towns covered", False))
    decision = _manager(tmp_path).evaluate_after_turn("finished")
    assert decision["status"] == "done"
    assert decision["should_continue"] is False
