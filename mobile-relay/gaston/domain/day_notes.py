"""The notes under today's meal, computed from the menu and the stock: no model call, nothing written."""
from collections.abc import Iterable, Mapping

from gaston.domain.shopping_gap import label_words, same_item

_HELD = {"confirmed", "estimated", "use_soon"}


def thaw_tasks(tomorrow_ingredients: Iterable[str], stock: Iterable[Mapping[str, str]]) -> list[str]:
    """One line per frozen item that tomorrow's meals use."""
    needed = [words for name in tomorrow_ingredients if (words := label_words(name))]
    return [
        f"Sortir du congélateur pour demain : {row['label']}"
        for row in stock
        if row["location"] == "congélateur" and row["status"] in _HELD and any(same_item(row["label"], words) for words in needed)
    ]


def alerts(stock: Iterable[Mapping[str, str]]) -> list[str]:
    return [f"À utiliser bientôt : {row['label']}" for row in stock if row["status"] == "use_soon"]
