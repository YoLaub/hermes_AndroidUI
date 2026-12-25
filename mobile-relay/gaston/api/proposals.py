import logging
import sqlite3
from datetime import UTC, datetime
from typing import Annotated, Literal

from fastapi import APIRouter, Depends, Header, HTTPException, status
from pydantic import BaseModel, ConfigDict, Field, field_validator

from gaston.domain.confirmations import ConfirmationRequest, ConfirmationResult
from gaston.domain.intents import GASTON_HIMSELF, Proposal, ReportStockBatchPayload, ReportStockPayload
from gaston.domain.inventory import (
    InventoryItemCreate,
    InventoryItemUpdate,
    InventoryItemView,
    InventoryItemWritten,
    InventoryView,
    StockObservation,
    canonicalize_item_name,
)
from gaston.domain.menu_effects import ConfirmedMenuEntry
from gaston.domain.menu_slots import MenuSwapRequest
from gaston.domain.principals import ParentPrincipal
from gaston.domain.receipts import receipt_effect
from gaston.domain.shopping import (
    SHOPPING_PROPOSAL_CONTRACT_V1,
    ShoppingListItemDraft,
    ShoppingListProposal,
)
from gaston.domain.shopping_aisles import home_location
from gaston.domain.shopping_gap import (
    missing_for_recipes,
    needs_from_recipe,
    without_already_listed,
)
from gaston.security.dependencies import require_parent
from gaston.services.family_state import family_state_store
from gaston.services.gestures import new_change_id
from gaston.services.idempotency import idempotency_store
from gaston.services.inventory import (
    InventoryItemConflict,
    SQLiteInventoryStore,
    StoredInventoryObservation,
)
from gaston.services.lazy import LazyStore
from gaston.services.locks import idempotent, lock_for
from gaston.services.proposals import MealPlanSlotNotFound, proposal_store
from gaston.services.shopping_lists import SQLiteShoppingListStore

logger = logging.getLogger(__name__)


class ProposalUnusable(RuntimeError):
    """The proposal does not hold what its effect needs; nothing was written."""


shopping_list_store = LazyStore(SQLiteShoppingListStore)

router = APIRouter(prefix="", tags=["family"], dependencies=[Depends(require_parent)])
# Kept at module scope so route integration tests can inject an isolated store.
inventory_store = LazyStore(SQLiteInventoryStore)


class ShortageReport(BaseModel):
    model_config = ConfigDict(extra="forbid", str_strip_whitespace=True)

    label: str = Field(min_length=1, max_length=160)
    status: Literal["out", "low"] = "out"

    @field_validator("label")
    @classmethod
    def label_must_name_an_article(cls, value: str) -> str:
        canonicalize_item_name(value)
        return value


class ShortageReported(BaseModel):
    change_id: str


def _written(observation: StoredInventoryObservation, change_id: str) -> InventoryItemWritten:
    return InventoryItemWritten(**_inventory_item_view(observation).model_dump(), change_id=change_id)


def _inventory_item_view(observation: StoredInventoryObservation) -> InventoryItemView:
    return InventoryItemView(
        item_id=observation.item_id,
        label=observation.canonical_name,
        location=observation.location,
        status=observation.availability,
        quantity_text=observation.quantity_text,
        observed_at=observation.observed_at.isoformat(),
        source=observation.source,
    )


@router.get("/inventory", response_model=InventoryView)
def get_inventory(
    _parent: ParentPrincipal = Depends(require_parent),
) -> InventoryView:
    """The family's minimal confirmed/estimated stock observations (shared by both parents)."""
    return InventoryView(
        items=[
            _inventory_item_view(observation)
            for observation in inventory_store.list_active()
        ]
    )


@router.post("/inventory", response_model=InventoryItemWritten, status_code=201)
def create_inventory_item(
    body: InventoryItemCreate,
    parent: ParentPrincipal = Depends(require_parent),
) -> InventoryItemWritten:
    """Record one stock fact the parent states directly.

    A parent is the authority on their own stock, so this is a direct write and
    not a proposal. Re-stating an item already held at that location replaces it.
    """
    change_id = new_change_id(parent.parent_id)
    observation = inventory_store.record(
        StockObservation(
            canonical_name=body.label,
            location=body.location,
            status=body.status,
            quantity_text=body.quantity_text,
            confidence=1.0,
            source="parent_report",
        ),
        owner_parent_id=parent.parent_id,
        observed_at=datetime.now(UTC),
        change_id=change_id,
    )
    family_state_store.bump("inventory")
    return _written(observation, change_id)


