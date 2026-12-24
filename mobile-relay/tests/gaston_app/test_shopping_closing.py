"""Closing the list puts what was bought at home, leaves the rest, and can be undone (SPEC-gaston-hermes §6)."""
import pytest

G = "/api/gaston"


def _list(client) -> dict:
    return client.get(f"{G}/shopping-lists/active").json()


def _add(client, label: str, **fields) -> str:
    items = client.post(f"{G}/shopping-lists/active/items", json={"label": label, **fields}).json()["items"]
    return items[-1]["item_id"]


def _check(client, item_id: str) -> None:
    list_id = _list(client)["list_id"]
    assert client.patch(f"{G}/shopping-lists/{list_id}/items/{item_id}", json={"checked": True}).status_code == 200


def _close(client):
    return client.post(f"{G}/shopping-lists/{_list(client)['list_id']}/complete")


def _stock(client) -> dict[str, tuple]:
    return {i["label"]: (i["location"], i["status"], i["quantity_text"]) for i in client.get(f"{G}/inventory").json()["items"]}


def test_only_checked_items_leave_and_they_are_now_at_home(parent_client) -> None:
    _check(parent_client, _add(parent_client, "Lait demi-écrémé", quantity_text="1 L"))
    _add(parent_client, "Brioche")

    closed = _close(parent_client)

    assert closed.status_code == 200
    assert [i["label"] for i in closed.json()["items"]] == ["Brioche"]
    assert closed.json()["status"] == "active" and closed.json()["restocked"] == ["Lait demi-écrémé"]
    assert _stock(parent_client) == {"lait demi-écrémé": ("frigo", "confirmed", "1 L")}


@pytest.mark.parametrize(("known", "bought"), [("beurre", "Beurre"), ("courgette", "Courgettes")])
def test_a_known_item_is_restocked_where_it_lives(parent_client, known, bought) -> None:
    parent_client.post(f"{G}/inventory", json={"label": known, "location": "congélateur", "status": "out"})
    _check(parent_client, _add(parent_client, bought, quantity_text="250 g"))

    _close(parent_client)

    assert _stock(parent_client) == {known: ("congélateur", "confirmed", "250 g")}


def test_an_item_still_in_stock_keeps_its_quantity(parent_client) -> None:
    parent_client.post(f"{G}/inventory", json={"label": "riz", "location": "cellier", "status": "confirmed", "quantity_text": "2 kg"})
    _check(parent_client, _add(parent_client, "riz", quantity_text="500 g"))

    _close(parent_client)

    assert _stock(parent_client) == {"riz": ("cellier", "confirmed", "2 kg")}


def test_undo_puts_the_list_and_the_stock_back(parent_client) -> None:
    parent_client.post(f"{G}/inventory", json={"label": "lait", "location": "frigo", "status": "out"})
    _check(parent_client, _add(parent_client, "lait"))
    _check(parent_client, _add(parent_client, "pain"))
    before_list, before_stock = _list(parent_client), _stock(parent_client)
    change_id = _close(parent_client).json()["change_id"]
    _add(parent_client, "sel")  # the other parent goes on meanwhile

    assert parent_client.post(f"{G}/undo/{change_id}").status_code == 200
    assert _stock(parent_client) == before_stock
    after = _list(parent_client)
    assert after["list_id"] == before_list["list_id"]
    assert [(i["label"], i["checked"]) for i in after["items"] if i["label"] != "sel"] == [("lait", True), ("pain", True)]
    assert "sel" in [i["label"] for i in after["items"]]


def test_undo_leaves_a_stock_item_edited_since(parent_client) -> None:
    _check(parent_client, _add(parent_client, "lait"))
    change_id = _close(parent_client).json()["change_id"]
    item = parent_client.get(f"{G}/inventory").json()["items"][0]
    parent_client.patch(f"{G}/inventory/{item['item_id']}", json={"status": "low"})

    assert parent_client.post(f"{G}/undo/{change_id}").status_code == 200
    assert _stock(parent_client)["lait"][1] == "low"
    assert [i["label"] for i in _list(parent_client)["items"]] == ["lait"]


def test_nothing_checked_is_refused_and_moves_nothing(parent_client) -> None:
    _add(parent_client, "lait")

    assert _close(parent_client).status_code == 409
    assert len(_list(parent_client)["items"]) == 1 and _stock(parent_client) == {}
    assert parent_client.post(f"{G}/shopping-lists/nope/complete").status_code == 404


def test_items_carry_their_quantity_and_aisle(parent_client) -> None:
    for label in ("Courgettes", "Lait de coco", "Lait", "Haricots verts surgelés", "Truc introuvable"):
        _add(parent_client, label, quantity_text="2")

    items = _list(parent_client)["items"]

    assert [(i["quantity_text"], i["aisle"]) for i in items] == [
        ("2", "Fruits et légumes"), ("2", "Épicerie"), ("2", "Crèmerie"), ("2", "Surgelés"), ("2", "Autres")]


def test_suggestions_are_what_the_family_already_named(parent_client) -> None:
    for _ in range(2):
        _add(parent_client, "Lait demi-écrémé", quantity_text="1 L")
    _add(parent_client, "Brioche")
    parent_client.post(f"{G}/inventory", json={"label": "riz", "location": "cellier", "status": "confirmed"})

    assert parent_client.get(f"{G}/shopping-lists/suggestions").json() == [
        {"label": "Lait demi-écrémé", "quantity_text": "1 L", "aisle": "Crèmerie"},
        {"label": "Brioche", "quantity_text": None, "aisle": "Boulangerie"},
        {"label": "riz", "quantity_text": None, "aisle": "Épicerie"},
    ]


def test_a_shortage_applies_at_once_goes_on_the_list_and_replays_once(parent_client) -> None:
    parent_client.post(f"{G}/inventory", json={"label": "beurre", "location": "frigo", "status": "confirmed", "quantity_text": "250 g"})

    def report() -> dict:
        response = parent_client.post(f"{G}/inventory/shortages", json={"label": "Beurre"}, headers={"Idempotency-Key": "s-1"})
        assert response.status_code == 201
        return response.json()

    first, replay = report(), report()

    assert first == replay
    assert _stock(parent_client) == {"beurre": ("frigo", "out", None)}
    assert [i["label"] for i in _list(parent_client)["items"]] == ["Beurre"]
    assert parent_client.get(f"{G}/proposals").json() == []
    assert parent_client.post(f"{G}/undo/{first['change_id']}").status_code == 200
    assert _stock(parent_client) == {"beurre": ("frigo", "confirmed", "250 g")} and _list(parent_client)["items"] == []


def test_a_shortage_already_on_the_list_is_not_listed_twice(parent_client) -> None:
    _add(parent_client, "beurre doux")

    parent_client.post(f"{G}/inventory/shortages", json={"label": "beurre", "status": "low"})

    assert len(_list(parent_client)["items"]) == 1
    assert _stock(parent_client) == {"beurre": ("frigo", "low", None)}
