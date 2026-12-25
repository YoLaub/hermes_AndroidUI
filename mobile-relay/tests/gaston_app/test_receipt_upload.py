from pathlib import Path

import pytest
from gaston.services.receipt_import import MAX_RECEIPT_BYTES

MAGIC = {"application/pdf": b"%PDF-1.7", "image/jpeg": b"\xff\xd8\xffx", "image/png": b"\x89PNG\r\n\x1a\n"}


@pytest.mark.parametrize(("filename", "mime"), [("receipt.pdf", "application/pdf"), ("receipt.jpg", "image/jpeg"), ("receipt.png", "image/png")])
def test_receipt_upload_accepts_allowed_transport_and_never_returns_source(parent_client, monkeypatch, tmp_path: Path, filename: str, mime: str) -> None:
    from gaston.api import receipts

    temp_dir = tmp_path / "receipts"
    monkeypatch.setenv("GASTON_RECEIPT_TEMP_DIR", str(temp_dir))
    monkeypatch.setattr(receipts.reasoning_client, "propose_receipt", lambda *_: {"message": "ready", "proposal": {"type": "receipt_purchase_batch", "items": [{"label": "Lait"}]}, "durable_change_applied": False})

    response = parent_client.post("/api/gaston/receipts/imports", files={"file": (filename, MAGIC[mime], mime)})

    assert response.status_code == 202
    assert filename not in response.text
    assert MAGIC[mime].decode("latin-1") not in response.text
    assert not temp_dir.exists() or list(temp_dir.iterdir()) == []


def test_receipt_upload_rejects_bad_signature_and_oversize_without_staging(parent_client, monkeypatch, tmp_path: Path) -> None:
    temp_dir = tmp_path / "receipts"
    monkeypatch.setenv("GASTON_RECEIPT_TEMP_DIR", str(temp_dir))

    invalid = parent_client.post("/api/gaston/receipts/imports", files={"file": ("receipt.pdf", b"not a pdf", "application/pdf")})
    too_large = parent_client.post("/api/gaston/receipts/imports", files={"file": ("receipt.pdf", b"%PDF-" + b"x" * MAX_RECEIPT_BYTES, "application/pdf")})

    assert invalid.status_code == 422
    assert too_large.status_code == 413
    assert not temp_dir.exists() or list(temp_dir.iterdir()) == []