@router.post("/inventory/shortages", response_model=ShortageReported, status_code=201)
def report_shortage(
    body: ShortageReport,
    parent: ParentPrincipal = Depends(require_parent),
    idempotency_key: Annotated[str | None, Header(alias="Idempotency-Key")] = None,
) -> ShortageReported:
    """A parent says an item is missing: a fact, so it applies at once, and the item goes on the shopping list.

    May be sent late by the offline queue: the same Idempotency-Key never applies twice.
    """
    change_id = new_change_id(parent.parent_id, idempotency_key)
    with idempotent(parent.parent_id, idempotency_key):
        if idempotency_key and idempotency_store.was_seen(idempotency_key=idempotency_key, parent_id=parent.parent_id):
            return ShortageReported(change_id=change_id)
        known = inventory_store.find(body.label)
        inventory_store.record(
            StockObservation(
                canonical_name=known.canonical_name if known else body.label,
                location=known.location if known else home_location(body.label),
                status=body.status,
                quantity_text=known.quantity_text if known and body.status == "low" else None,
                confidence=1.0,
                source="parent_report",
            ),
            owner_parent_id=parent.parent_id,
            observed_at=datetime.now(UTC),
            change_id=change_id,
        )
        active = shopping_list_store.get_active()
        waiting = [item.label for item in active.items if not item.checked] if active else []
        if without_already_listed([ShoppingListItemDraft(label=body.label)], waiting):
            shopping_list_store.add_direct_item(
                actor_parent_id=parent.parent_id, label=body.label, change_id=change_id, optional=True
            )
        if idempotency_key:
            idempotency_store.remember(idempotency_key=idempotency_key, parent_id=parent.parent_id, kind="shortage")
    family_state_store.bump("inventory")
    family_state_store.bump("shopping_list")
    return ShortageReported(change_id=change_id)


@router.patch("/inventory/{item_id}", response_model=InventoryItemWritten)
def update_inventory_item(
    item_id: str,
    body: InventoryItemUpdate,
    parent: ParentPrincipal = Depends(require_parent),
) -> InventoryItemWritten:
    """Apply a parent's partial edit to any item in the shared family stock."""
    change_id = new_change_id(parent.parent_id)
    try:
        updated = inventory_store.update_item(
            item_id=item_id,
            actor_parent_id=parent.parent_id,
            label=body.label,
            location=body.location,
            status=body.status,
            quantity_text=body.quantity_text,
            clear_quantity_text="quantity_text" in body.model_fields_set and body.quantity_text is None,
            change_id=change_id,
        )
    except InventoryItemConflict:
        raise HTTPException(status_code=409, detail="inventory item already exists at this location") from None
    if updated is None:
        raise HTTPException(status_code=404, detail="inventory item not found")
    family_state_store.bump("inventory")
    return _written(updated, change_id)


@router.delete("/inventory/{item_id}")
def delete_inventory_item(
    item_id: str,
    parent: ParentPrincipal = Depends(require_parent),
) -> dict[str, str]:
    """Remove one observation from the shared family stock; the answer names the change to undo."""
    change_id = new_change_id(parent.parent_id)
    if not inventory_store.delete_item(item_id=item_id, actor_parent_id=parent.parent_id, change_id=change_id):
        raise HTTPException(status_code=404, detail="inventory item not found")
    family_state_store.bump("inventory")
    return {"change_id": change_id}


@router.get("/proposals", response_model=list[Proposal])
def list_pending_proposals(
    _parent: ParentPrincipal = Depends(require_parent),
) -> list[Proposal]:
    return [
        proposal
        for proposal in proposal_store.list_pending()
        if _is_displayable_pending_proposal(proposal)
    ]


@router.get("/confirmations", response_model=list[ConfirmationResult])
def list_confirmations(
    _parent: ParentPrincipal = Depends(require_parent),
) -> list[ConfirmationResult]:
    return [
        ConfirmationResult(
            proposal_id=proposal.proposal_id,
            status="confirmed",
            confirmed_by=confirmed_by,
            effect=proposal.effect,
            details=proposal.details,
        )
        for proposal, confirmed_by in proposal_store.list_confirmations()
    ]


