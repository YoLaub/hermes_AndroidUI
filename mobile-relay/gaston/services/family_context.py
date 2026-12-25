"""Bound the family context before it leaves for Hermes.

The private weekly-planning contract is strict: unknown fields, overlong strings and
overlong lists are all rejected with a 422 the parent only ever sees as a failed job.
The limits below mirror `gaston/reasoning/`; changing one here without
changing it there breaks the boundary silently.
"""

from collections.abc import Iterable
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

from gaston.domain.intents import Proposal

MAX_CONFIRMED_MENU_ENTRIES = 14
MAX_INVENTORY_ITEMS = 300
MAX_EXCLUDED_RECIPE_NAMES = 200
MAX_LABEL_LENGTH = 200
MAX_QUANTITY_TEXT_LENGTH = 80

WEEKLY_PLAN_CONTRACTS = frozenset({"family.shopping-proposal/v1", "family.shopping-proposal/v2"})

MEAL_TYPES = frozenset({"déjeuner", "dîner"})
INVENTORY_STATUSES = frozenset({"confirmed", "estimated", "low", "out", "use_soon"})

PLANNING_TIMEZONE = "Europe/Paris"
_DAYS_IN_WEEK = 7


def current_week_start() -> date:
    """Monday of the current Paris week, the same anchor the job store uses."""
    today = datetime.now(ZoneInfo(PLANNING_TIMEZONE)).date()
    return today - timedelta(days=today.weekday())


# The parent may plan this ISO week and the three after it — four stacked 14-meal weeks.
PLANNING_HORIZON_WEEKS = 4


def _paris_today() -> date:
    return datetime.now(ZoneInfo(PLANNING_TIMEZONE)).date()


def next_plannable_week_start(
    planned_dates: Iterable[str], *, today: date | None = None
) -> date | None:
    """Monday of the first ISO week — from this one to +3 — that holds no confirmed meal.

    Returns None when every week in the horizon already has at least one meal: the
    parent must free a slot (regenerate a meal or a week) before planning more.
    """
    reference = today or _paris_today()
    monday = reference - timedelta(days=reference.weekday())
    filled = {
        parsed.isocalendar()[:2]
        for parsed in (_iso_date(value) for value in planned_dates)
        if parsed is not None
    }
    for offset in range(PLANNING_HORIZON_WEEKS):
        candidate = monday + timedelta(days=_DAYS_IN_WEEK * offset)
        if candidate.isocalendar()[:2] not in filled:
            return candidate
    return None


def week_within_planning_horizon(week_start: date, *, today: date | None = None) -> bool:
    """Whether an explicitly requested week is this ISO week or one of the next three."""
    reference = today or _paris_today()
    monday = reference - timedelta(days=reference.weekday())
    candidate = week_start - timedelta(days=week_start.weekday())
    horizon_end = monday + timedelta(days=_DAYS_IN_WEEK * (PLANNING_HORIZON_WEEKS - 1))
    return monday <= candidate <= horizon_end


def _iso_date(value: object) -> date | None:
    if not isinstance(value, str):
        return None
    try:
        return date.fromisoformat(value)
    except ValueError:
        return None


def bounded_confirmed_menu(
    confirmations: list[tuple[Proposal, str]], *, week_start: date
) -> list[dict[str, str]]:
    """Keep one entry per slot of the requested week, latest confirmation winning.

    Confirmations arrive oldest first, so a later confirmation of the same slot
    overwrites the earlier one instead of being sent as a duplicate.
    """
    week_end = week_start + timedelta(days=_DAYS_IN_WEEK - 1)
    slots: dict[tuple[str, str], dict[str, str]] = {}
    for proposal, _confirmed_by in confirmations:
        details = proposal.details
        if not isinstance(details, dict):
            continue
        recipe, menu_slot = details.get("recipe"), details.get("menu_slot")
        if not isinstance(recipe, dict) or not isinstance(menu_slot, dict):
            continue

        day = _iso_date(menu_slot.get("date"))
        meal_type = menu_slot.get("meal_type")
        name = recipe.get("name")
        if day is None or not (week_start <= day <= week_end):
            continue
        if meal_type not in MEAL_TYPES or not isinstance(name, str) or not name.strip():
            continue

        iso_day = day.isoformat()
        slots[(iso_day, meal_type)] = {
            "date": iso_day,
            "meal_type": meal_type,
            "recipe_name": name.strip()[:MAX_LABEL_LENGTH],
        }
    ordered = [slots[key] for key in sorted(slots)]
    return ordered[:MAX_CONFIRMED_MENU_ENTRIES]


def bounded_inventory(items: list[dict[str, object]]) -> list[dict[str, str | None]]:
    """Project the stock rows onto the three fields the private contract accepts."""
    bounded: list[dict[str, str | None]] = []
    for item in items:
        label, status = item.get("label"), item.get("availability")
        if not isinstance(label, str) or not label.strip():
            continue
        if status not in INVENTORY_STATUSES:
            continue
        quantity_text = item.get("quantity_text")
        bounded.append(
            {
                "label": label.strip()[:MAX_LABEL_LENGTH],
                "quantity_text": quantity_text[:MAX_QUANTITY_TEXT_LENGTH]
                if isinstance(quantity_text, str)
                else None,
                "status": status,
            }
        )
        if len(bounded) == MAX_INVENTORY_ITEMS:
            break
    return bounded


def bounded_excluded_recipe_names(
    proposals: list[Proposal], *, week_start: date
) -> list[str]:
    """Name the dishes already put to the parent for that week, so a regeneration differs.

    Only names travel. Why a plan was set aside, when, or by whom is family reasoning
    that has no place in the private planning contract.
    """
    week_end = week_start + timedelta(days=_DAYS_IN_WEEK - 1)
    names: dict[str, None] = {}
    for proposal in proposals:
        details = proposal.details
        if not isinstance(details, dict) or details.get("contract") not in WEEKLY_PLAN_CONTRACTS:
            continue
        meal_plan = details.get("meal_plan")
        if not isinstance(meal_plan, list):
            continue
        for entry in meal_plan:
            if not isinstance(entry, dict):
                continue
            day = _iso_date(entry.get("date"))
            name = entry.get("recipe_name")
            if day is None or not (week_start <= day <= week_end):
                continue
            if not isinstance(name, str) or not name.strip():
                continue
            names[name.strip()[:MAX_LABEL_LENGTH]] = None
            if len(names) == MAX_EXCLUDED_RECIPE_NAMES:
                return list(names)
    return list(names)
