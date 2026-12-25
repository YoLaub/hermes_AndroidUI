from pathlib import Path
from uuid import uuid4

from family_app import app
from fastapi.testclient import TestClient
from test_menu_application import menu_details


def create_shopping_proposal(client: TestClient) -> str:
    response = client.post(
        "/api/gaston/intents",
        json={"type": "add_shopping_item", "payload": {"label": "lait"}},
    )
    assert response.status_code == 201
    return response.json()["proposal_id"]


def test_proposal_can_be_retrieved_then_confirmed_once(parent_client: TestClient) -> None:
    client = parent_client
    proposal_id = create_shopping_proposal(client)

    pending = client.get(f"/api/gaston/proposals/{proposal_id}")
    assert pending.status_code == 200
    assert pending.json()["status"] == "pending_confirmation"

    confirmed = client.post(f"/api/gaston/proposals/{proposal_id}/confirm")
    assert confirmed.status_code == 200
    assert confirmed.json() == {
        "proposal_id": proposal_id,
        "status": "confirmed",
        "confirmed_by": "test-parent",
        "effect": "Ajouter « lait » à la liste de courses",
        "details": {},
        "durable_change_applied": False,
    }

    duplicate = client.post(f"/api/gaston/proposals/{proposal_id}/confirm")
    assert duplicate.status_code == 409


def test_confirming_a_complete_menu_proposal_reports_a_durable_change(parent_client: TestClient) -> None:
    from gaston.domain.intents import Proposal
    from gaston.services.proposals import proposal_store

    proposal_id = f"menu-proposal-{uuid4()}"
    proposal_store.save(
        Proposal(
            proposal_id=proposal_id,
            status="pending_confirmation",
            effect="Ajouter au menu familial",
            durable_change_applied=False,
            owner_parent_id="test-parent",
            details=menu_details(),
        )
    )

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert confirmed.status_code == 200
    assert confirmed.json()["durable_change_applied"] is True


def test_unavailable_menu_confirmation_store_returns_safe_error(parent_client: TestClient, monkeypatch) -> None:
    import sqlite3

    from gaston.domain.intents import Proposal
    from gaston.services.proposals import proposal_store

    proposal_id = f"menu-confirmation-store-{uuid4()}"
    proposal_store.save(
        Proposal(
            proposal_id=proposal_id,
            status="pending_confirmation",
            effect="Ajouter au menu familial",
            durable_change_applied=False,
            owner_parent_id="test-parent",
            details=menu_details(),
        )
    )
    monkeypatch.setattr(
        proposal_store,
        "confirm_by",
        lambda *args, **kwargs: (_ for _ in ()).throw(sqlite3.OperationalError("database is locked")),
    )

    response = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert response.status_code == 503
    assert response.json() == {"detail": "family menu is unavailable"}
    assert proposal_id in {item["proposal_id"] for item in parent_client.get("/api/gaston/proposals").json()}



def test_unknown_proposal_cannot_be_confirmed(parent_client: TestClient) -> None:
    response = parent_client.post("/api/gaston/proposals/unknown/confirm")

    assert response.status_code == 404


def test_parent_can_read_minimal_confirmed_stock_without_raw_report_or_parent_identity(parent_client: TestClient, monkeypatch, tmp_path: Path) -> None:
    from gaston.api import proposals as proposals_api
    from gaston.services.inventory import SQLiteInventoryStore

    store = SQLiteInventoryStore(tmp_path / "state.db")
    monkeypatch.setattr(proposals_api, "inventory_store", store)

    created = parent_client.post(
        "/api/gaston/intents",
        json={"type": "report_stock", "payload": {"label": "Œufs", "status": "out", "location": "frigo"}},
    )
    assert created.status_code == 201
    assert parent_client.post(f"/api/gaston/proposals/{created.json()['proposal_id']}/confirm").status_code == 200

    response = parent_client.get("/api/gaston/inventory")

    assert response.status_code == 200
    assert response.json()["items"] == [{
        "item_id": response.json()["items"][0]["item_id"],
        "label": "œufs",
        "location": "frigo",
        "status": "out",
        "quantity_text": None,
        "observed_at": response.json()["items"][0]["observed_at"],
        "source": "parent_report",
    }]
    assert "owner_parent_id" not in response.text
    assert "Il n’y a plus" not in response.text








def test_unavailable_stock_confirmation_store_keeps_proposal_pending_and_retry_completes(parent_client: TestClient, monkeypatch, tmp_path: Path) -> None:
    import sqlite3

    from gaston.api import proposals as proposals_api
    from gaston.services.inventory import SQLiteInventoryStore
    from gaston.services.proposals import proposal_store

    store = SQLiteInventoryStore(tmp_path / "state.db")
    monkeypatch.setattr(proposals_api, "inventory_store", store)
    original_confirm = proposal_store.confirm_by
    confirm_calls = 0

    def flaky_confirm(*args, **kwargs):
        nonlocal confirm_calls
        confirm_calls += 1
        if confirm_calls == 1:
            raise sqlite3.OperationalError("database is locked")
        return original_confirm(*args, **kwargs)

    monkeypatch.setattr(proposal_store, "confirm_by", flaky_confirm)
    created = parent_client.post(
        "/api/gaston/intents",
        json={"type": "report_stock", "payload": {"label": "Lait", "status": "low", "location": "frigo"}},
    )
    proposal_id = created.json()["proposal_id"]

    failed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert failed.status_code == 503
    assert failed.json() == {"detail": "family stock is unavailable"}
    assert proposal_id in {item["proposal_id"] for item in parent_client.get("/api/gaston/proposals").json()}

    completed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert completed.status_code == 200
    assert confirm_calls == 2