@router.get("/proposals/{proposal_id}", response_model=Proposal)
def get_proposal(
    proposal_id: str,
    _parent: ParentPrincipal = Depends(require_parent),
) -> Proposal:
    proposal = proposal_store.get(proposal_id)
    if proposal is None:
        raise HTTPException(status_code=404, detail="proposal not found")
    return proposal


@router.post("/proposals/{proposal_id}/meal-plan-swaps", response_model=Proposal)
def swap_meal_plan_slots(
    proposal_id: str,
    body: MenuSwapRequest,
    _parent: ParentPrincipal = Depends(require_parent),
) -> Proposal:
    """Exchange two slots of a still-pending weekly-plan proposal's own draft,
    before it is confirmed — see app-gaston-hermes/SPEC-gaston-hermes.md §5, "Échanger
    deux repas d'un plan hebdomadaire en attente". This mutates the draft in
    place; it never creates a derived proposal, and nothing durable changes
    until `POST /api/gaston/proposals/{proposal_id}/confirm` is called afterwards —
    confirming then writes exactly this swapped order.

    A same-slot swap is already rejected by `MenuSwapRequest`'s own validation
    (`422`, raised before this handler runs).
    """
    try:
        updated = proposal_store.swap_meal_plan_slots(proposal_id, first=body.first.key, second=body.second.key)
    except MealPlanSlotNotFound as error:
        raise HTTPException(status_code=404, detail=str(error)) from error
    if updated is None:
        if proposal_store.get(proposal_id) is None:
            raise HTTPException(status_code=404, detail="proposal not found")
        raise HTTPException(status_code=409, detail="proposal is no longer pending confirmation")
    return updated


@router.post("/proposals/{proposal_id}/confirm", response_model=ConfirmationResult)
def confirm_proposal(
    proposal_id: str,
    request: ConfirmationRequest | None = None,
    parent: ParentPrincipal = Depends(require_parent),
) -> ConfirmationResult:
    # The durable effect runs before the confirmation is recorded (so a failed write can be
    # retried). The lock keeps a rejection, or a second confirmation, from slipping in between:
    # otherwise the effect could be applied for a proposal that ends up rejected.
    with lock_for("proposal", proposal_id):
        return _confirm_proposal_locked(proposal_id, request, parent)


def _confirm_proposal_locked(
    proposal_id: str, request: ConfirmationRequest | None, parent: ParentPrincipal
) -> ConfirmationResult:
    if request is not None and request.menu_slot is not None:
        try:
            selection = request.menu_slot.validate_for_week()
        except ValueError as error:
            raise HTTPException(status_code=422, detail="menu slot is outside the current week") from error
        pending = proposal_store.replace_menu_slot(proposal_id, menu_slot=selection.model_dump())
    else:
        pending = proposal_store.get(proposal_id)
    if pending is None:
        raise HTTPException(status_code=404, detail="proposal not found")
    if proposal_id not in {proposal.proposal_id for proposal in proposal_store.list_pending()}:
        raise HTTPException(status_code=409, detail="proposal has already been confirmed")
    if request is not None and request.kept_items is not None:
        pending = _with_kept_items(pending, request.kept_items)
    try:
        durable_change_applied = _apply_durable_effect(pending, parent_id=parent.parent_id)
    except ValueError as error:
        raise HTTPException(status_code=409, detail=str(error)) from error
    except ProposalUnusable as error:
        detail = "family stock is unavailable" if _is_stock_proposal(pending) else "family menu is unavailable"
        raise HTTPException(status_code=503, detail=detail) from error
    except (sqlite3.Error, OSError) as error:
        if _is_stock_proposal(pending):
            raise HTTPException(status_code=503, detail="family stock is unavailable") from error
        raise
    shopping_added = add_missing_to_shopping_list(pending, parent_id=parent.parent_id) if durable_change_applied else []
    try:
        proposal = proposal_store.confirm_by(proposal_id, confirmed_by=parent.parent_id, as_applied=pending)
    except ValueError as error:
        raise HTTPException(status_code=409, detail=str(error)) from error
    except (sqlite3.Error, OSError) as error:
        detail = "family stock is unavailable" if _is_stock_proposal(pending) else "family menu is unavailable"
        raise HTTPException(status_code=503, detail=detail) from error
    if proposal is None:
        raise HTTPException(status_code=404, detail="proposal not found")
    family_state_store.bump("proposals")
    family_state_store.bump(_family_state_domain_for(pending))
    return ConfirmationResult(
        proposal_id=proposal.proposal_id,
        status="confirmed",
        confirmed_by=parent.parent_id,
        effect=proposal.effect,
        details={**proposal.details, "shopping_added": shopping_added} if shopping_added else proposal.details,
        durable_change_applied=durable_change_applied,
    )



