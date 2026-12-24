from typing import Literal
from uuid import uuid4

from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator

from gaston.domain.inventory import InventoryLocation, InventoryStatus

GASTON_HIMSELF = "gaston"
"""Owner of a proposal no parent asked for."""

IntentType = Literal["add_shopping_item", "report_stock", "report_stock_batch"]


class ParentIntent(BaseModel):
    type: IntentType
    payload: dict[str, object]


class ReportStockPayload(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    label: str
    status: InventoryStatus
    location: InventoryLocation

    @field_validator("label")
    @classmethod
    def label_must_not_be_blank(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("payload.label must not be blank")
        return normalized


class ReportStockBatchPayload(BaseModel):
    """The complete, structured result of one parent stock-list report."""

    model_config = ConfigDict(extra="forbid", strict=True)

    items: list[ReportStockPayload] = Field(min_length=1, max_length=50)


class Proposal(BaseModel):
    proposal_id: str
    status: Literal["pending_confirmation"]
    effect: str
    durable_change_applied: Literal[False]
    details: dict[str, object] = Field(default_factory=dict)
    owner_parent_id: str = Field(exclude=True)


def create_proposal(intent: ParentIntent, *, owner_parent_id: str) -> Proposal:
    if intent.type == "report_stock":
        try:
            payload = ReportStockPayload.model_validate(intent.payload)
        except ValidationError as error:
            raise ValueError(str(error)) from error
        status_effect = {
            "confirmed": "confirmé",
            "estimated": "estimé",
            "low": "faible",
            "out": "épuisé",
            "use_soon": "à utiliser bientôt",
        }[payload.status]
        location_article = {"maison": "la"}.get(payload.location, "le")
        return Proposal(
            proposal_id=str(uuid4()),
            status="pending_confirmation",
            effect=(
                f"Signaler « {payload.label} » comme {status_effect} "
                f"dans {location_article} {payload.location}"
            ),
            durable_change_applied=False,
            details={
                "type": "report_stock",
                "label": payload.label,
                "status": payload.status,
                "location": payload.location,
            },
            owner_parent_id=owner_parent_id,
        )

    if intent.type == "report_stock_batch":
        try:
            payload = ReportStockBatchPayload.model_validate(intent.payload)
        except ValidationError as error:
            raise ValueError(str(error)) from error
        return Proposal(
            proposal_id=str(uuid4()),
            status="pending_confirmation",
            effect=f"Signaler {len(payload.items)} observations de stock",
            durable_change_applied=False,
            details={
                "type": "report_stock_batch",
                "items": [item.model_dump() for item in payload.items],
            },
            owner_parent_id=owner_parent_id,
        )

    raw_label = intent.payload.get("label", "")
    label = raw_label.strip() if isinstance(raw_label, str) else ""
    if not label:
        raise ValueError("payload.label must be a nonblank string")
    return Proposal(
        proposal_id=str(uuid4()),
        status="pending_confirmation",
        effect=f"Ajouter « {label} » à la liste de courses",
        durable_change_applied=False,
        owner_parent_id=owner_parent_id,
    )
