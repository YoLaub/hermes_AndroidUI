from pathlib import Path

import pytest
from gaston.domain.intents import Proposal
from gaston.services.proposals import SQLiteProposalStore


def proposal() -> Proposal:
    return Proposal(
        proposal_id="proposal-1",
        status="pending_confirmation",
        effect="Retenir un repas",
        durable_change_applied=False,
        details={"recipe": {"name": "Poulet rôti"}},
        owner_parent_id="parent-a",
    )


def test_sqlite_store_survives_recreation_and_keeps_parent_isolation(tmp_path: Path) -> None:
    database_path = tmp_path / "family.db"
    SQLiteProposalStore(database_path).save(proposal())

    restarted_store = SQLiteProposalStore(database_path)

    restored = restarted_store.get_for_parent("proposal-1", parent_id="parent-a")
    assert restored is not None
    assert restored.details["recipe"] == {"name": "Poulet rôti"}
    assert restarted_store.get_for_parent("proposal-1", parent_id="parent-b") is None


def test_sqlite_store_confirms_a_proposal_only_once(tmp_path: Path) -> None:
    store = SQLiteProposalStore(tmp_path / "family.db")
    store.save(proposal())

    assert store.confirm("proposal-1", parent_id="parent-a") is not None
    with pytest.raises(ValueError, match="already been confirmed"):
        store.confirm("proposal-1", parent_id="parent-a")


def test_rejecting_a_proposal_removes_it_from_the_pending_queue(tmp_path: Path) -> None:
    store = SQLiteProposalStore(tmp_path / "family.db")
    store.save(proposal())

    rejected = store.reject_by("proposal-1", rejected_by="parent-b")

    assert rejected is not None
    assert store.list_pending() == []


def test_a_rejected_proposal_cannot_be_rejected_twice(tmp_path: Path) -> None:
    store = SQLiteProposalStore(tmp_path / "family.db")
    store.save(proposal())
    store.reject_by("proposal-1", rejected_by="parent-a")

    with pytest.raises(ValueError, match="already been rejected"):
        store.reject_by("proposal-1", rejected_by="parent-a")


def test_a_confirmed_proposal_cannot_be_rejected(tmp_path: Path) -> None:
    store = SQLiteProposalStore(tmp_path / "family.db")
    store.save(proposal())
    store.confirm("proposal-1", parent_id="parent-a")

    with pytest.raises(ValueError, match="already been confirmed"):
        store.reject_by("proposal-1", rejected_by="parent-b")


def test_a_rejected_proposal_cannot_be_confirmed(tmp_path: Path) -> None:
    store = SQLiteProposalStore(tmp_path / "family.db")
    store.save(proposal())
    store.reject_by("proposal-1", rejected_by="parent-b")

    with pytest.raises(ValueError, match="already been rejected"):
        store.confirm("proposal-1", parent_id="parent-a")


def test_rejecting_a_missing_proposal_returns_none(tmp_path: Path) -> None:
    store = SQLiteProposalStore(tmp_path / "family.db")
    assert store.reject_by("missing", rejected_by="parent-a") is None
