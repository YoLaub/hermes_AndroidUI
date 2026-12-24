import base64
import io

import pypdfium2 as pdfium
import pytest
from gaston.reasoning.hermes import HermesResponsesClient, HermesSettings, ReceiptSchemaError
from gaston.reasoning.receipt_raster import rasterize_receipt_pdf

JPEG = b"\xff\xd8\xff\xe0receipt-source-secret\xff\xd9"


def _hermes_response(text: str) -> dict[str, object]:
    return {"output": [{"type": "message", "content": [{"type": "output_text", "text": text}]}]}


def _single_page_pdf() -> bytes:
    document = pdfium.PdfDocument.new()
    document.new_page(200, 300)
    output = io.BytesIO()
    document.save(output)
    document.close()
    return output.getvalue()


def _two_page_pdf() -> bytes:
    document = pdfium.PdfDocument.new()
    document.new_page(200, 300)
    document.new_page(200, 300)
    output = io.BytesIO()
    document.save(output)
    document.close()
    return output.getvalue()


def test_pdf_receipt_is_rasterized_in_memory_to_bounded_jpeg() -> None:
    rasterized = rasterize_receipt_pdf(_single_page_pdf())

    assert len(rasterized) == 1
    assert rasterized[0][:3] == b"\xff\xd8\xff"
    assert sum(len(image) for image in rasterized) <= 4 * 1024 * 1024


def test_two_page_pdf_receipt_is_rasterized_in_memory_without_dropping_a_page() -> None:
    rasterized = rasterize_receipt_pdf(_two_page_pdf())

    assert len(rasterized) == 2
    assert all(image[:3] == b"\xff\xd8\xff" for image in rasterized)
    assert sum(len(image) for image in rasterized) <= 4 * 1024 * 1024


def test_receipt_client_sends_pdf_rasters_only_as_input_images() -> None:
    calls: list[dict[str, object]] = []
    rasterized = rasterize_receipt_pdf(_two_page_pdf())

    def request(*args, **kwargs) -> dict[str, object]:
        calls.append({"args": args, "kwargs": kwargs})
        return _hermes_response(
            '[{"label":"lait","quantity_text":null}]'
        )

    HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).draft_receipt(source=rasterized, media_type="image/jpeg", filename="receipt.jpg")

    content = calls[0]["kwargs"]["json"]["input"][0]["content"]
    images = content[1:]
    assert len(images) == 2
    assert all(media["type"] == "input_image" for media in images)
    assert all(media["image_url"].startswith("data:image/jpeg;base64,") for media in images)
    assert "input_file" not in str(calls[0])
    assert "application/pdf" not in str(calls[0])


def test_receipt_client_canonicalizes_minimal_model_candidates_into_a_safe_draft() -> None:
    response = _hermes_response('```json\n[{"label":"lait","quantity_text":"2"}]\n```')

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=lambda *_args, **_kwargs: response
    ).draft_receipt(source=JPEG, media_type="image/jpeg", filename="receipt.jpg")

    assert result.model_dump() == {
        "message": "Produits proposés à vérifier.",
        "proposal": {
            "type": "receipt_purchase_batch",
            "items": [{"label": "lait", "quantity_text": "2", "needs_review": True, "confidence": 0.0}],
        },
        "durable_change_applied": False,
    }


def test_receipt_client_accepts_a_bounded_large_receipt_with_eighty_items() -> None:
    candidates = [{"label": f"produit {index}", "quantity_text": "1"} for index in range(80)]
    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"),
        request=lambda *_args, **_kwargs: _hermes_response(__import__("json").dumps(candidates)),
    )

    result = client.draft_receipt(source=JPEG, media_type="image/jpeg", filename="receipt.jpg")

    assert result.proposal is not None
    assert len(result.proposal.items) == 80


def test_receipt_client_returns_a_non_durable_empty_draft_when_no_product_is_readable() -> None:
    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"),
        request=lambda *_args, **_kwargs: _hermes_response("[]"),
    )

    result = client.draft_receipt(source=JPEG, media_type="image/jpeg", filename="receipt.jpg")

    assert result.model_dump() == {
        "message": "Aucun produit suffisamment lisible n’a été proposé. Réessaie avec une photo plus nette.",
        "proposal": None,
        "durable_change_applied": False,
    }


def test_receipt_client_returns_no_candidates_for_a_legacy_empty_draft() -> None:
    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"),
        request=lambda *_args, **_kwargs: _hermes_response('{"message":"nothing","proposal":null,"durable_change_applied":false}'),
    )

    result = client.draft_receipt(source=JPEG, media_type="image/jpeg", filename="receipt.jpg")

    assert result.proposal is None


def test_receipt_client_canonicalizes_the_previous_full_draft_format_when_hermes_wraps_it_in_text() -> None:
    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"),
        request=lambda *_args, **_kwargs: _hermes_response(
            'Voici le brouillon demandé :\n```json\n{"message":"Produits proposés.","proposal":{"type":"receipt_purchase_batch","items":[{"label":"riz","quantity_text":"1","needs_review":false,"confidence":0.9}]},"durable_change_applied":false}\n```'
        ),
    )

    result = client.draft_receipt(source=JPEG, media_type="image/jpeg", filename="receipt.jpg")

    assert result.proposal.items[0].model_dump() == {"label": "riz", "quantity_text": "1", "needs_review": True, "confidence": 0.0}


def test_receipt_client_rejects_extra_or_non_string_candidate_fields() -> None:
    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"),
        request=lambda *_args, **_kwargs: _hermes_response('[{"label":"lait","price":"3.20"}]'),
    )

    with pytest.raises(ReceiptSchemaError):
        client.draft_receipt(source=JPEG, media_type="image/jpeg", filename="receipt.jpg")


def test_receipt_client_sends_only_in_memory_data_uri_and_validates_safe_draft() -> None:
    calls: list[dict[str, object]] = []

    def request(*args, **kwargs) -> dict[str, object]:
        calls.append({"args": args, "kwargs": kwargs})
        return _hermes_response(
            '[{"label":"Œufs","quantity_text":"12"}]'
        )

    result = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"), request=request
    ).draft_receipt(source=JPEG, media_type="image/jpeg", filename="receipt.jpg")

    assert result.proposal.type == "receipt_purchase_batch"
    assert result.durable_change_applied is False
    payload = calls[0]["kwargs"]["json"]
    assert payload["store"] is False
    assert calls[0]["kwargs"]["timeout"] == 60.0
    assert "N'inclus jamais prix" in payload["instructions"]
    assert len(payload["input"]) == 1
    content = payload["input"][0]["content"]
    assert content[1] == {
        "type": "input_image",
        "image_url": "data:image/jpeg;base64," + base64.b64encode(JPEG).decode("ascii"),
    }
    assert b"receipt-source-secret" not in str(result).encode()











def test_receipt_client_rejects_malformed_or_unsafe_hermes_draft() -> None:
    client = HermesResponsesClient(
        settings=HermesSettings(base_url="http://hermes-prive", api_key="private-key"),
        request=lambda *_args, **_kwargs: _hermes_response(
            '{"message":"unsafe","proposal":{"type":"receipt_purchase_batch","items":[{"label":"Milk","needs_review":false,"confidence":1.1}]},"durable_change_applied":true,"extra":"no"}'
        ),
    )

    import pytest

    with pytest.raises(RuntimeError):
        client.draft_receipt(source=JPEG, media_type="image/jpeg", filename="receipt.jpg")
