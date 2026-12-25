import sqlite3
from pathlib import Path

import pytest
from gaston.domain.intents import Proposal
from gaston.migrate import MigrationRefused, migrate
from gaston.services.parent_tokens import SQLiteParentTokenStore
from gaston.services.proposals import SQLiteProposalStore


@pytest.fixture
def old(tmp_path: Path) -> Path:
    """The old service's file: its own tables only, without those this version adds."""
    path = tmp_path / "gaston-family.db"
    store = SQLiteProposalStore(path)
    store.save(Proposal(proposal_id="p-1", status="pending_confirmation", effect="e", durable_change_applied=False,
                        details={}, owner_parent_id="google-sub-1"))
    store.confirm_by("p-1", confirmed_by="google-sub-2")
    with sqlite3.connect(path) as connection:
        connection.execute("DROP TABLE gestures")
    return path


def test_the_copy_holds_every_row_and_names_the_parents(old, tmp_path):
    target = tmp_path / "gaston.db"

    report = migrate(old, target)

    assert report.rows["proposals"] == report.rows["confirmations"] == 1
    assert report.parent_ids == ["google-sub-1", "google-sub-2"]
    assert [by for _p, by in SQLiteProposalStore(target).list_confirmations()] == ["google-sub-2"]


def test_the_copy_is_usable_at_once_by_a_running_relay(old, tmp_path):
    """The relay has already created the empty file, and does not open its stores again."""
    target = tmp_path / "gaston.db"
    tokens = SQLiteParentTokenStore(target)

    migrate(old, target)

    assert tokens.verify(tokens.issue("google-sub-1")) == "google-sub-1"


def test_it_refuses_to_overwrite_family_data_or_to_copy_nothing(old, tmp_path):
    target = tmp_path / "gaston.db"
    migrate(old, target)
    before = target.read_bytes()

    with pytest.raises(MigrationRefused):
        migrate(old, target)
    assert target.read_bytes() == before
    with pytest.raises(MigrationRefused):
        migrate(tmp_path / "missing.db", tmp_path / "other.db")
    assert not (tmp_path / "other.db").exists()
