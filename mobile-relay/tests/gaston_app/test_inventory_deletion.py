from datetime import UTC, datetime
from pathlib import Path

from gaston.api import proposals as proposals_api
from gaston.domain.inventory import StockObservation
from gaston.services.inventory import SQLiteInventoryStore


def _record(store: SQLiteInventoryStore, *, actor_parent_id: str, label: str = "lait") -> str:
    return store.record(
        StockObservation(
            canonical_name=label,
            location="frigo",
            status="confirmed",
            confidence=1.0,
            source="parent_report",
        ),
        owner_parent_id=actor_parent_id,
        observed_at=datetime(2026, 9, 1, 8, 0, tzinfo=UTC),
    ).item_id


def test_parent_can_delete_own_inventory_observation_and_read_no_longer_returns_it(monkeypatch, parent_client, tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "inventory.db")
    item_id = _record(store, actor_parent_id="test-parent")
    monkeypatch.setattr(proposals_api, "inventory_store", store)

    before = parent_client.get("/api/gaston/inventory")
    deleted = parent_client.delete(f"/api/gaston/inventory/{item_id}")
    after = parent_client.get("/api/gaston/inventory")

    assert before.status_code == 200
    assert before.json()["items"] == [{
        "item_id": item_id,
        "label": "lait",
        "location": "frigo",
        "status": "confirmed",
        "quantity_text": None,
        "observed_at": "2026-09-01T08:00:00+00:00",
        "source": "parent_report",
    }]
    assert deleted.status_code == 200
    assert after.status_code == 200
    assert after.json() == {"items": []}
    assert store.list_active() == []


def test_either_parent_can_delete_a_shared_inventory_observation(monkeypatch, parent_client, tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "inventory.db")
    item_id = _record(store, actor_parent_id="other-parent")
    monkeypatch.setattr(proposals_api, "inventory_store", store)

    response = parent_client.delete(f"/api/gaston/inventory/{item_id}")

    assert response.status_code == 200
    assert store.list_active() == []


def test_deleting_unknown_inventory_observation_is_not_found(monkeypatch, parent_client, tmp_path: Path) -> None:
    store = SQLiteInventoryStore(tmp_path / "inventory.db")
    monkeypatch.setattr(proposals_api, "inventory_store", store)

    response = parent_client.delete("/api/gaston/inventory/missing-item")

    assert response.status_code == 404
    assert response.json() == {"detail": "inventory item not found"}
