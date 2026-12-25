from datetime import UTC, datetime
from pathlib import Path

import pytest
from gaston.api import proposals as proposals_api
from gaston.domain.inventory import StockObservation
from gaston.services.inventory import SQLiteInventoryStore


@pytest.fixture
def store(monkeypatch, tmp_path: Path) -> SQLiteInventoryStore:
    inventory_store = SQLiteInventoryStore(tmp_path / "inventory.db")
    monkeypatch.setattr(proposals_api, "inventory_store", inventory_store)
    return inventory_store


def _record(store: SQLiteInventoryStore, *, actor_parent_id: str, label: str = "lait", location: str = "frigo") -> str:
    return store.record(
        StockObservation(
            canonical_name=label,
            location=location,
            status="confirmed",
            confidence=1.0,
            source="parent_report",
        ),
        owner_parent_id=actor_parent_id,
        observed_at=datetime(2026, 9, 1, 8, 0, tzinfo=UTC),
    ).item_id


class TestCreate:
    def test_parent_creates_an_inventory_item_and_reads_it_back(self, parent_client, store) -> None:
        created = parent_client.post(
            "/api/gaston/inventory",
            json={"label": "Lait", "location": "frigo", "status": "low", "quantity_text": "1 brique"},
        )

        assert created.status_code == 201
        body = created.json()
        assert body["label"] == "lait"
        assert body["location"] == "frigo"
        assert body["status"] == "low"
        assert body["quantity_text"] == "1 brique"
        assert body["source"] == "parent_report"
        assert parent_client.get("/api/gaston/inventory").json()["items"] == [{k: v for k, v in body.items() if k != "change_id"}]

    def test_created_item_enters_the_shared_family_stock(self, parent_client, store) -> None:
        item_id = parent_client.post(
            "/api/gaston/inventory", json={"label": "riz", "location": "cellier", "status": "confirmed"}
        ).json()["item_id"]

        assert [item.item_id for item in store.list_active()] == [item_id]

    def test_parent_cannot_create_an_estimated_observation(self, parent_client, store) -> None:
        response = parent_client.post(
            "/api/gaston/inventory", json={"label": "riz", "location": "cellier", "status": "estimated"}
        )

        assert response.status_code == 422
        assert store.list_active() == []

    def test_blank_label_is_rejected(self, parent_client, store) -> None:
        response = parent_client.post(
            "/api/gaston/inventory", json={"label": "   ", "location": "frigo", "status": "confirmed"}
        )

        assert response.status_code == 422
        assert store.list_active() == []

    def test_unknown_location_is_rejected(self, parent_client, store) -> None:
        response = parent_client.post(
            "/api/gaston/inventory", json={"label": "riz", "location": "garage", "status": "confirmed"}
        )

        assert response.status_code == 422

    def test_creating_the_same_name_and_location_replaces_the_existing_observation(self, parent_client, store) -> None:
        first = parent_client.post(
            "/api/gaston/inventory", json={"label": "lait", "location": "frigo", "status": "confirmed"}
        )
        second = parent_client.post(
            "/api/gaston/inventory", json={"label": "lait", "location": "frigo", "status": "out"}
        )

        assert first.status_code == 201
        assert second.status_code == 201
        items = parent_client.get("/api/gaston/inventory").json()["items"]
        assert len(items) == 1
        assert items[0]["status"] == "out"


