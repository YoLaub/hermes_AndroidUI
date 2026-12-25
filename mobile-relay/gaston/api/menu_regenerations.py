"""Ask Gaston for another idea for one meal, without touching the rest of the week.

Regenerating a whole week is a durable job; regenerating one slot is a single
question, so it answers in the request. What comes back is a proposal like any
other: the confirmed menu only changes once the parent confirms it.
"""

import logging
import os
from datetime import date, datetime
from urllib.error import HTTPError, URLError
from uuid import uuid4
from zoneinfo import ZoneInfo

from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException, status
from pydantic import ConfigDict, Field

from gaston.api.proposals import add_missing_to_shopping_list, inventory_store
from gaston.api.recipe_book import recipe_book_store
from gaston.api.today import menu_for_family
from gaston.domain.confirmations import AppliedGesture
from gaston.domain.intents import Proposal
from gaston.domain.menu_effects import ConfirmedMenuEntry
from gaston.domain.menu_slots import MenuSlotRef
from gaston.domain.principals import ParentPrincipal
from gaston.domain.today import RecipeTechnicalSheet
from gaston.security.dependencies import require_parent
from gaston.services.family_context import (
    MAX_INVENTORY_ITEMS,
    bounded_excluded_recipe_names,
)
from gaston.services.family_state import family_state_store
from gaston.services.gestures import new_change_id
from gaston.services.notifications import dispatch_pending_validation
from gaston.services.proposals import proposal_store
from gaston.services.reasoning import GastonReasoningClient, HermesSettings

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/menu", tags=["family"], dependencies=[Depends(require_parent)])

_MESSAGE = "Propose-moi une autre idée pour ce repas."


def _reasoning_client() -> GastonReasoningClient:
    return GastonReasoningClient(settings=HermesSettings.from_environment(os.environ))


def _reject_if_past(target_date: str) -> None:
    """A day already lived is a record, not a plan: neither Gaston nor the book
    proposes a replacement for it."""
    today = datetime.now(ZoneInfo("Europe/Paris")).date()
    if date.fromisoformat(target_date) < today:
        raise HTTPException(status_code=409, detail="menu slot date has already passed")


@router.post("/regenerations", response_model=Proposal, status_code=status.HTTP_201_CREATED)
def regenerate_one_meal(
    body: MenuSlotRef,
    background_tasks: BackgroundTasks,
    parent: ParentPrincipal = Depends(require_parent),
) -> Proposal:
    """Return one pending recipe proposal for the slot, avoiding the dishes already shown."""
    view, _slot_to_plan, slots = menu_for_family()
    if body.key not in slots:
        raise HTTPException(status_code=404, detail="menu slot not found")
    _reject_if_past(body.date)

    try:
        response = _reasoning_client().respond_to_conversation(
            conversation_id=str(uuid4()),
            message=_MESSAGE,
            context={
                "allowed_domains": ["meals"],
                "requested_output": "single_meal",
                "menu_slot": {"date": body.date, "meal_type": body.meal_type},
                "excluded_recipe_names": _already_shown(view=view),
                "family_state": {
                    "inventory": inventory_store.list_recipe_stock()[:MAX_INVENTORY_ITEMS],
                },
            },
        )
    except (RuntimeError, HTTPError, URLError, TimeoutError, OSError) as error:
        raise HTTPException(status_code=503, detail="Gaston meal regeneration is unavailable") from error

    details = _validated_recipe_proposal(response, slot=body)
    saved = proposal_store.save(
        Proposal(
            proposal_id=str(uuid4()),
            status="pending_confirmation",
            effect="Retenir la proposition de Gaston pour examen parental",
            durable_change_applied=False,
            details=details,
            owner_parent_id=parent.parent_id,
        )
    )
    dispatch_pending_validation(saved, background_tasks)
    return saved


class BookSwapRequest(MenuSlotRef):
    """A parent picking one of our own recipes instead of Gaston's for one slot."""

    model_config = ConfigDict(extra="forbid")

    recipe_id: str = Field(min_length=1, max_length=64)


