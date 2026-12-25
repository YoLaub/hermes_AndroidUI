"""What the family still has to buy for a set of recipes, given what it already holds.

The comparison is deterministic on purpose: the private reasoning service is asked to
"consider the stock", but arithmetic on a free-text inventory is exactly what a language
model gets subtly wrong. This module is the single place that decides "covered or missing",
so a recipe proposal and a weekly plan agree with each other and with the stock screen.

Quantities are never subtracted: stock quantities are free text ("un demi paquet"), so an
ingredient is either held (confirmed / estimated / use_soon) or to buy (out / low / unknown).
"""

import re
import unicodedata
from collections.abc import Iterable, Mapping
from dataclasses import dataclass

from gaston.domain.shopping import ShoppingListItemDraft

MAX_ITEMS = 100  # ShoppingListProposal.items upper bound
_MAX_REASON = 160
_MAX_QUANTITY = 80
_HELD = frozenset({"confirmed", "estimated", "use_soon"})
_STOCK_LOW = "low"
_FILLER_WORDS = frozenset({"de", "du", "des", "d", "la", "le", "les", "l", "a", "au", "aux", "et", "en", "un", "une"})


@dataclass(frozen=True)
class RecipeNeed:
    recipe_name: str
    ingredients: list[dict[str, str]]


@dataclass
class _Line:
    label: str
    low: bool
    quantities: list[tuple[str, str]]
    recipes: list[str]


def needs_from_recipe(recipe: Mapping[str, object]) -> RecipeNeed:
    """A Gaston/book recipe object -> its usable ingredients (named, with a quantity)."""
    name = recipe.get("name")
    return RecipeNeed(
        recipe_name=name.strip() if isinstance(name, str) and name.strip() else "la recette",
        ingredients=_clean_ingredients(recipe.get("ingredients")),
    )


def needs_from_meal_plan(meal_plan: Iterable[Mapping[str, object]]) -> list[RecipeNeed]:
    """One need per planned meal that carries a technical sheet."""
    needs: list[RecipeNeed] = []
    for meal in meal_plan:
        sheet = meal.get("technical_sheet")
        if not isinstance(sheet, Mapping):
            continue
        name = meal.get("recipe_name")
        needs.append(
            RecipeNeed(
                recipe_name=name.strip() if isinstance(name, str) and name.strip() else "un repas",
                ingredients=_clean_ingredients(sheet.get("ingredients")),
            )
        )
    return needs


def missing_for_recipes(
    needs: Iterable[RecipeNeed], stock: Iterable[Mapping[str, object]]
) -> list[ShoppingListItemDraft]:
    """Ingredients to buy, merged across recipes, in first-seen order."""
    held, scarce = _index_stock(stock)
    merged: dict[frozenset[str], _Line] = {}
    for need in needs:
        for ingredient in need.ingredients:
            tokens = label_words(ingredient["name"])
            if not tokens or _matches(tokens, held):
                continue
            line = merged.setdefault(
                tokens, _Line(ingredient["name"], _matches(tokens, scarce, low_only=True), [], [])
            )
            line.quantities.append((ingredient["quantity"], ingredient["unit"]))
            if need.recipe_name not in line.recipes:
                line.recipes.append(need.recipe_name)
    return [_to_item(entry) for entry in merged.values()]


def reconcile_weekly_items(
    llm_items: list[ShoppingListItemDraft],
    needs: list[RecipeNeed],
    stock: Iterable[Mapping[str, object]],
) -> list[ShoppingListItemDraft]:
    """The weekly list: recipes decide what is missing; the model's own extras survive.

    A model item that names a recipe ingredient is superseded by the computed line. One that
    names something the family already holds is dropped. Anything else (breakfast, cleaning
    products...) is kept. A proposal cannot carry an empty list, so when nothing is left the
    model's list stands as is.
    """
    stock = list(stock)
    held, _ = _index_stock(stock)
    recipe_tokens = {label_words(i["name"]) for need in needs for i in need.ingredients}
    gap = missing_for_recipes(needs, stock)
    seen = {label_words(item.label) for item in gap}
    extras = []
    for item in llm_items:
        tokens = label_words(item.label)
        if not tokens or tokens in seen or _matches(tokens, recipe_tokens) or _matches(tokens, held):
            continue
        seen.add(tokens)
        extras.append(item)
    result = (gap + extras)[:MAX_ITEMS]
    return result or llm_items


