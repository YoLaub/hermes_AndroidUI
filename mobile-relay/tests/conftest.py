import pytest


@pytest.fixture(autouse=True)
def _budget_file_in_tmp(tmp_path, monkeypatch):
    """The relay purges the budget file at startup: keep every test off the production path /data/budget.db."""
    monkeypatch.setenv("BUDGET_DB_PATH", str(tmp_path / "budget-default.db"))
