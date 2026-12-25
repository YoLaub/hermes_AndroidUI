
from typing import Annotated

from fastapi import APIRouter, Depends, Header, HTTPException
from pydantic import BaseModel, ConfigDict, Field

from gaston.api.proposals import inventory_store
from gaston.domain.principals import ParentPrincipal
from gaston.domain.shopping import ShoppingList, ShoppingSuggestion
from gaston.domain.shopping_aisles import aisle_of
from gaston.domain.shopping_gap import label_words
from gaston.security.dependencies import require_parent
from gaston.services.family_state import family_state_store
from gaston.services.gestures import new_change_id
from gaston.services.idempotency import idempotency_store
from gaston.services.lazy import LazyStore
from gaston.services.locks import idempotent
from gaston.services.shopping_lists import NothingChecked, SQLiteShoppingListStore

router = APIRouter(prefix="/shopping-lists", tags=["family"], dependencies=[Depends(require_parent)])
shopping_list_store = LazyStore(SQLiteShoppingListStore)


class ShoppingListWritten(ShoppingList):
    """The list after an add, and the change to name in `POST /undo/{change_id}`."""

    change_id: str


class ShoppingListClosed(ShoppingListWritten):
    """What is left to buy, and the labels now recorded at home."""

    restocked: list[str]


class ShoppingListItemUpdate(BaseModel):
    checked: bool


class ShoppingListItemCreate(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    label: str = Field(min_length=1, max_length=160)
    quantity_text: str | None = Field(default=None, max_length=80)


@router.get("/active", response_model=ShoppingList | None)
def get_active_shopping_list(_parent: ParentPrincipal = Depends(require_parent)) -> ShoppingList | None:
    return shopping_list_store.get_active()


@router.get("/suggestions", response_model=list[ShoppingSuggestion])
def list_shopping_suggestions() -> list[ShoppingSuggestion]:
    """What the family already bought or stored, for the app to filter while a parent types (offline too)."""
    known = shopping_list_store.known_items()
    listed = {label_words(label) for label, _quantity, _category in known}
    known += [(row.canonical_name, None, None) for row in inventory_store.list_active()
              if label_words(row.canonical_name) not in listed]
    return [ShoppingSuggestion(label=label, quantity_text=quantity, aisle=aisle_of(label, category))
            for label, quantity, category in known]


@router.post("/active/items", response_model=ShoppingListWritten)
def add_direct_shopping_item(
    body: ShoppingListItemCreate,
    parent: ParentPrincipal = Depends(require_parent),
    idempotency_key: Annotated[str | None, Header(alias="Idempotency-Key")] = None,
) -> ShoppingListWritten:
    """Add one parent-stated item to the shared dynamic shopping list.

    An offline-queued add replayed with the same Idempotency-Key does not add the item a
    second time — the current list is returned unchanged.
    """
    change_id = new_change_id(parent.parent_id, idempotency_key)
    with idempotent(parent.parent_id, idempotency_key):
        if idempotency_key:
            # The add already happened: answer with the list it went to, even if that list has
            # since been completed. Falling through would put the item on a brand-new list.
            seen = idempotency_store.lookup(idempotency_key=idempotency_key, parent_id=parent.parent_id)
            if seen is not None:
                replayed = shopping_list_store.get(seen) if seen else shopping_list_store.get_active()
                if replayed is not None:
                    return ShoppingListWritten(**replayed.model_dump(), change_id=change_id)
        result = shopping_list_store.add_direct_item(actor_parent_id=parent.parent_id, label=body.label,
                                                     quantity_text=body.quantity_text or None, change_id=change_id)
        if idempotency_key:
            idempotency_store.remember(
                idempotency_key=idempotency_key, parent_id=parent.parent_id, kind="shopping_add", ref=result.list_id
            )
    family_state_store.bump("shopping_list")
    return ShoppingListWritten(**result.model_dump(), change_id=change_id)


@router.patch("/{list_id}/items/{item_id}", response_model=ShoppingList)
def set_shopping_item_checked(
    list_id: str,
    item_id: str,
    update: ShoppingListItemUpdate,
    parent: ParentPrincipal = Depends(require_parent),
) -> ShoppingList:
    shopping_list = shopping_list_store.set_item_checked(list_id, item_id=item_id, checked=update.checked)
    if shopping_list is None:
        raise HTTPException(status_code=404, detail="active shopping list item not found")
    family_state_store.bump("shopping_list")
    return shopping_list


@router.post("/{list_id}/complete", response_model=ShoppingListClosed)
def complete_shopping_list(list_id: str, parent: ParentPrincipal = Depends(require_parent)) -> ShoppingListClosed:
    """Put the checked items away: off the list, into the stock. The unchecked ones stay to be bought."""
    change_id = new_change_id(parent.parent_id)
    try:
        closed = shopping_list_store.close(list_id, parent_id=parent.parent_id, change_id=change_id)
    except NothingChecked:
        raise HTTPException(status_code=409, detail="no checked item to put away") from None
    if closed is None:
        raise HTTPException(status_code=404, detail="active shopping list not found")
    remaining, restocked = closed
    family_state_store.bump("shopping_list")
    family_state_store.bump("inventory")
    return ShoppingListClosed(**remaining.model_dump(), change_id=change_id, restocked=restocked)
