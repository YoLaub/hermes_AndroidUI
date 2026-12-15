"""REST clients without a cookie jar name the profile in X-Hermes-Profile (fork)."""
import pytest

from api import helpers
from api.helpers import get_profile_cookie


class DummyHandler:
    def __init__(self, headers=None):
        self.headers = headers or {}


@pytest.fixture(autouse=True)
def shared_profiles(monkeypatch):
    monkeypatch.setattr(helpers, "_isolated_profile_mode", lambda: False)


def test_the_header_names_the_profile():
    assert get_profile_cookie(DummyHandler({"X-Hermes-Profile": "john"})) == "john"


def test_the_cookie_still_works_without_the_header():
    assert get_profile_cookie(DummyHandler({"Cookie": "hermes_profile=mario; other=value"})) == "mario"


def test_the_header_wins_over_the_cookie():
    handler = DummyHandler({"X-Hermes-Profile": "john", "Cookie": "hermes_profile=mario"})
    assert get_profile_cookie(handler) == "john"


def test_an_invalid_profile_name_is_refused():
    assert get_profile_cookie(DummyHandler({"X-Hermes-Profile": "../traversal/bad"})) is None


def test_the_header_is_ignored_in_isolated_profile_mode(monkeypatch):
    monkeypatch.setattr(helpers, "_isolated_profile_mode", lambda: True)
    handler = DummyHandler({"X-Hermes-Profile": "john", "Cookie": "hermes_profile=mario"})
    assert get_profile_cookie(handler) == "mario"
