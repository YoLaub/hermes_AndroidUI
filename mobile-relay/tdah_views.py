"""Read views of the TDAH app (SPEC-tdah-hermes §6), computed from the store; no writes here."""
from tdah_store import TdahStore
from tdah_tools import CALENDAR_CREATE, alternatives_view, calendar_event

HOME_DEADLINES = 5


def home(store: TdahStore) -> dict:
    """What the Now screen shows: the next action and its item, how many captures wait for triage, the nearest dated
    open items (late ones first, so nothing overdue hides), and open items whose date is uncertain. A next action whose
    item is no longer open (done, postponed, delegated, abandoned) is not offered; undoing that change brings it back.
    Its alternatives are those still open tasks or deadlines, each with its item row and reason (spec §12.4)."""
    current = store.next_action()
    if current is not None and current["item_id"]:
        item = store.get("item", current["item_id"])
        current = {**current, "item": item} if item and item["state"] == "open" else None
    elif current is not None:
        current = {**current, "item": None}
    if current is not None:
        current["alternatives"] = alternatives_view(store, current)
    open_items = store.rows("item", state="open")
    today = store.today().isoformat()  # a repeating task shows from its day only, so chores do not fill the list
    dated = sorted((i for i in open_items if i["due_at"] and not (i["repeat_every"] and i["due_at"][:10] > today)),
                   key=lambda i: i["due_at"])
    return {
        "next_action": current,
        "to_triage": len(store.rows("capture", status="new")),
        "deadlines": dated[:HOME_DEADLINES],
        "uncertain_deadlines": [i for i in open_items if i["due_uncertain"]],
    }


def pending(store: TdahStore) -> list:
    """The open pending actions, each with the title of the item it touches, so the person sees what they confirm:
    the title a frozen creation will give, the item's current title for a frozen update, None for a document or an
    appointment. An appointment (calendar_create) also has its event: title, start, end, location; None otherwise."""
    found = []
    for action in store.pending_actions():
        arguments, title = action["arguments"], None
        event = calendar_event(arguments) if action["tool"] == CALENDAR_CREATE else None
        if action["tool"] == "tdah_create_item":
            title = arguments.get("title")
        elif action["tool"] == "tdah_update_item":
            item = store.get("item", arguments.get("id", ""))
            title = item["title"] if item else None
        found.append({**action, "item_title": title, "event": event})
    return found
