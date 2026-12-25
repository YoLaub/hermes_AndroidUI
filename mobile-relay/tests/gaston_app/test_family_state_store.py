from pathlib import Path

from gaston.services.family_state import KNOWN_FAMILY_DOMAINS, SQLiteFamilyStateStore


def test_an_unbumped_domain_starts_at_revision_zero(tmp_path: Path) -> None:
    store = SQLiteFamilyStateStore(tmp_path / "family.db")

    snapshot = store.snapshot()

    assert set(snapshot.domains) == set(KNOWN_FAMILY_DOMAINS)
    for domain in KNOWN_FAMILY_DOMAINS:
        assert snapshot.domains[domain].revision == 0
        assert snapshot.domains[domain].updated_at is None
    assert snapshot.revision == 0


def test_bumping_a_domain_increments_only_that_domain(tmp_path: Path) -> None:
    store = SQLiteFamilyStateStore(tmp_path / "family.db")

    store.bump("recipe_book")
    snapshot = store.snapshot()

    assert snapshot.domains["recipe_book"].revision == 1
    assert snapshot.domains["recipe_book"].updated_at is not None
    assert snapshot.domains["inventory"].revision == 0


def test_bumping_twice_increments_again_and_advances_the_timestamp(tmp_path: Path) -> None:
    store = SQLiteFamilyStateStore(tmp_path / "family.db")

    first = store.bump("proposals")
    second = store.bump("proposals")

    assert second.revision == first.revision + 1
    assert second.updated_at >= first.updated_at


def test_the_global_revision_is_the_highest_domain_revision(tmp_path: Path) -> None:
    store = SQLiteFamilyStateStore(tmp_path / "family.db")

    store.bump("recipe_book")
    store.bump("recipe_book")
    store.bump("inventory")

    snapshot = store.snapshot()

    assert snapshot.domains["recipe_book"].revision == 2
    assert snapshot.domains["inventory"].revision == 1
    assert snapshot.revision == 2


def test_state_survives_recreation(tmp_path: Path) -> None:
    database_path = tmp_path / "family.db"
    SQLiteFamilyStateStore(database_path).bump("shopping_list")

    reopened = SQLiteFamilyStateStore(database_path)

    assert reopened.snapshot().domains["shopping_list"].revision == 1
