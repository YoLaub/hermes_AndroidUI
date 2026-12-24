"""The relay purges the budget change log past 90 days (SPEC-budget-hermes §4) with its other records:
at startup and on every purge tick."""
import json
import time

import budget_tools
import database
import pytest
import server
import sqlcipher3 as sqlite3
from budget_store import Op
from fastapi.testclient import TestClient

# sqlcipher3 like the relay, never the standard sqlite3: with two SQLite libraries on one file in one process, closing
# one drops the other's file locks, and the purge running meanwhile corrupts the file (sqlite.org/howtocorrupt.html).


@pytest.fixture
def env(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("BUDGET_DB_PATH", str(tmp_path / "budget.db"))
    monkeypatch.setenv("MOBILE_RELAY_ADMIN_TOKEN", "admin-test")
    monkeypatch.setenv("HERMES_PROFILE_TOKENS", json.dumps({"mario": "mario-test"}))
    monkeypatch.setenv("MOBILE_RELAY_PURGE_INTERVAL_SECONDS", "0.1")
    return tmp_path / "budget.db"


def write_group(path, days_old):
    store = budget_tools.tools_for("hermes").store
    group = store.apply("hermes", [Op.insert("category", {"name": f"c{days_old}", "color": "#0E6B68"})])
    with sqlite3.connect(path) as conn:
        conn.execute("UPDATE change_log SET created_at = datetime('now', ?) WHERE change_group_id = ?",
                     (f"-{days_old} days", group))
    return group


def log_size(path):
    with sqlite3.connect(path) as conn:
        return conn.execute("SELECT count(*) FROM change_log").fetchone()[0]


def test_startup_and_the_purge_task_drop_budget_history_past_90_days(env):
    write_group(env, 200)
    write_group(env, 10)  # recent: kept
    with TestClient(server.app):
        assert log_size(env) == 1, "startup must purge"
        write_group(env, 120)
        deadline = time.time() + 3
        while time.time() < deadline and log_size(env) > 1:
            time.sleep(0.05)
        assert log_size(env) == 1, "the periodic task must purge too"


def test_the_relay_still_starts_when_the_budget_file_cannot_be_opened(env, monkeypatch, tmp_path, caplog):
    import logging
    blocker = tmp_path / "not-a-dir"
    blocker.write_text("x")
    monkeypatch.setenv("BUDGET_DB_PATH", str(blocker / "budget.db"))
    with caplog.at_level(logging.INFO, logger="mobile-relay"):
        with TestClient(server.app) as client:
            assert client.get("/health").status_code == 200
    assert any("event=budget_purge_failed" in r.getMessage() for r in caplog.records)