@router.post("/proposals/{proposal_id}/reject", status_code=status.HTTP_204_NO_CONTENT)
def reject_proposal(
    proposal_id: str,
    parent: ParentPrincipal = Depends(require_parent),
) -> None:
    """Dismiss a pending proposal — Gaston's or ours (a book swap) — without ever
    applying its durable effect. The family queue is shared: either parent can
    reject what either parent saw."""
    with lock_for("proposal", proposal_id):
        proposal = proposal_store.get(proposal_id)
        if proposal is None:
            raise HTTPException(status_code=404, detail="proposal not found")
        try:
            rejected = proposal_store.reject_by(proposal_id, rejected_by=parent.parent_id)
        except ValueError as error:
            raise HTTPException(status_code=409, detail=str(error)) from error
        if rejected is None:
            raise HTTPException(status_code=404, detail="proposal not found")
    family_state_store.bump("proposals")


def _is_displayable_pending_proposal(proposal: Proposal) -> bool:
    details = proposal.details
    if details.get("type") in {"shopping_list", "report_stock", "report_stock_batch", "receipt_purchase_batch"} or isinstance(details.get("recipe"), dict):
        return True
    # Legacy direct stock drafts have their own explicit parent-facing effect.
    return proposal.effect != "Retenir la proposition de Gaston pour examen parental"


def _with_kept_items(proposal: Proposal, kept: list[int]) -> Proposal:
    items = proposal.details.get("items")
    if proposal.details.get("type") != "receipt_purchase_batch" or not isinstance(items, list):
        raise HTTPException(status_code=422, detail="only the lines of a receipt can be selected")
    if len(set(kept)) != len(kept) or not all(0 <= index < len(items) for index in kept):
        raise HTTPException(status_code=422, detail="unknown receipt line")
    return proposal.model_copy(update={
        "details": {**proposal.details, "items": [items[index] for index in sorted(kept)]},
        "effect": receipt_effect(len(kept)),
    })


def _apply_durable_effect(proposal: Proposal, *, parent_id: str) -> bool:
    details = proposal.details
    if isinstance(details, dict) and details.get("type") == "report_stock":
        try:
            payload = ReportStockPayload.model_validate(
                {key: details[key] for key in ("label", "status", "location")}
            )
        except (KeyError, ValueError) as error:
            raise ProposalUnusable("family stock proposal is invalid") from error
        inventory_store.record(
            StockObservation(
                canonical_name=payload.label,
                location=payload.location,
                status=payload.status,
                confidence=1.0,
                source="parent_report",
            ),
            owner_parent_id=parent_id,
            observed_at=datetime.now(UTC),
        )
        return True
    if isinstance(details, dict) and details.get("type") == "report_stock_batch":
        try:
            payload = ReportStockBatchPayload.model_validate({"items": details["items"]})
        except (KeyError, ValueError) as error:
            raise ProposalUnusable("family stock batch proposal is invalid") from error
        inventory_store.record_batch(
            [
                StockObservation(
                    canonical_name=item.label,
                    location=item.location,
                    status=item.status,
                    confidence=1.0,
                    source="parent_report",
                )
                for item in payload.items
            ],
            owner_parent_id=parent_id,
            observed_at=datetime.now(UTC),
        )
        return True
    if isinstance(details, dict) and details.get("type") == "receipt_purchase_batch":
        return _apply_confirmed_receipt_purchase_effect(proposal, parent_id=parent_id)
    if isinstance(details, dict) and details.get("type") == "shopping_list":
        shopping = ShoppingListProposal.model_validate(details)
        if proposal.owner_parent_id == GASTON_HIMSELF:  # it may have waited while a parent listed the same items
            active = shopping_list_store.get_active()
            waiting = [item.label for item in active.items if not item.checked] if active else []
            shopping.items = without_already_listed(shopping.items, waiting)
            if not shopping.items:
                return True
        shopping_list_store.create_from_proposal(
            actor_parent_id=parent_id,
            proposal=shopping,
            proposal_id=proposal.proposal_id,
        )
        return True
    if not isinstance(details, dict) or "recipe" not in details or "menu_slot" not in details:
        return False
    # The menu is read from the confirmations themselves: what is left to do is refuse an incomplete recipe.
    ConfirmedMenuEntry.from_proposal(proposal)
    return True


