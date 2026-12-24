import os
from collections.abc import Iterable, Mapping
from urllib.error import HTTPError, URLError
from uuid import uuid4

from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException
from pydantic import BaseModel, Field

from gaston.api.proposals import inventory_store
from gaston.domain.intents import Proposal
from gaston.domain.principals import ParentPrincipal
from gaston.domain.shopping import (
    SHOPPING_PROPOSAL_CONTRACT_V1,
    SHOPPING_PROPOSAL_CONTRACT_V2,
    ShoppingListProposal,
)
from gaston.domain.shopping_gap import needs_from_meal_plan, reconcile_weekly_items
from gaston.security.dependencies import require_parent
from gaston.services.family_context import (
    MAX_INVENTORY_ITEMS,
    bounded_confirmed_menu,
    current_week_start,
)
from gaston.services.notifications import dispatch_pending_validation
from gaston.services.proposals import proposal_store
from gaston.services.reasoning import GastonReasoningClient, HermesSettings

router = APIRouter(prefix="/conversations", tags=["family"], dependencies=[Depends(require_parent)])


class ConversationMessage(BaseModel):
    message: str = Field(min_length=1, max_length=4000)


class ConversationReply(BaseModel):
    kind: str
    message: str
    proposal: Proposal | None = None
    suggested_domains: list[str] = Field(default_factory=list)
    understood: list[str] = Field(default_factory=list)
    """What Gaston read in the parent's own words, shown before anything is confirmed."""


@router.post("/{conversation_id}/messages", response_model=ConversationReply)
def send_conversation_message(
    conversation_id: str,
    body: ConversationMessage,
    background_tasks: BackgroundTasks,
    parent: ParentPrincipal = Depends(require_parent),
) -> ConversationReply:
    client = GastonReasoningClient(settings=HermesSettings.from_environment(os.environ))
    requested_output = _requested_output(body.message)
    try:
        response = client.respond_to_conversation(
            conversation_id=conversation_id,
            message=body.message,
            context={
                "allowed_domains": ["meals", "stocks", "shopping"],
                **({"requested_output": requested_output} if requested_output is not None else {}),
                "family_state": {
                    "inventory": inventory_store.list_recipe_stock()[:MAX_INVENTORY_ITEMS],
                    "confirmed_menu": _confirmed_menu_summary(),
                },
            },
        )
    except (RuntimeError, HTTPError, URLError, TimeoutError, OSError) as error:
        raise HTTPException(status_code=503, detail="Gaston conversation is unavailable") from error

    if response["kind"] == "answer":
        return ConversationReply(
            kind="answer",
            message=str(response["message"]),
            suggested_domains=list(response.get("suggested_domains", [])),
            understood=list(response.get("understood", [])),
        )

    proposed_details = response.get("proposal")
    if not isinstance(proposed_details, dict):
        raise HTTPException(status_code=502, detail="Gaston proposal is invalid")
    try:
        proposed_details = _validate_conversation_proposal(
            proposed_details,
            requested_output=requested_output,
            stock=inventory_store.list_recipe_stock(),
        )
    except ValueError as error:
        detail = "Gaston shopping proposal is invalid" if requested_output is not None else "Gaston proposal is invalid"
        raise HTTPException(status_code=502, detail=detail) from error
    proposal = proposal_store.save(
        Proposal(
            proposal_id=str(uuid4()),
            status="pending_confirmation",
            effect="Retenir la proposition de Gaston pour examen parental",
            durable_change_applied=False,
            details=proposed_details,
            owner_parent_id=parent.parent_id,
        )
    )
    dispatch_pending_validation(proposal, background_tasks)
    return ConversationReply(
        kind="proposal",
        message=str(response["message"]),
        proposal=proposal,
        suggested_domains=list(response.get("suggested_domains", [])),
        understood=list(response.get("understood", [])),
    )



def _validate_conversation_proposal(
    details: dict[str, object],
    *,
    requested_output: str | None,
    stock: Iterable[Mapping[str, object]] | None = None,
) -> dict[str, object]:
    """Keep only proposal shapes that have a real parent-facing renderer/effect.

    With `stock`, a shopping list is reconciled against it: held items are dropped and the
    planned meals' missing ingredients are added (see `app.domain.shopping_gap`).
    """
    if requested_output in {"shopping_list", "weekly_meal_plan_with_shopping_list"}:
        if details.get("type") != "shopping_list":
            raise ValueError("shopping request requires a shopping_list proposal")
        if details.get("contract") not in {SHOPPING_PROPOSAL_CONTRACT_V1, SHOPPING_PROPOSAL_CONTRACT_V2}:
            raise ValueError("shopping request requires a supported shopping proposal contract")
        shopping = ShoppingListProposal.model_validate(details)
        if requested_output == "weekly_meal_plan_with_shopping_list" and shopping.meal_plan is None:
            raise ValueError("weekly meal plan requires exactly 14 meals")
        if stock is not None:
            shopping.items = reconcile_weekly_items(
                shopping.items,
                needs_from_meal_plan([meal.model_dump() for meal in shopping.meal_plan or []]),
                stock,
            )
        return shopping.model_dump(exclude_none=True)
    if details.get("type") in {"report_stock", "report_stock_batch", "receipt_purchase_batch"}:
        return details
    if isinstance(details.get("recipe"), dict):
        return details
    raise ValueError("unsupported proposal details")


def _is_displayable_pending_proposal(details: object) -> bool:
    if not isinstance(details, dict):
        return False
    return details.get("type") in {"shopping_list", "report_stock", "report_stock_batch", "receipt_purchase_batch"} or isinstance(details.get("recipe"), dict)

def _requested_output(message: str) -> str | None:
    normalized = message.casefold()
    if "planifie" in normalized and "semaine" in normalized:
        return "weekly_meal_plan_with_shopping_list"
    if "liste de courses" in normalized or "fais les courses" in normalized:
        return "shopping_list"
    return None

def _confirmed_menu_summary() -> list[dict[str, str]]:
    """Only titles and placements are useful to shopping reasoning; never send full proposals.

    Bounded to the current week: the family's whole confirmation history grows without
    limit, and past weeks tell the reasoner nothing about what to shop for now.
    """
    return bounded_confirmed_menu(
        proposal_store.list_confirmations(), week_start=current_week_start()
    )
