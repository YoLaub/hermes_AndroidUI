from datetime import datetime
from zoneinfo import ZoneInfo

import pytest
from gaston.domain.confirmations import MenuSlotSelection
from gaston.domain.intents import Proposal
from gaston.services.proposals import SQLiteProposalStore


def test_menu_slot_selection_accepts_today_through_next_six_days_in_paris() -> None:
    now = datetime(2026, 8, 31, 10, 0, tzinfo=ZoneInfo("Europe/Paris"))
    assert MenuSlotSelection(date="2026-09-06", meal_type="dîner", timezone="Europe/Paris").validate_for_week(now=now).date == "2026-09-06"


def test_menu_slot_selection_rejects_a_date_outside_current_week_window() -> None:
    now = datetime(2026, 8, 31, 10, 0, tzinfo=ZoneInfo("Europe/Paris"))
    with pytest.raises(ValueError, match="next 7 days"):
        MenuSlotSelection(date="2026-09-07", meal_type="dîner", timezone="Europe/Paris").validate_for_week(now=now)


def test_pending_menu_proposal_can_be_replaced_with_parent_selected_slot(tmp_path) -> None:
    store = SQLiteProposalStore(tmp_path / "state.db")
    pending = Proposal(proposal_id="menu-1", status="pending_confirmation", effect="Ajouter au menu", durable_change_applied=False, owner_parent_id="parent", details={"recipe": {"name": "Riz"}, "menu_slot": {"date": "2026-08-31", "meal_type": "dîner", "timezone": "Europe/Paris"}})
    store.save(pending)
    selected = store.replace_menu_slot_for_parent("menu-1", parent_id="parent", menu_slot={"date": "2026-09-02", "meal_type": "déjeuner", "timezone": "Europe/Paris"})
    assert selected is not None
    assert selected.details["menu_slot"] == {"date": "2026-09-02", "meal_type": "déjeuner", "timezone": "Europe/Paris"}