def _apply_confirmed_receipt_purchase_effect(proposal: Proposal, *, parent_id: str) -> bool:
    try:
        from gaston.domain.receipts import ReceiptDraftProposal

        payload = ReceiptDraftProposal.model_validate({"type": proposal.details["type"], "items": proposal.details["items"]})
    except (KeyError, TypeError, ValueError) as error:
        raise ProposalUnusable("receipt purchase proposal is invalid") from error
    observed_at = datetime.now(UTC)
    inventory_store.record_batch(
        [
            StockObservation(canonical_name=known.canonical_name if known else item.label,
                             location=known.location if known else home_location(item.label), status="estimated", quantity_text=item.quantity_text,
                             confidence=item.confidence if item.confidence is not None else 0.0, source="receipt_import")
            for item, known in ((item, inventory_store.find(item.label)) for item in payload.items)
        ],
        owner_parent_id=parent_id,
        observed_at=observed_at,
    )
    inventory_store.record_receipt_purchases(
        owner_parent_id=parent_id,
        proposal_id=proposal.proposal_id,
        items=[(item.label.casefold(), item.quantity_text) for item in payload.items],
    )
    return True


def _shopping_lines_for(proposal: Proposal) -> list[ShoppingListItemDraft]:
    """What a confirmed proposal puts on the shopping list: a recipe's missing ingredients, or
    the items a stock report declares out of stock or running low."""
    details = proposal.details if isinstance(proposal.details, dict) else {}
    recipe = details.get("recipe")
    if isinstance(recipe, dict):
        return missing_for_recipes([needs_from_recipe(recipe)], inventory_store.list_recipe_stock())
    if details.get("type") == "report_stock":
        rows = [details]
    elif details.get("type") == "report_stock_batch" and isinstance(details.get("items"), list):
        rows = details["items"]
    else:
        return []
    lines: list[ShoppingListItemDraft] = []
    seen: set[str] = set()
    for row in rows:
        if not isinstance(row, dict) or row.get("status") not in {"out", "low"}:
            continue
        label = row.get("label")
        if not isinstance(label, str) or not label.strip() or label.strip().casefold() in seen:
            continue
        seen.add(label.strip().casefold())
        why = "Manque au stock" if row["status"] == "out" else "Stock faible"
        lines.append(ShoppingListItemDraft(label=label.strip(), reason=f"{why} ({row.get('location')})"))
    return lines


def add_missing_to_shopping_list(proposal: Proposal, *, parent_id: str, change_id: str | None = None) -> list[str]:
    """Put what a confirmed proposal still lacks on the family's shopping list.

    The parent has just confirmed it, and a list add never touches the stock, so no second
    confirmation is asked. It is keyed on the proposal id, so a retried confirmation cannot add
    the items twice, and items already waiting on the list are not added again. A failure here
    must not undo a confirmed proposal: it is logged and the response simply does not claim any
    addition.
    """
    try:
        lines = _shopping_lines_for(proposal)
        if not lines:
            return []
        active = shopping_list_store.get_active()
        waiting = [item.label for item in active.items if not item.checked] if active else []
        gap = without_already_listed(lines, waiting)
        if not gap:
            return []
        shopping_list_store.create_from_proposal(
            actor_parent_id=parent_id,
            proposal=ShoppingListProposal(
                type="shopping_list", contract=SHOPPING_PROPOSAL_CONTRACT_V1, title="Liste de courses", items=gap
            ),
            proposal_id=proposal.proposal_id,
            change_id=change_id,
        )
    except (sqlite3.Error, OSError):
        logger.warning("event=confirmed_proposal_shopping_not_added proposal_id=%s", proposal.proposal_id)
        return []
    family_state_store.bump("shopping_list")
    return [item.label for item in gap]


def _is_stock_proposal(proposal: Proposal) -> bool:
    return isinstance(proposal.details, dict) and proposal.details.get("type") in {"report_stock", "report_stock_batch", "receipt_purchase_batch"}


def _family_state_domain_for(proposal: Proposal) -> str:
    """Which change-detection domain a confirmed proposal's durable effect
    actually landed in, beyond the shared `proposals` queue itself."""
    if _is_stock_proposal(proposal):
        return "inventory"
    if isinstance(proposal.details, dict) and proposal.details.get("type") == "shopping_list":
        return "shopping_list"
    return "menu"