class TestUpdate:
    def test_parent_updates_the_status_and_quantity_of_an_item(self, parent_client, store) -> None:
        item_id = _record(store, actor_parent_id="test-parent")

        updated = parent_client.patch(
            f"/api/gaston/inventory/{item_id}", json={"status": "low", "quantity_text": "2 briques"}
        )

        assert updated.status_code == 200
        assert updated.json()["item_id"] == item_id
        assert updated.json()["status"] == "low"
        assert updated.json()["quantity_text"] == "2 briques"
        assert updated.json()["label"] == "lait"
        assert parent_client.get("/api/gaston/inventory").json()["items"] == [{k: v for k, v in updated.json().items() if k != "change_id"}]

    def test_updating_refreshes_the_observation_timestamp(self, parent_client, store) -> None:
        item_id = _record(store, actor_parent_id="test-parent")

        updated = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={"status": "out"})

        assert updated.status_code == 200
        assert updated.json()["observed_at"] > "2026-09-01T08:00:00+00:00"

    def test_omitted_fields_are_left_untouched(self, parent_client, store) -> None:
        item_id = store.record(
            StockObservation(
                canonical_name="lait",
                location="frigo",
                status="confirmed",
                quantity_text="1 brique",
                confidence=1.0,
                source="parent_report",
            ),
            owner_parent_id="test-parent",
            observed_at=datetime(2026, 9, 1, 8, 0, tzinfo=UTC),
        ).item_id

        updated = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={"status": "use_soon"})

        assert updated.status_code == 200
        assert updated.json()["quantity_text"] == "1 brique"
        assert updated.json()["label"] == "lait"
        assert updated.json()["location"] == "frigo"

    def test_quantity_text_can_be_cleared_explicitly(self, parent_client, store) -> None:
        item_id = store.record(
            StockObservation(
                canonical_name="lait",
                location="frigo",
                status="confirmed",
                quantity_text="1 brique",
                confidence=1.0,
                source="parent_report",
            ),
            owner_parent_id="test-parent",
            observed_at=datetime(2026, 9, 1, 8, 0, tzinfo=UTC),
        ).item_id

        updated = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={"quantity_text": None})

        assert updated.status_code == 200
        assert updated.json()["quantity_text"] is None

    def test_parent_can_rename_and_move_an_item(self, parent_client, store) -> None:
        item_id = _record(store, actor_parent_id="test-parent")

        updated = parent_client.patch(
            f"/api/gaston/inventory/{item_id}", json={"label": "Lait entier", "location": "cellier"}
        )

        assert updated.status_code == 200
        assert updated.json()["label"] == "lait entier"
        assert updated.json()["location"] == "cellier"

    def test_renaming_onto_an_existing_name_and_location_is_a_conflict(self, parent_client, store) -> None:
        item_id = _record(store, actor_parent_id="test-parent", label="lait")
        _record(store, actor_parent_id="test-parent", label="riz")

        response = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={"label": "riz"})

        assert response.status_code == 409
        assert response.json() == {"detail": "inventory item already exists at this location"}
        assert len(store.list_active()) == 2

    def test_either_parent_can_update_a_shared_item(self, parent_client, store) -> None:
        item_id = _record(store, actor_parent_id="other-parent")

        response = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={"status": "out"})

        assert response.status_code == 200
        assert store.list_active()[0].availability == "out"

    def test_updating_an_unknown_item_is_not_found(self, parent_client, store) -> None:
        response = parent_client.patch("/api/gaston/inventory/missing-item", json={"status": "out"})

        assert response.status_code == 404

    def test_parent_cannot_set_a_status_of_estimated(self, parent_client, store) -> None:
        item_id = _record(store, actor_parent_id="test-parent")

        response = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={"status": "estimated"})

        assert response.status_code == 422

    def test_an_empty_patch_is_rejected(self, parent_client, store) -> None:
        item_id = _record(store, actor_parent_id="test-parent")

        response = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={})

        assert response.status_code == 422

    def test_unknown_fields_are_rejected(self, parent_client, store) -> None:
        item_id = _record(store, actor_parent_id="test-parent")

        response = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={"confidence": 0.1})

        assert response.status_code == 422

    def test_editing_a_receipt_imported_item_makes_it_a_parent_report(self, parent_client, store) -> None:
        item_id = store.record(
            StockObservation(
                canonical_name="lait",
                location="frigo",
                status="estimated",
                confidence=0.6,
                source="receipt_import",
            ),
            owner_parent_id="test-parent",
            observed_at=datetime(2026, 9, 1, 8, 0, tzinfo=UTC),
        ).item_id

        updated = parent_client.patch(f"/api/gaston/inventory/{item_id}", json={"status": "confirmed"})

        assert updated.status_code == 200
        assert updated.json()["source"] == "parent_report"
        assert updated.json()["status"] == "confirmed"


class TestStore:
    def test_update_returns_none_only_for_an_unknown_item_id(self, store) -> None:
        item_id = _record(store, actor_parent_id="other-parent")

        # Any parent can update any shared item; only a missing id yields None.
        assert store.update_item(item_id=item_id, actor_parent_id="test-parent", label="riz") is not None
        assert store.update_item(item_id="missing", actor_parent_id="test-parent", label="riz") is None

    def test_update_keeps_the_item_id_stable(self, store) -> None:
        item_id = _record(store, actor_parent_id="test-parent")

        updated = store.update_item(item_id=item_id, actor_parent_id="test-parent", status="out")

        assert updated is not None
        assert updated.item_id == item_id
        assert updated.availability == "out"
        assert updated.status == "confirmed"
