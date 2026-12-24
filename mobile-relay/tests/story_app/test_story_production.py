"""What the deployed relay needs: the agent's key from the protected folder, and a daily copy of the stories."""
import os
import sqlite3
import stat
from datetime import datetime, timedelta, timezone

import pytest
from story import relay
from story.gateway import DEFAULT_URL, AgentUnreachable, HermesGateway
from story.store import StoryStore

REPLY = (None, {"status": "completed", "output": [{"type": "message", "content": [{"type": "output_text", "text": "Oui."}]}]})


def test_the_key_is_read_from_the_secrets_folder_at_each_call(tmp_path):
    sent = []
    gateway = HermesGateway.from_environment({"STORY_SECRETS_DIR": str(tmp_path)})
    gateway._post = lambda url, headers, body, timeout: sent.append((url, headers["Authorization"])) or REPLY
    with pytest.raises(AgentUnreachable):
        gateway({})
    (tmp_path / "story_hermes.key").write_text("k1\n")
    assert gateway({}) == "Oui."
    (tmp_path / "story_hermes.key").write_text("k2\n")
    gateway({})
    assert sent == [(DEFAULT_URL + "/v1/responses", "Bearer k1"), (DEFAULT_URL + "/v1/responses", "Bearer k2")]


def test_a_key_of_the_environment_comes_first(tmp_path):
    (tmp_path / "story_hermes.key").write_text("file")
    gateway = HermesGateway.from_environment({"STORY_SECRETS_DIR": str(tmp_path), "STORY_HERMES_API_KEY": "env", "STORY_HERMES_API_URL": "http://a/"})
    gateway._post = lambda url, headers, body, timeout: REPLY if (url, headers["Authorization"]) == ("http://a/v1/responses", "Bearer env") else (None, {})
    assert gateway({}) == "Oui."


def test_one_copy_a_day_is_kept_for_a_week(tmp_path):
    now = [datetime(2026, 12, 24, 8, tzinfo=timezone.utc)]
    store = StoryStore(str(tmp_path / "stories.db"), clock=lambda: now[0])
    folder = tmp_path / "story-backups"
    (tmp_path / "story-backups").mkdir()
    (folder / "other.txt").write_text("not ours")
    for _ in range(9):
        store.insert("idea_drop", {"raw_text": "une idée", "source": "text"})
        assert store.backup(str(folder)) is True
        assert store.backup(str(folder)) is False
        now[0] += timedelta(days=1)
    copies = sorted(p.name for p in folder.glob("stories-*"))
    assert (len(copies), copies[0], copies[-1]) == (7, "stories-2026-12-26.db", "stories-2027-01-01.db")
    assert (folder / "other.txt").exists()
    last = folder / copies[-1]
    assert stat.S_IMODE(os.stat(last).st_mode) == 0o600
    with sqlite3.connect(last) as conn:
        assert conn.execute("SELECT count(*) FROM idea_drop").fetchone() == (9,)


def test_the_hourly_purge_makes_the_copy_beside_the_stories(tmp_path, monkeypatch):
    monkeypatch.setenv("STORY_DB_PATH", str(tmp_path / "stories.db"))
    relay.purge()
    assert len(list((tmp_path / "story-backups").glob("stories-*.db"))) == 1


def test_the_agent_keeps_no_copy_of_the_exchange():
    """`store: false` still leaves a conversation in the profile: a story deleted in the app must not live on there."""
    erased = []
    gateway = HermesGateway("http://a/p/ecrivain", "k", post=lambda *_: ("214d/a b", REPLY[1]),
                            erase=lambda url, headers, timeout: erased.append((url, headers["Authorization"])))
    assert gateway({}) == "Oui."
    assert erased == [("http://a/p/ecrivain/api/sessions/214d%2Fa%20b", "Bearer k")]


def test_a_failed_run_is_erased_too_and_a_failed_erasure_loses_no_answer(caplog):
    erased = []
    with pytest.raises(AgentUnreachable):
        HermesGateway("http://a", "k", post=lambda *_: ("s1", {"status": "failed"}), erase=lambda url, *_: erased.append(url))({})
    assert erased == ["http://a/api/sessions/s1"]

    def refused(*_):
        raise OSError("no route to http://a")
    assert HermesGateway("http://a", "k", post=lambda *_: ("s1", REPLY[1]), erase=refused)({}) == "Oui."
    assert "story_conversation_left" in caplog.text and "http://a" not in caplog.text
