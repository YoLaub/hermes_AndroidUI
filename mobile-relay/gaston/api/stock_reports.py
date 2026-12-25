import os
from typing import Annotated
from urllib.error import HTTPError, URLError

from fastapi import APIRouter, BackgroundTasks, Depends, Header, HTTPException, status
from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator

from gaston.domain.intents import (
    ParentIntent,
    Proposal,
    ReportStockBatchPayload,
    ReportStockPayload,
    create_proposal,
)
from gaston.domain.inventory import InventoryLocation
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent
from gaston.services.idempotency import idempotency_store
from gaston.services.locks import idempotent
from gaston.services.notifications import dispatch_pending_validation
from gaston.services.proposals import proposal_store
from gaston.services.reasoning import GastonReasoningClient, HermesSettings

IdempotencyKey = Annotated[str | None, Header(alias="Idempotency-Key")]


class NaturalStockReport(BaseModel):
    """A parent stock message drafted by private Gaston/Codex."""

    model_config = ConfigDict(strict=True, extra="forbid")

    message: str = Field(min_length=1, max_length=500)
    location: InventoryLocation

    @field_validator("message")
    @classmethod
    def message_must_be_one_short_natural_phrase(cls, value: str) -> str:
        if not value.strip() or "\n" in value or "\r" in value:
            raise ValueError("message must be a single nonblank natural-language phrase")
        return value


class BatchStockReport(BaseModel):
    """A bounded parent-entered list that is sent only to internal Gaston."""

    model_config = ConfigDict(strict=True, extra="forbid")

    items_text: str = Field(min_length=1, max_length=5000)
    location: InventoryLocation

    @field_validator("items_text")
    @classmethod
    def items_text_must_not_be_blank(cls, value: str) -> str:
        if not value.strip():
            raise ValueError("items_text must not be blank")
        return value


router = APIRouter(prefix="", tags=["family"], dependencies=[Depends(require_parent)])


def _replayed(idempotency_key: str | None, *, parent_id: str) -> Proposal | None:
    """A prior request with this key already produced a proposal — return it unchanged."""
    if not idempotency_key:
        return None
    existing_id = idempotency_store.lookup(idempotency_key=idempotency_key, parent_id=parent_id)
    return proposal_store.get(existing_id) if existing_id else None


@router.post("/stock-reports", response_model=Proposal, status_code=status.HTTP_201_CREATED)
def propose_stock_report(
    report: NaturalStockReport,
    background_tasks: BackgroundTasks,
    parent: ParentPrincipal = Depends(require_parent),
    idempotency_key: IdempotencyKey = None,
) -> Proposal:
    # A retry that arrives while the first attempt is still waiting on Gaston must queue behind it
    # and find its result, not start a second reasoning call and a second proposal.
    with idempotent(parent.parent_id, idempotency_key):
        return _propose_stock_report(report, background_tasks, parent, idempotency_key)


def _propose_stock_report(
    report: NaturalStockReport,
    background_tasks: BackgroundTasks,
    parent: ParentPrincipal,
    idempotency_key: str | None,
) -> Proposal:
    replayed = _replayed(idempotency_key, parent_id=parent.parent_id)
    if replayed is not None:
        return replayed
    client = GastonReasoningClient(settings=HermesSettings.from_environment(os.environ))
    try:
        response = client.respond_to_conversation(
            conversation_id="stock-report",
            message=report.message,
            context={"allowed_domains": ["stocks"], "location": report.location},
        )
    except (RuntimeError, HTTPError, URLError, TimeoutError, OSError) as error:
        raise HTTPException(status_code=503, detail="Gaston conversation unavailable") from error

    proposal_data = response.get("proposal") if response.get("kind") == "proposal" else None
    try:
        if not isinstance(proposal_data, dict) or proposal_data.get("type") != "report_stock":
            raise ValueError("stock proposal is required")
        payload = ReportStockPayload.model_validate(
            {key: value for key, value in proposal_data.items() if key != "type"}
        )
        if payload.location != report.location:
            raise ValueError("stock location does not match")
    except (ValidationError, ValueError) as error:
        raise HTTPException(status_code=422, detail="stock report needs clarification") from error

    proposal = create_proposal(
        ParentIntent(type="report_stock", payload=payload.model_dump()),
        owner_parent_id=parent.parent_id,
    )
    saved = proposal_store.save(proposal)
    if idempotency_key:
        idempotency_store.remember(
            idempotency_key=idempotency_key, parent_id=parent.parent_id,
            kind="stock_report", ref=saved.proposal_id,
        )
    dispatch_pending_validation(saved, background_tasks)
    return saved


@router.post("/stock-reports/batch", response_model=Proposal, status_code=status.HTTP_201_CREATED)
def propose_stock_report_batch(
    report: BatchStockReport,
    background_tasks: BackgroundTasks,
    parent: ParentPrincipal = Depends(require_parent),
    idempotency_key: IdempotencyKey = None,
) -> Proposal:
    # A retry that arrives while the first attempt is still waiting on Gaston must queue behind it
    # and find its result, not start a second reasoning call and a second proposal.
    with idempotent(parent.parent_id, idempotency_key):
        return _propose_stock_report_batch(report, background_tasks, parent, idempotency_key)


def _propose_stock_report_batch(
    report: BatchStockReport,
    background_tasks: BackgroundTasks,
    parent: ParentPrincipal,
    idempotency_key: str | None,
) -> Proposal:
    replayed = _replayed(idempotency_key, parent_id=parent.parent_id)
    if replayed is not None:
        return replayed
    client = GastonReasoningClient(settings=HermesSettings.from_environment(os.environ))
    try:
        response = client.respond_to_conversation(
            conversation_id="stock-report-batch",
            message=report.items_text,
            context={"allowed_domains": ["stocks"], "location": report.location},
        )
    except (RuntimeError, HTTPError, URLError, TimeoutError, OSError) as error:
        raise HTTPException(status_code=503, detail="Gaston conversation unavailable") from error

    proposal_data = response.get("proposal") if response.get("kind") == "proposal" else None
    try:
        if isinstance(proposal_data, dict) and proposal_data.get("type") == "report_stock":
            # One short phrase ("Achat brioche") comes back in the single-item shape; the app sends
            # everything through this endpoint, so it is wrapped into a one-item batch.
            proposal_data = {
                "type": "report_stock_batch",
                "items": [{key: value for key, value in proposal_data.items() if key != "type"}],
            }
        if not isinstance(proposal_data, dict) or proposal_data.get("type") != "report_stock_batch":
            raise ValueError("stock batch proposal is required")
        payload = ReportStockBatchPayload.model_validate(
            {key: value for key, value in proposal_data.items() if key != "type"}
        )
        if any(item.location != report.location for item in payload.items):
            raise ValueError("stock location does not match")
    except (ValidationError, ValueError) as error:
        raise HTTPException(status_code=422, detail="stock report needs clarification") from error

    proposal = create_proposal(
        ParentIntent(type="report_stock_batch", payload=payload.model_dump()),
        owner_parent_id=parent.parent_id,
    )
    saved = proposal_store.save(proposal)
    if idempotency_key:
        idempotency_store.remember(
            idempotency_key=idempotency_key, parent_id=parent.parent_id,
            kind="stock_report_batch", ref=saved.proposal_id,
        )
    dispatch_pending_validation(saved, background_tasks)
    return saved
