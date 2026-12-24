import pytest
from family_app import app
from fastapi.testclient import TestClient
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent


@pytest.fixture(autouse=True)
def _family_file_in_tmp(tmp_path, monkeypatch):
    monkeypatch.setenv("GASTON_DB_PATH", str(tmp_path / "gaston-default.db"))


@pytest.fixture
def parent_client():
    app.dependency_overrides[require_parent] = lambda: ParentPrincipal("test-parent")
    try:
        yield TestClient(app)
    finally:
        app.dependency_overrides.clear()
