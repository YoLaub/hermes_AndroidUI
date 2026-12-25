from datetime import UTC, datetime, timedelta, timezone
from pathlib import Path

import pytest
from gaston.domain.inventory import StockObservation
from gaston.services.inventory import SQLiteInventoryStore


def confirmed_observation(*, quantity_text: str = "1 bouteille", canonical_name: str = "Lait") -> StockObservation:
    return StockObservation(
        canonical_name=canonical_name,
        location="frigo",
        status="confirmed",
        quantity_text=quantity_text,
        confidence=1.0,
        source="parent_report",
        note="à surveiller",
    )


def test_store_persists_all_family_observations_and_keeps_who_recorded_each(tmp_path: Path) -> None:
    database_path = tmp_path / "family.db"
    observed_at = datetime(2026, 8, 28, 10, 30, tzinfo=UTC)
    SQLiteInventoryStore(database_path).record(
        confirmed_observation(), owner_parent_id="parent-a", observed_at=observed_at
    )
    SQLiteInventoryStore(database_path).record(
        confirmed_observation(canonical_name="pain", quantity_text="1 baguette"),
        owner_parent_id="parent-b",
        observed_at=observed_at,
    )

    restarted_store = SQLiteInventoryStore(database_path)

    observations = restarted_store.list_active()
    assert {(o.canonical_name, o.owner_parent_id) for o in observations} == {
        ("lait", "parent-a"),
        ("pain", "parent-b"),
    }
    milk = next(o for o in observations if o.canonical_name == "lait")
    assert milk.quantity_text == "1 bouteille"
    assert milk.observed_at == observed_at


def test_store_supports_memory_database_across_its_connections() -> None:
    store = SQLiteInventoryStore(":memory:")
    store._initialize()
    with store._connect() as connection:
        assert connection.execute(
            "SELECT name FROM sqlite_master WHERE name = 'inventory_observations'"
        ).fetchone() is not None

    observed_at = datetime(2026, 8, 28, 10, 30, tzinfo=UTC)

    recorded = store.record(
        confirmed_observation(), owner_parent_id="parent-a", observed_at=observed_at
    )

    assert store.list_active() == [recorded]


def test_record_batch_preserves_parent_reported_low_availability(tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "family.db")
    low = StockObservation(
        canonical_name="beurre",
        location="frigo",
        status="low",
        confidence=1.0,
        source="parent_report",
    )

    recorded = store.record_batch(
        [confirmed_observation(), low],
        owner_parent_id="parent-a",
        observed_at=datetime(2026, 8, 28, 10, 30, tzinfo=UTC),
    )

    assert [item.availability for item in recorded] == ["confirmed", "low"]


def test_record_upserts_an_observation_by_parent_item_and_location(tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "family.db")
    first = store.record(
        confirmed_observation(quantity_text="1 bouteille"),
        owner_parent_id="parent-a",
        observed_at=datetime(2026, 8, 28, 10, 30, tzinfo=UTC),
    )

    updated = store.record(
        confirmed_observation(quantity_text="2 bouteilles"),
        owner_parent_id="parent-a",
        observed_at=datetime(2026, 8, 28, 11, 30, tzinfo=UTC),
    )

    assert updated.item_id == first.item_id
    assert store.list_active() == [updated]
    assert updated.quantity_text == "2 bouteilles"
    assert updated.observed_at == datetime(2026, 8, 28, 11, 30, tzinfo=UTC)


def test_store_rejects_receipt_import_as_a_confirmed_observation(tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "family.db")
    receipt_import = StockObservation(
        canonical_name="lait",
        location="frigo",
        status="confirmed",
        confidence=0.9,
        source="receipt_import",
    )

    with pytest.raises(ValueError, match="estimated inventory"):
        store.record(
            receipt_import,
            owner_parent_id="parent-a",
            observed_at=datetime(2026, 8, 28, 10, 30, tzinfo=UTC),
        )


def test_store_rejects_non_confirmed_observations(tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "family.db")
    estimated_observation = StockObservation(
        canonical_name="lait",
        location="frigo",
        status="estimated",
        confidence=0.9,
        source="parent_report",
    )

    with pytest.raises(ValueError, match="parent reports cannot"):
        store.record(
            estimated_observation,
            owner_parent_id="parent-a",
            observed_at=datetime(2026, 8, 28, 10, 30, tzinfo=UTC),
        )


def test_store_rejects_naive_observed_at(tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "family.db")

    with pytest.raises(ValueError, match="timezone-aware"):
        store.record(
            confirmed_observation(),
            owner_parent_id="parent-a",
            observed_at=datetime(2026, 8, 28, 10, 30),
        )


def test_store_converts_offset_observed_at_to_utc_and_restores_it(tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "family.db")
    observed_at = datetime(2026, 8, 28, 12, 30, tzinfo=timezone(timedelta(hours=2)))

    recorded = store.record(
        confirmed_observation(), owner_parent_id="parent-a", observed_at=observed_at
    )

    expected_observed_at = datetime(2026, 8, 28, 10, 30, tzinfo=UTC)
    assert recorded.observed_at == expected_observed_at
    assert store.list_active()[0].observed_at == expected_observed_at


def test_store_raises_explicit_error_when_a_recorded_row_is_missing() -> None:
    with pytest.raises(RuntimeError, match="could not be retrieved"):
        SQLiteInventoryStore._observation_from_row(None)
