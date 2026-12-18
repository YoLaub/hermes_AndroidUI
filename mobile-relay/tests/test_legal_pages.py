"""Public privacy and terms pages, required by Enable Banking for the production application (SPEC-bank-sync)."""
import json

import database
import pytest
import server
from fastapi.testclient import TestClient


@pytest.fixture
def client(tmp_path, monkeypatch):
    monkeypatch.setattr(database, "DB_PATH", str(tmp_path / "relay.db"))
    monkeypatch.setenv("BUDGET_DB_PATH", str(tmp_path / "budget.db"))
    monkeypatch.setenv("HERMES_PROFILE_TOKENS", json.dumps({"mario": "mario-test"}))
    with TestClient(server.app) as client:
        yield client


@pytest.mark.parametrize("path, words", [
    ("/privacy", ["Politique de confidentialité", "lecture seule", "chiffrée", "aucun tiers", "Délier"]),
    ("/terms", ["Conditions", "usage personnel", "lecture seule", "Délier"]),
])
def test_the_pages_are_public_french_html(client, path, words):
    page = client.get(path)
    assert page.status_code == 200
    assert page.headers["content-type"].startswith("text/html")
    assert '<html lang="fr">' in page.text
    for word in words:
        assert word in page.text
