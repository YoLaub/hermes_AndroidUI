from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, TypeAdapter


class ReceiptCandidate(BaseModel):
    """The only model-controlled fields allowed to enter a receipt draft."""

    model_config = ConfigDict(strict=True, extra="forbid")

    label: str = Field(min_length=1, max_length=120)
    quantity_text: str | None = Field(default=None, min_length=1, max_length=40)
    needs_review: bool = True


receipt_candidates_adapter = TypeAdapter(list[ReceiptCandidate])


def canonicalize_receipt_candidate_models(candidates: list[ReceiptCandidate]) -> "ReceiptDraftResponse":
    if not 1 <= len(candidates) <= 100:
        raise ValueError("receipt candidate count is out of bounds")
    return ReceiptDraftResponse(
        message="Produits proposés à vérifier.",
        proposal=ReceiptPurchaseBatch(
            type="receipt_purchase_batch",
            items=[
                ReceiptPurchaseItem(
                    label=candidate.label,
                    quantity_text=candidate.quantity_text,
                    needs_review=candidate.needs_review,
                    confidence=0.0,
                )
                for candidate in candidates
            ],
        ),
        durable_change_applied=False,
    )


def canonicalize_receipt_candidates(raw_json: str) -> "ReceiptDraftResponse":
    return canonicalize_receipt_candidate_models(receipt_candidates_adapter.validate_json(raw_json))


class ReceiptPurchaseItem(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    label: str = Field(min_length=1, max_length=120)
    quantity_text: str | None = Field(default=None, min_length=1, max_length=40)
    needs_review: bool
    confidence: float = Field(ge=0, le=1)


class ReceiptPurchaseBatch(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    type: Literal["receipt_purchase_batch"]
    items: list[ReceiptPurchaseItem] = Field(min_length=1, max_length=100)


class ReceiptDraftResponse(BaseModel):
    """A non-durable, bounded purchase proposal inferred from a receipt source."""

    model_config = ConfigDict(strict=True, extra="forbid")

    message: str = Field(min_length=1, max_length=500)
    proposal: ReceiptPurchaseBatch | None = None
    durable_change_applied: Literal[False]
