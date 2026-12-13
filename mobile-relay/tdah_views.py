"""Read views of the TDAH app (SPEC-tdah-hermes §6), computed from the store; no writes here."""
from tdah_store import TdahStore

HOME_DEADLINES = 5


def home(store: TdahStore) -> dict:
    """What the Now screen shows: the next action and its item, how many captures wait for triage, the nearest dated
    open items (late ones first, so nothing overdue hides), and open items whose date is uncertain. A next action whose
    item is no longer open (done, postponed, delegated, abandoned) is not offered; undoing that change brings it back."""
    current = store.next_action()
    if current is not None and current["item_id"]:
        item = store.get("item", current["item_id"])
        current = {**current, "item": item} if item and item["state"] == "open" else None
    elif current is not None:
        current = {**current, "item": None}
    open_items = store.rows("item", state="open")
    dated = sorted((i for i in open_items if i["due_at"]), key=lambda i: i["due_at"])
    return {
        "next_action": current,
        "to_triage": len(store.rows("capture", status="new")),
        "deadlines": dated[:HOME_DEADLINES],
        "uncertain_deadlines": [i for i in open_items if i["due_uncertain"]],
    }
