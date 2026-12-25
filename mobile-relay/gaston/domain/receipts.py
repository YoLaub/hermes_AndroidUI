from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, StringConstraints

ReceiptLabel = Annotated[str, StringConstraints(strict=True, strip_whitespace=True, min_length=1, max_length=120)]
ReceiptQuantity = Annotated[str, StringConstraints(strict=True, strip_whitespace=True, min_length=1, max_length=40)]


def receipt_effect(count: int) -> str:
    return f"Enregistrer {count} achats estimés"


class ReceiptDraftItem(BaseModel):
    """Only the minimal, safe inventory data that may leave receipt reasoning."""

    model_config = ConfigDict(strict=True, extra="forbid")

    label: ReceiptLabel
    quantity_text: ReceiptQuantity | None = None
    needs_review: bool = True
    confidence: float | None = Field(default=None, ge=0, le=1)


class ReceiptDraftProposal(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    type: Literal["receipt_purchase_batch"]
    items: list[ReceiptDraftItem] = Field(min_length=1, max_length=100)


class ReceiptNoCandidateResult(BaseModel):
    """A successful receipt analysis that found nothing safe to propose."""

    model_config = ConfigDict(strict=True, extra="forbid")

    message: str = Field(max_length=240)
    proposal: Literal[None]
    durable_change_applied: Literal[False]


class ReceiptReasoningResult(BaseModel):
    """Validated internal result; deliberately excludes receipt source and commerce metadata."""

    model_config = ConfigDict(strict=True, extra="forbid")

    message: str = Field(max_length=240)
    proposal: ReceiptDraftProposal | None
    durable_change_applied: Literal[False]
