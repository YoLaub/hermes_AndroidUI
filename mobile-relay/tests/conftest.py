import os

import pytest

# database.py reads this at import: the first test file collected decides, so it is set before any of them. Same file
# as the older tests, which share it: never run two pytest processes at once.
os.environ.setdefault("MOBILE_RELAY_DB_PATH", "/tmp/test_mobile_relay.db")


@pytest.fixture(autouse=True)
def _budget_file_in_tmp(tmp_path, monkeypatch):
    """The relay purges the budget file at startup: keep every test off the production path /data/budget.db."""
    monkeypatch.setenv("BUDGET_DB_PATH", str(tmp_path / "budget-default.db"))


@pytest.fixture(autouse=True)
def _tdah_file_in_tmp(tmp_path, monkeypatch):
    """The relay purges the tdah file at startup: keep every test off the production path /data/tdah.db."""
    monkeypatch.setenv("TDAH_DB_PATH", str(tmp_path / "tdah-default.db"))


@pytest.fixture(autouse=True)
def _gaston_file_in_tmp(tmp_path, monkeypatch):
    """The relay's weekly plan worker opens the family file: keep every test off /data/gaston.db."""
    monkeypatch.setenv("GASTON_DB_PATH", str(tmp_path / "gaston-default.db"))


@pytest.fixture(autouse=True)
def _story_file_in_tmp(tmp_path, monkeypatch):
    """The relay purges the stories file at startup: keep every test off the production path /data/stories.db."""
    monkeypatch.setenv("STORY_DB_PATH", str(tmp_path / "stories-default.db"))
