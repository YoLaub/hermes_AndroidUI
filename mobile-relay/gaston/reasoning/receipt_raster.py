"""Bounded, in-memory PDF-to-image conversion for private receipt analysis."""

from __future__ import annotations

import io
from typing import Final

import pypdfium2 as pdfium

MAX_PDF_PAGES: Final = 3
MAX_RENDER_PIXELS_PER_PAGE: Final = 4_000_000
MAX_RENDERED_JPEG_BYTES_TOTAL: Final = 4 * 1024 * 1024
_RENDER_SCALE: Final = 2.0


class InvalidReceiptPdf(ValueError):
    """The source cannot safely become bounded receipt images."""


def rasterize_receipt_pdf(source: bytes) -> list[bytes]:
    """Render up to three PDF pages into bounded JPEGs without reading document text."""
    document = None
    try:
        document = pdfium.PdfDocument(source)
        if not 1 <= len(document) <= MAX_PDF_PAGES:
            raise InvalidReceiptPdf("receipt PDF page count is not supported")
        rendered = [_rasterize_page(document, page_index) for page_index in range(len(document))]
        if sum(len(image) for image in rendered) > MAX_RENDERED_JPEG_BYTES_TOTAL:
            raise InvalidReceiptPdf("receipt PDF render exceeds limit")
        return rendered
    except InvalidReceiptPdf:
        raise
    except Exception as error:
        raise InvalidReceiptPdf("receipt PDF is invalid") from error
    finally:
        if document is not None:
            document.close()


def _rasterize_page(document: pdfium.PdfDocument, page_index: int) -> bytes:
    page = None
    bitmap = None
    try:
        page = document.get_page(page_index)
        width, height = page.get_size()
        if width <= 0 or height <= 0:
            raise InvalidReceiptPdf("receipt PDF page is invalid")
        scale = min(_RENDER_SCALE, (MAX_RENDER_PIXELS_PER_PAGE / (width * height)) ** 0.5)
        if scale <= 0:
            raise InvalidReceiptPdf("receipt PDF page is invalid")
        bitmap = page.render(scale=scale)
        image = bitmap.to_pil().convert("RGB")
        output = io.BytesIO()
        image.save(output, format="JPEG", quality=75, optimize=True)
        rendered = output.getvalue()
        if not rendered:
            raise InvalidReceiptPdf("receipt PDF render is empty")
        return rendered
    finally:
        if bitmap is not None:
            bitmap.close()
        if page is not None:
            page.close()
