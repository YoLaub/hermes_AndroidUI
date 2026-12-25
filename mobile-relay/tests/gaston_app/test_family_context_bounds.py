"""The family context sent to gaston-internal must respect the private weekly contract.

Every bound asserted here mirrors `docs/internal-gaston-contract.md`. Breaking one of
them makes gaston-internal answer 422 and the parent's weekly job fail.
"""

from datetime import date

from gaston.domain.intents import Proposal
from gaston.services.family_context import (
    MAX_CONFIRMED_MENU_ENTRIES,
    MAX_INVENTORY_ITEMS,
    MAX_LABEL_LENGTH,
    MAX_QUANTITY_TEXT_LENGTH,
    bounded_confirmed_menu,
    bounded_inventory,
)


def _menu_confirmation(*, day: str, meal_type: str = "déjeuner", name: str = "Gratin") -> tuple[Proposal, str]:
    proposal = Proposal(
        proposal_id=f"{day}-{meal_type}",
        status="pending_confirmation",
        effect="Retenir la proposition de Gaston pour examen parental",
        durable_change_applied=False,
        details={"recipe": {"name": name}, "menu_slot": {"date": day, "meal_type": meal_type}},
        owner_parent_id="parent-a",
    )
    return proposal, "parent-a"


def test_confirmed_menu_keeps_only_the_requested_week() -> None:
    confirmations = [
        _menu_confirmation(day="2026-08-24"),  # previous week
        _menu_confirmation(day="2026-08-31"),  # Monday of the requested week
        _menu_confirmation(day="2026-09-06", meal_type="dîner"),  # Sunday of the requested week
        _menu_confirmation(day="2026-09-07"),  # next week
    ]

    summary = bounded_confirmed_menu(confirmations, week_start=date(2026, 8, 31))

    assert [entry["date"] for entry in summary] == ["2026-08-31", "2026-09-06"]


def test_confirmed_menu_never_exceeds_the_contract_limit() -> None:
    """A whole history of confirmations used to be sent, which 422s past 14 entries."""
    confirmations = [
        _menu_confirmation(day=f"2026-08-{day:02}", meal_type=meal, name=f"Repas {day} {meal}")
        for day in range(24, 31)
        for meal in ("déjeuner", "dîner")
    ] + [
        _menu_confirmation(day=f"2026-09-{day:02}", meal_type=meal, name=f"Repas {day} {meal}")
        for day in range(1, 7)
        for meal in ("déjeuner", "dîner")
    ]
    assert len(confirmations) > MAX_CONFIRMED_MENU_ENTRIES

    summary = bounded_confirmed_menu(confirmations, week_start=date(2026, 8, 31))

    assert len(summary) <= MAX_CONFIRMED_MENU_ENTRIES


def test_confirmed_menu_drops_entries_the_private_contract_would_reject() -> None:
    confirmations = [
        _menu_confirmation(day="2026-08-31", meal_type="diner"),  # missing circumflex
        _menu_confirmation(day="2026-08-31", meal_type="brunch"),
        _menu_confirmation(day="31/08/2026"),  # not ISO 8601
        _menu_confirmation(day="2026-08-31", meal_type="dîner", name="   "),
        _menu_confirmation(day="2026-08-31", meal_type="déjeuner", name="Gratin"),
    ]

    summary = bounded_confirmed_menu(confirmations, week_start=date(2026, 8, 31))

    assert summary == [{"date": "2026-08-31", "meal_type": "déjeuner", "recipe_name": "Gratin"}]


def test_confirmed_menu_keeps_the_latest_confirmation_of_a_slot() -> None:
    """Confirmations arrive oldest first; a re-confirmed slot must not be sent twice."""
    confirmations = [
        _menu_confirmation(day="2026-08-31", name="Ancien plat"),
        _menu_confirmation(day="2026-08-31", name="Nouveau plat"),
    ]

    summary = bounded_confirmed_menu(confirmations, week_start=date(2026, 8, 31))

    assert summary == [{"date": "2026-08-31", "meal_type": "déjeuner", "recipe_name": "Nouveau plat"}]


def test_confirmed_menu_truncates_an_overlong_recipe_name() -> None:
    confirmations = [_menu_confirmation(day="2026-08-31", name="x" * (MAX_LABEL_LENGTH + 50))]

    summary = bounded_confirmed_menu(confirmations, week_start=date(2026, 8, 31))

    assert len(summary[0]["recipe_name"]) == MAX_LABEL_LENGTH


def test_bounded_inventory_emits_only_the_three_contract_fields() -> None:
    items = [{"label": "lait", "location": "frigo", "availability": "low", "confidence": "confirmed", "quantity_text": "1 L"}]

    assert bounded_inventory(items) == [{"label": "lait", "quantity_text": "1 L", "status": "low"}]


def test_bounded_inventory_drops_blank_labels_and_unknown_statuses() -> None:
    items = [
        {"label": "  ", "availability": "confirmed", "quantity_text": None},
        {"label": "riz", "availability": "unknown_status", "quantity_text": None},
        {"label": "pâtes", "availability": "use_soon", "quantity_text": None},
    ]

    assert bounded_inventory(items) == [{"label": "pâtes", "quantity_text": None, "status": "use_soon"}]


def test_bounded_inventory_respects_the_contract_length_limits() -> None:
    items = [
        {"label": "x" * (MAX_LABEL_LENGTH + 50), "availability": "confirmed", "quantity_text": "y" * (MAX_QUANTITY_TEXT_LENGTH + 50)}
    ] * (MAX_INVENTORY_ITEMS + 20)

    bounded = bounded_inventory(items)

    assert len(bounded) == MAX_INVENTORY_ITEMS
    assert len(bounded[0]["label"]) == MAX_LABEL_LENGTH
    assert len(bounded[0]["quantity_text"]) == MAX_QUANTITY_TEXT_LENGTH
