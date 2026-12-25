from pathlib import Path

from gaston.api import shopping_lists as shopping_api
from gaston.api import stock_reports as stock_reports
from gaston.services import notifications as notifications_service
from gaston.services.devices import SQLiteDeviceStore
from gaston.services.idempotency import SQLiteIdempotencyStore
from gaston.services.proposals import SQLiteProposalStore
from gaston.services.shopping_lists import SQLiteShoppingListStore


class FakeReasoningClient:
    def __init__(self, **_kwargs) -> None:
        pass

    def respond_to_conversation(self, **_kwargs):
        return {
            "kind": "proposal",
            "proposal": {"type": "report_stock", "label": "lait", "status": "out", "location": "frigo"},
        }


def test_replaying_a_stock_report_with_the_same_key_returns_the_first_proposal(
    parent_client, monkeypatch, tmp_path: Path
) -> None:
    proposals = SQLiteProposalStore(tmp_path / "state.db")
    idempo = SQLiteIdempotencyStore(tmp_path / "state.db")
    monkeypatch.setattr(stock_reports, "proposal_store", proposals)
    monkeypatch.setattr(stock_reports, "idempotency_store", idempo)
    monkeypatch.setattr(stock_reports, "GastonReasoningClient", FakeReasoningClient, raising=False)
    monkeypatch.setattr(notifications_service, "device_store", SQLiteDeviceStore(tmp_path / "state.db"))

    headers = {"Idempotency-Key": "intent-1"}
    first = parent_client.post("/api/gaston/stock-reports", json={"message": "plus de lait", "location": "frigo"}, headers=headers)
    second = parent_client.post("/api/gaston/stock-reports", json={"message": "plus de lait", "location": "frigo"}, headers=headers)

    assert first.status_code == 201
    assert second.status_code == 201
    assert first.json()["proposal_id"] == second.json()["proposal_id"]
    # Only one proposal was actually created.
    assert len(proposals.list_pending_for_parent(parent_id="test-parent")) == 1


def test_a_different_key_creates_a_new_proposal(parent_client, monkeypatch, tmp_path: Path) -> None:
    proposals = SQLiteProposalStore(tmp_path / "state.db")
    idempo = SQLiteIdempotencyStore(tmp_path / "state.db")
    monkeypatch.setattr(stock_reports, "proposal_store", proposals)
    monkeypatch.setattr(stock_reports, "idempotency_store", idempo)
    monkeypatch.setattr(stock_reports, "GastonReasoningClient", FakeReasoningClient, raising=False)
    monkeypatch.setattr(notifications_service, "device_store", SQLiteDeviceStore(tmp_path / "state.db"))

    a = parent_client.post("/api/gaston/stock-reports", json={"message": "plus de lait", "location": "frigo"}, headers={"Idempotency-Key": "k1"})
    b = parent_client.post("/api/gaston/stock-reports", json={"message": "plus de lait", "location": "frigo"}, headers={"Idempotency-Key": "k2"})
    assert a.json()["proposal_id"] != b.json()["proposal_id"]


def test_replaying_a_shopping_add_does_not_add_the_item_twice(parent_client, monkeypatch, tmp_path: Path) -> None:
    store = SQLiteShoppingListStore(tmp_path / "state.db")
    idempo = SQLiteIdempotencyStore(tmp_path / "state.db")
    monkeypatch.setattr(shopping_api, "shopping_list_store", store)
    monkeypatch.setattr(shopping_api, "idempotency_store", idempo)

    headers = {"Idempotency-Key": "add-1"}
    first = parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "lait"}, headers=headers)
    second = parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "lait"}, headers=headers)

    assert first.status_code == 200
    assert second.status_code == 200
    assert len(second.json()["items"]) == 1


def test_no_key_behaves_exactly_as_before(parent_client, monkeypatch, tmp_path: Path) -> None:
    store = SQLiteShoppingListStore(tmp_path / "state.db")
    idempo = SQLiteIdempotencyStore(tmp_path / "state.db")
    monkeypatch.setattr(shopping_api, "shopping_list_store", store)
    monkeypatch.setattr(shopping_api, "idempotency_store", idempo)

    parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "lait"})
    second = parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "pain"})
    assert len(second.json()["items"]) == 2