def without_already_listed(items: list[ShoppingListItemDraft], listed_labels: Iterable[str]) -> list[ShoppingListItemDraft]:
    """Drop items the list already has waiting to be bought (same words, whatever the wording)."""
    waiting = [label_words(label) for label in listed_labels]
    return [item for item in items if not _matches(label_words(item.label), waiting)]


def same_item(label: str, words: frozenset[str]) -> bool:
    """Whether a label names the item these words name, whatever the wording: "poulet" ~ "poulet fermier"."""
    return _matches(label_words(label), [words])


def _clean_ingredients(raw: object) -> list[dict[str, str]]:
    if not isinstance(raw, list):
        return []
    cleaned = []
    for ingredient in raw:
        if not isinstance(ingredient, Mapping):
            continue
        name, quantity, unit = ingredient.get("name"), ingredient.get("quantity"), ingredient.get("unit", "")
        if not isinstance(name, str) or not name.strip():
            continue
        cleaned.append(
            {
                "name": name.strip(),
                "quantity": _text(quantity),
                "unit": unit.strip() if isinstance(unit, str) else "",
            }
        )
    return cleaned


def _text(value: object) -> str:
    if isinstance(value, bool) or not isinstance(value, (str, int, float)):
        return ""
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return str(value).strip()


def label_words(label: str) -> frozenset[str]:
    text = label.casefold().replace("œ", "oe").replace("æ", "ae")
    text = "".join(c for c in unicodedata.normalize("NFKD", text) if not unicodedata.combining(c))
    words = (w for w in re.split(r"[^a-z0-9]+", text) if w and w not in _FILLER_WORDS)
    return frozenset(w[:-1] if len(w) > 3 and w[-1] in "sx" else w for w in words)


def _index_stock(stock: Iterable[Mapping[str, object]]) -> tuple[set[frozenset[str]], set[tuple[frozenset[str], str]]]:
    held: set[frozenset[str]] = set()
    scarce: set[tuple[frozenset[str], str]] = set()
    for row in stock:
        label = row.get("label")
        status = row.get("availability") or row.get("status")
        if not isinstance(label, str) or not isinstance(status, str):
            continue
        tokens = label_words(label)
        if not tokens:
            continue
        if status in _HELD:
            held.add(tokens)
        else:
            scarce.add((tokens, status))
    return held, scarce


def _matches(tokens: frozenset[str], known: Iterable[object], *, low_only: bool = False) -> bool:
    """Whether one word set contains the other: "lait" ~ "lait demi-écrémé"."""
    for candidate in known:
        if isinstance(candidate, tuple):
            candidate_tokens, status = candidate
            if low_only and status != _STOCK_LOW:
                continue
        else:
            candidate_tokens = candidate
        if tokens <= candidate_tokens or candidate_tokens <= tokens:
            return True
    return False


def _to_item(line: _Line) -> ShoppingListItemDraft:
    reason = f"Pour : {', '.join(line.recipes)}"
    if line.low:
        reason = f"Stock faible. {reason}"
    return ShoppingListItemDraft(
        label=line.label[:160],
        quantity_text=_merge_quantities(line.quantities)[:_MAX_QUANTITY] or None,
        reason=reason[:_MAX_REASON],
    )


def _merge_quantities(quantities: list[tuple[str, str]]) -> str:
    """Sum numbers sharing a unit; otherwise list each quantity ("200 g + 1 kg")."""
    totals: dict[str, float] = {}
    others: list[str] = []
    for quantity, unit in quantities:
        number = _as_number(quantity)
        if number is None:
            text = " ".join(part for part in (quantity, unit) if part)
            if text and text not in others:
                others.append(text)
        else:
            totals[unit] = totals.get(unit, 0.0) + number
    parts = [" ".join(part for part in (_format_number(total), unit) if part) for unit, total in totals.items()]
    return " + ".join(parts + others)


def _as_number(text: str) -> float | None:
    try:
        return float(text.replace(",", "."))
    except ValueError:
        return None


def _format_number(value: float) -> str:
    return str(int(value)) if value.is_integer() else f"{value:.2f}".rstrip("0").rstrip(".")
