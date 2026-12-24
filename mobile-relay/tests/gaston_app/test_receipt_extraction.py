
import pytest
from gaston.domain.receipts import ReceiptReasoningResult


def test_receipt_reasoning_result_rejects_source_or_commerce_metadata() -> None:
    payload = {
        "message": "ready",
        "proposal": {"type": "receipt_purchase_batch", "items": [{"label": "Lait"}]},
        "durable_change_applied": False,
        "filename": "receipt.pdf",
    }

    with pytest.raises(ValueError):
        ReceiptReasoningResult.model_validate(payload)


def test_receipt_draft_is_minimal_structured_data_only() -> None:
    result = ReceiptReasoningResult.model_validate(
        {"message": "ready", "proposal": {"type": "receipt_purchase_batch", "items": [{"label": "Lait", "quantity_text": "2"}]}, "durable_change_applied": False}
    )

    assert result.proposal.items[0].model_dump() == {"label": "Lait", "quantity_text": "2", "needs_review": True, "confidence": None}
