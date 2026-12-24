
from gaston.domain.shopping import ShoppingListProposal
from gaston.services.shopping_lists import SQLiteShoppingListStore


def proposal() -> ShoppingListProposal:
    return ShoppingListProposal.model_validate({
        "type": "shopping_list", "contract": "family.shopping-proposal/v1", "title": "Courses", "items": [
            {"label": "tomates", "quantity_text": "6", "category": "Légumes", "reason": "repas"},
            {"label": "lait"},
        ],
    })


def test_store_persists_checking_and_completing_a_parent_list(tmp_path) -> None:
    store = SQLiteShoppingListStore(tmp_path / "state.db")
    created = store.create_from_proposal(actor_parent_id="parent", proposal=proposal())

    assert created.status == "active"
    assert [item.checked for item in created.items] == [False, False]

    checked = store.set_item_checked(created.list_id, item_id=created.items[0].item_id, checked=True)
    assert checked is not None
    assert checked.items[0].checked is True

    remaining, restocked = store.close(created.list_id, parent_id="parent", change_id="c-1")
    assert restocked == [created.items[0].label]
    assert [item.label for item in remaining.items] == [created.items[1].label]
    assert store.get_active() == remaining


def test_store_shares_one_active_list_and_rejects_completed_mutations(tmp_path) -> None:
    store = SQLiteShoppingListStore(tmp_path / "state.db")
    created = store.create_from_proposal(actor_parent_id="parent-a", proposal=proposal())

    # The list parent-a created is the family's one active list.
    assert store.get_active().list_id == created.list_id
    assert store.set_item_checked(created.list_id, item_id=created.items[0].item_id, checked=True) is not None
    assert store.close(created.list_id, parent_id="parent-a", change_id="c-1") is not None
    # Once completed, nothing more can be checked.
    assert store.set_item_checked(created.list_id, item_id=created.items[0].item_id, checked=True) is None


def test_store_creates_a_dynamic_active_list_for_a_direct_parent_item(tmp_path) -> None:
    store = SQLiteShoppingListStore(tmp_path / "state.db")

    active = store.add_direct_item(actor_parent_id="parent", label="  lait  ")

    assert active.title == "Liste de courses"
    assert active.status == "active"
    assert [(item.label, item.checked, item.quantity_text, item.category, item.reason) for item in active.items] == [
        ("lait", False, None, None, None),
    ]


def test_store_appends_a_confirmed_proposal_to_the_existing_active_list(tmp_path) -> None:
    store = SQLiteShoppingListStore(tmp_path / "state.db")
    first = store.add_direct_item(actor_parent_id="parent", label="lait")

    merged = store.create_from_proposal(actor_parent_id="parent", proposal=proposal(), proposal_id="proposal-1")

    assert merged.list_id == first.list_id
    assert merged.title == "Liste de courses"
    assert [(item.label, item.checked) for item in merged.items] == [
        ("lait", False),
        ("tomates", False),
        ("lait", False),
    ]


def test_store_does_not_append_items_twice_when_a_shopping_proposal_is_retried(tmp_path) -> None:
    store = SQLiteShoppingListStore(tmp_path / "state.db")

    first = store.create_from_proposal(actor_parent_id="parent", proposal=proposal(), proposal_id="proposal-1")
    retried = store.create_from_proposal(actor_parent_id="parent", proposal=proposal(), proposal_id="proposal-1")

    assert retried.list_id == first.list_id
    assert [item.label for item in retried.items] == ["tomates", "lait"]