@router.post("/book-swaps", response_model=AppliedGesture, status_code=status.HTTP_201_CREATED)
def swap_meal_with_book_recipe(
    body: BookSwapRequest,
    parent: ParentPrincipal = Depends(require_parent),
) -> AppliedGesture:
    """Trade the slot for a recipe from our own book. Never calls Gaston: the recipe
    is already complete, so there is nothing to reason about. The parent chose it themselves,
    so it is on the menu at once; what it lacks goes on the shopping list; both can be undone."""
    _view, _slot_to_plan, slots = menu_for_family()
    if body.key not in slots:
        raise HTTPException(status_code=404, detail="menu slot not found")
    _reject_if_past(body.date)

    entry = recipe_book_store.get(body.recipe_id)
    if entry is None:
        raise HTTPException(status_code=404, detail="recipe not found")

    recipe = entry.to_recipe_dict()
    if RecipeTechnicalSheet.from_confirmed_recipe(recipe) is None:
        logger.warning("event=book_swap_rejected reason=incomplete_technical_sheet")
        raise HTTPException(status_code=502, detail="book recipe has no usable technical sheet")

    change_id = new_change_id(parent.parent_id)
    decided = Proposal(
        proposal_id=str(uuid4()),
        status="pending_confirmation",
        effect="Mettre une recette du book au menu",
        durable_change_applied=False,
        details={
            "recipe": recipe,
            "menu_slot": {"date": body.date, "meal_type": body.meal_type, "timezone": "Europe/Paris"},
        },
        owner_parent_id=parent.parent_id,
    )
    ConfirmedMenuEntry.from_proposal(decided)  # the same check a confirmed proposal goes through
    proposal_store.save_confirmed(decided, change_id=change_id)
    family_state_store.bump("menu")
    shopping_added = add_missing_to_shopping_list(decided, parent_id=parent.parent_id, change_id=change_id)
    return AppliedGesture(
        proposal_id=decided.proposal_id,
        status="confirmed",
        confirmed_by=parent.parent_id,
        effect=decided.effect,
        details={**decided.details, "shopping_added": shopping_added} if shopping_added else decided.details,
        durable_change_applied=True,
        change_id=change_id,
    )


def _already_shown(*, view) -> list[str]:
    """Every dish of the current week, plus those of any plan already proposed for it.

    Both count: a parent asking for another idea wants something other than what is
    on the menu now and other than what they turned down earlier.
    """
    week_dates = sorted({meal.date for meal in view.week_meals})
    names: dict[str, None] = {meal.recipe_name: None for meal in view.week_meals}
    if week_dates:
        confirmations = proposal_store.list_confirmations()
        already_seen = [proposal for proposal, _confirmed_by in confirmations]
        already_seen += proposal_store.list_pending()
        for name in bounded_excluded_recipe_names(already_seen, week_start=date.fromisoformat(week_dates[0])):
            names[name] = None
    return list(names)


# A refused answer must stay explainable from the logs alone, so each rejection has a
# code. Only the code is logged: the recipe and the family content never are.
_REJECTION_DETAIL = {
    "not_a_proposal": "Gaston did not propose a recipe",
    "not_a_slotted_recipe": "Gaston proposal is invalid",
    "unnamed_recipe": "Gaston proposal is invalid",
    "slot_mismatch": "Gaston proposed a recipe for another slot",
    "incomplete_technical_sheet": "Gaston recipe has no usable technical sheet",
}


def _validated_recipe_proposal(response: object, *, slot: MenuSlotRef) -> dict[str, object]:
    """A narrative answer or a recipe for another slot is a failure, never a proposal."""
    details = response.get("proposal") if isinstance(response, dict) else None
    reason = _rejection_reason(response, details, slot=slot)
    if reason is not None:
        logger.warning("event=meal_regeneration_rejected reason=%s", reason)
        raise HTTPException(status_code=502, detail=_REJECTION_DETAIL[reason])
    return details  # type: ignore[return-value]


def _rejection_reason(response: object, details: object, *, slot: MenuSlotRef) -> str | None:
    if not isinstance(response, dict) or response.get("kind") != "proposal":
        return "not_a_proposal"
    if not isinstance(details, dict):
        return "not_a_slotted_recipe"
    recipe, menu_slot = details.get("recipe"), details.get("menu_slot")
    if not isinstance(recipe, dict) or not isinstance(menu_slot, dict):
        return "not_a_slotted_recipe"
    name = recipe.get("name")
    if not isinstance(name, str) or not name.strip():
        return "unnamed_recipe"
    if (menu_slot.get("date"), menu_slot.get("meal_type")) != slot.key:
        return "slot_mismatch"
    # The very function /api/gaston/today uses: if it cannot build the sheet there, the parent
    # would confirm a meal whose card renders blank. Refusing is the honest outcome.
    if RecipeTechnicalSheet.from_confirmed_recipe(recipe) is None:
        return "incomplete_technical_sheet"
    return None