def test_replaying_a_shopping_add_after_the_item_was_bought_does_not_list_it_again(
    parent_client, monkeypatch, tmp_path: Path
) -> None:
    store = SQLiteShoppingListStore(tmp_path / "state.db")
    monkeypatch.setattr(shopping_api, "shopping_list_store", store)
    monkeypatch.setattr(shopping_api, "idempotency_store", SQLiteIdempotencyStore(tmp_path / "state.db"))

    headers = {"Idempotency-Key": "add-1"}
    first = parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "lait"}, headers=headers)
    # The parent finished shopping before the offline copy of the same add was replayed.
    list_id, item_id = first.json()["list_id"], first.json()["items"][0]["item_id"]
    parent_client.patch(f"/api/gaston/shopping-lists/{list_id}/items/{item_id}", json={"checked": True})
    assert parent_client.post(f"/api/gaston/shopping-lists/{list_id}/complete").status_code == 200
    replay = parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "lait"}, headers=headers)

    assert replay.status_code == 200
    assert replay.json()["list_id"] == first.json()["list_id"]
    assert store.get_active().items == []


def test_creating_a_recipe_twice_with_the_same_key_creates_one_entry(parent_client, monkeypatch, tmp_path: Path) -> None:
    from gaston.api import recipe_book as recipe_book_api
    from gaston.services.recipe_book import SQLiteRecipeBookStore

    book = SQLiteRecipeBookStore(tmp_path / "state.db")
    monkeypatch.setattr(recipe_book_api, "recipe_book_store", book)
    monkeypatch.setattr(recipe_book_api, "idempotency_store", SQLiteIdempotencyStore(tmp_path / "state.db"))
    body = {
        "name": "Gratin",
        "categories": ["dîner"],
        "portions": 4,
        "planning": {
            "preparation_active": "15 min", "cooking_or_waiting": "35 min", "duration_total": "50 min",
            "difficulty": "facile", "essential_equipment": ["four"],
        },
        "ingredients": [{"name": "courgettes", "quantity": "800", "unit": "g", "note": ""}],
        "preparation": ["Cuire."],
    }

    first = parent_client.post("/api/gaston/recipe-book", json=body, headers={"Idempotency-Key": "recipe-1"})
    replay = parent_client.post("/api/gaston/recipe-book", json=body, headers={"Idempotency-Key": "recipe-1"})
    other = parent_client.post("/api/gaston/recipe-book", json=body, headers={"Idempotency-Key": "recipe-2"})

    assert first.status_code == replay.status_code == 201
    assert replay.json()["recipe_id"] == first.json()["recipe_id"]
    assert other.json()["recipe_id"] != first.json()["recipe_id"]
    assert len(book.list()) == 2



def test_two_simultaneous_stock_reports_with_the_same_key_create_one_proposal(
    parent_client, monkeypatch, tmp_path: Path
) -> None:
    import threading
    import time

    proposals = SQLiteProposalStore(tmp_path / "state.db")
    monkeypatch.setattr(stock_reports, "proposal_store", proposals)
    monkeypatch.setattr(stock_reports, "idempotency_store", SQLiteIdempotencyStore(tmp_path / "state.db"))
    monkeypatch.setattr(notifications_service, "device_store", SQLiteDeviceStore(tmp_path / "state.db"))

    class SlowClient(FakeReasoningClient):
        def respond_to_conversation(self, **kwargs):
            time.sleep(0.3)  # the app's timeout fires and it retries while Gaston is still thinking
            return super().respond_to_conversation(**kwargs)

    monkeypatch.setattr(stock_reports, "GastonReasoningClient", SlowClient, raising=False)
    ids: list[str] = []

    def send() -> None:
        response = parent_client.post(
            "/api/gaston/stock-reports", json={"message": "plus de lait", "location": "frigo"}, headers={"Idempotency-Key": "same"}
        )
        ids.append(response.json()["proposal_id"])

    threads = [threading.Thread(target=send) for _ in range(2)]
    [t.start() for t in threads]
    [t.join(10) for t in threads]

    assert len(set(ids)) == 1 and len(ids) == 2
    assert len(proposals.list_pending_for_parent(parent_id="test-parent")) == 1


def test_two_simultaneous_shopping_adds_with_the_same_key_add_one_item(parent_client, monkeypatch, tmp_path: Path) -> None:
    import threading
    import time

    store = SQLiteShoppingListStore(tmp_path / "state.db")
    monkeypatch.setattr(shopping_api, "shopping_list_store", store)
    monkeypatch.setattr(shopping_api, "idempotency_store", SQLiteIdempotencyStore(tmp_path / "state.db"))
    original = store.add_direct_item

    def slow_add(**kwargs):
        time.sleep(0.2)
        return original(**kwargs)

    monkeypatch.setattr(store, "add_direct_item", slow_add)

    def send() -> None:
        parent_client.post("/api/gaston/shopping-lists/active/items", json={"label": "lait"}, headers={"Idempotency-Key": "same"})

    threads = [threading.Thread(target=send) for _ in range(2)]
    [t.start() for t in threads]
    [t.join(10) for t in threads]

    assert [item.label for item in store.get_active().items] == ["lait"]
