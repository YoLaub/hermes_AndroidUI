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