def test_stock_proposal_is_confirmable_by_either_parent_with_attribution_kept(monkeypatch) -> None:
    from gaston.domain.principals import ParentPrincipal
    from gaston.security.dependencies import require_parent

    app.dependency_overrides[require_parent] = lambda: ParentPrincipal("stock-owner")
    try:
        with TestClient(app) as owner:
            created = owner.post(
                "/api/gaston/intents",
                json={"type": "report_stock", "payload": {"label": "Lait", "status": "out", "location": "frigo"}},
            )
            proposal_id = created.json()["proposal_id"]
        app.dependency_overrides[require_parent] = lambda: ParentPrincipal("other-parent")
        with TestClient(app) as other:
            confirmed = other.post(f"/api/gaston/proposals/{proposal_id}/confirm")
            assert confirmed.status_code == 200
            assert confirmed.json()["confirmed_by"] == "other-parent"
            # A second confirm by anyone is still refused.
            assert other.post(f"/api/gaston/proposals/{proposal_id}/confirm").status_code == 409
    finally:
        app.dependency_overrides.clear()


def test_an_incomplete_recipe_is_refused_and_the_proposal_stays_pending(parent_client: TestClient) -> None:
    from gaston.domain.intents import Proposal
    from gaston.services.proposals import proposal_store

    proposal_store.save(Proposal(proposal_id="menu-incomplete", status="pending_confirmation",
                                 effect="Ajouter au menu familial", durable_change_applied=False,
                                 owner_parent_id="test-parent", details={"recipe": {}, "menu_slot": {}}))

    assert parent_client.post("/api/gaston/proposals/menu-incomplete/confirm").status_code == 409
    assert [item["proposal_id"] for item in parent_client.get("/api/gaston/proposals").json()] == ["menu-incomplete"]


def test_the_stock_is_written_while_the_proposal_is_still_pending(
    parent_client: TestClient, monkeypatch, tmp_path: Path
) -> None:
    from gaston.api import proposals as proposals_api
    from gaston.services.inventory import SQLiteInventoryStore
    from gaston.services.proposals import proposal_store

    store = SQLiteInventoryStore(tmp_path / "state.db")
    monkeypatch.setattr(proposals_api, "inventory_store", store)
    original_record = store.record
    pending_at_write: list[bool] = []

    def record(*args, **kwargs):
        pending = {item.proposal_id for item in proposal_store.list_pending_for_parent(parent_id="test-parent")}
        pending_at_write.append(proposal_id in pending)
        return original_record(*args, **kwargs)

    monkeypatch.setattr(store, "record", record)
    proposal_id = parent_client.post(
        "/api/gaston/intents",
        json={"type": "report_stock", "payload": {"label": "Lait", "status": "out", "location": "frigo"}},
    ).json()["proposal_id"]

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert confirmed.status_code == 200
    assert confirmed.json()["durable_change_applied"] is True
    [stored] = store.list_active()
    assert (stored.canonical_name, stored.status, stored.source) == ("lait", "confirmed", "parent_report")
    assert parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm").status_code == 409
    assert pending_at_write == [True]


def test_unavailable_stock_keeps_the_proposal_pending_and_a_retry_completes(
    parent_client: TestClient, monkeypatch, tmp_path: Path
) -> None:
    import sqlite3

    from gaston.api import proposals as proposals_api
    from gaston.services.inventory import SQLiteInventoryStore

    store = SQLiteInventoryStore(tmp_path / "state.db")
    monkeypatch.setattr(proposals_api, "inventory_store", store)
    original_record = store.record
    calls: list[int] = []

    def flaky_record(*args, **kwargs):
        calls.append(1)
        if len(calls) == 1:
            raise sqlite3.OperationalError("database is locked")
        return original_record(*args, **kwargs)

    monkeypatch.setattr(store, "record", flaky_record)
    proposal_id = parent_client.post(
        "/api/gaston/intents",
        json={"type": "report_stock", "payload": {"label": "Lait", "status": "low", "location": "frigo"}},
    ).json()["proposal_id"]

    failed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert failed.status_code == 503
    assert failed.json() == {"detail": "family stock is unavailable"}
    assert proposal_id in {item["proposal_id"] for item in parent_client.get("/api/gaston/proposals").json()}
    assert store.list_active() == []
    assert parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm").status_code == 200
    assert len(store.list_active()) == 1


def test_a_stock_batch_applies_every_line_or_none(parent_client: TestClient, monkeypatch, tmp_path: Path) -> None:
    from gaston.api import proposals as proposals_api
    from gaston.domain.intents import ParentIntent, create_proposal
    from gaston.services.inventory import SQLiteInventoryStore
    from gaston.services.proposals import proposal_store

    store = SQLiteInventoryStore(tmp_path / "state.db")
    monkeypatch.setattr(proposals_api, "inventory_store", store)
    items = [{"label": "Œufs", "status": "out", "location": "frigo"},
             {"label": "Lait", "status": "low", "location": "frigo"}]
    proposal = create_proposal(ParentIntent(type="report_stock_batch", payload={"items": items}),
                               owner_parent_id="test-parent")
    proposal_store.save(proposal)
    assert store.list_active() == []

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal.proposal_id}/confirm")

    assert confirmed.status_code == 200
    assert confirmed.json()["durable_change_applied"] is True
    assert {(item.canonical_name, item.location) for item in store.list_active()} == {("œufs", "frigo"), ("lait", "frigo")}
