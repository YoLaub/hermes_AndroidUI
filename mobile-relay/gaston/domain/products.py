"""Barcode / product-label domain types for the parent shopping quick-scan."""

import re

from pydantic import BaseModel

# EAN-8, UPC-A (12), EAN-13, GTIN-14 — always plain digits.
_BARCODE = re.compile(r"^\d{8,14}$")


def is_valid_barcode(barcode: str) -> bool:
    return _BARCODE.fullmatch(barcode) is not None


class ProductLookupResult(BaseModel):
    barcode: str
    label: str
