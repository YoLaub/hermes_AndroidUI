from pathlib import Path

from gaston.domain.receipts import ReceiptDraftProposal
from gaston.services.receipt_import import ReceiptImportUnavailable

PDF = b"%PDF-1.7\nprivate purchase source"


def _draft() -> dict[str, object]:
    return {
        "message": "Items ready for review",
        "proposal": {
            "type": "receipt_purchase_batch",
            "items": [
                {"label": "Lait", "quantity_text": "2", "needs_review": True, "confidence": 0.7},
                {"label": "Pommes", "needs_review": False, "confidence": 0.95},
            ],
        },
        "durable_change_applied": False,
    }


def test_receipt_proposal_accepts_a_bounded_large_receipt_with_eighty_items() -> None:
    proposal = ReceiptDraftProposal.model_validate(
        {
            "type": "receipt_purchase_batch",
            "items": [{"label": f"produit {index}", "quantity_text": "1"} for index in range(80)],
        }
    )

    assert len(proposal.items) == 80


def test_receipt_import_creates_safe_pending_proposal_and_erases_source(parent_client, monkeypatch, tmp_path: Path) -> None:
    from gaston.api import receipts

    temp_dir = tmp_path / "private-receipts"
    monkeypatch.setenv("GASTON_RECEIPT_TEMP_DIR", str(temp_dir))
    observed: list[tuple[Path, str]] = []

    def propose_receipt(path: Path, mime_type: str) -> dict[str, object]:
        observed.append((path, mime_type))
        assert path.read_bytes() == PDF
        return _draft()

    monkeypatch.setattr(receipts.reasoning_client, "propose_receipt", propose_receipt)
    response = parent_client.post("/api/gaston/receipts/imports", files={"file": ("sensitive-store.pdf", PDF, "application/pdf")})

    assert response.status_code == 202
    body = response.json()
    assert body["status"] == "pending_confirmation"
    assert body["details"] == {
        "type": "receipt_purchase_batch",
        "items": [
            {"label": "Lait", "quantity_text": "2", "needs_review": True, "confidence": 0.7},
            {"label": "Pommes", "quantity_text": None, "needs_review": False, "confidence": 0.95},
        ],
    }
    assert "sensitive-store.pdf" not in response.text
    assert "private purchase source" not in response.text
    assert observed and observed[0][1] == "application/pdf" and not observed[0][0].exists()
    assert not temp_dir.exists() or list(temp_dir.iterdir()) == []


def test_receipt_import_returns_typed_no_candidate_outcome_without_saving_a_proposal(parent_client, monkeypatch, tmp_path: Path) -> None:
    from gaston.api import receipts

    temp_dir = tmp_path / "private-receipts"
    monkeypatch.setenv("GASTON_RECEIPT_TEMP_DIR", str(temp_dir))
    monkeypatch.setattr(
        receipts.reasoning_client,
        "propose_receipt",
        lambda *_: {"message": "No purchase candidates found", "proposal": None, "durable_change_applied": False},
    )
    monkeypatch.setattr(receipts.proposal_store, "save", lambda _: (_ for _ in ()).throw(AssertionError("must not save")))

    response = parent_client.post("/api/gaston/receipts/imports", files={"file": ("private.pdf", PDF, "application/pdf")})

    assert response.status_code == 202
    assert response.json() == {
        "message": "No purchase candidates found",
        "proposal": None,
        "durable_change_applied": False,
    }
    assert "proposal_id" not in response.json()
    assert not temp_dir.exists() or list(temp_dir.iterdir()) == []


def test_receipt_import_unavailable_is_generic_and_erases_source(parent_client, monkeypatch, tmp_path: Path) -> None:
    from gaston.api import receipts

    temp_dir = tmp_path / "private-receipts"
    monkeypatch.setenv("GASTON_RECEIPT_TEMP_DIR", str(temp_dir))
    monkeypatch.setattr(receipts.reasoning_client, "propose_receipt", lambda *_: (_ for _ in ()).throw(ReceiptImportUnavailable("secret path")))

    response = parent_client.post("/api/gaston/receipts/imports", files={"file": ("secret.pdf", PDF, "application/pdf")})

    assert response.status_code == 503
    assert response.json() == {"detail": "receipt import temporarily unavailable"}
    assert "secret" not in response.text
    assert not temp_dir.exists() or list(temp_dir.iterdir()) == []


def test_confirmed_receipt_records_estimated_stock_and_safe_purchase_history(parent_client, monkeypatch, tmp_path: Path) -> None:
    from gaston.api import proposals as proposals_api
    from gaston.api import receipts
    from gaston.services.inventory import SQLiteInventoryStore

    store = SQLiteInventoryStore(tmp_path / "state.db")
    monkeypatch.setattr(proposals_api, "inventory_store", store)
    monkeypatch.setattr(receipts.reasoning_client, "propose_receipt", lambda *_: _draft())

    created = parent_client.post("/api/gaston/receipts/imports", files={"file": ("secret.pdf", PDF, "application/pdf")})
    proposal_id = created.json()["proposal_id"]
    assert store.list_active() == []
    assert store.list_receipt_purchases() == []

    confirmed = parent_client.post(f"/api/gaston/proposals/{proposal_id}/confirm")

    assert confirmed.status_code == 200
    assert confirmed.json()["durable_change_applied"] is True
    stock = store.list_active()
    assert {(item.canonical_name, item.status, item.source) for item in stock} == {("lait", "estimated", "receipt_import"), ("pommes", "estimated", "receipt_import")}
    assert [item.label for item in store.list_receipt_purchases()] == ["lait", "pommes"]
