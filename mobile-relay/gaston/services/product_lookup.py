"""Resolve a scanned barcode to a human product label.

The Android app can only talk to this API, so barcode resolution runs here. It reads
OpenFoodFacts, a public, open product database — read-only, no key, no personal data.
"""

import json as json_module
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any
from urllib.error import URLError
from urllib.request import Request, urlopen

LookupRequest = Callable[..., Any]

OPENFOODFACTS_BASE = "https://world.openfoodfacts.org/api/v2"
_USER_AGENT = "gaston-family-api/1.0 (+https://famille.john-world.men)"
_NAME_FIELDS = ("product_name_fr", "product_name", "brands")


class ProductLookupUnavailable(RuntimeError):
    """The product database could not be reached or returned something unusable."""


@dataclass(frozen=True)
class ProductLookupSettings:
    base_url: str = OPENFOODFACTS_BASE
    timeout: float = 6.0
    user_agent: str = _USER_AGENT


class ProductLookupClient:
    def __init__(
        self,
        *,
        settings: ProductLookupSettings | None = None,
        request: LookupRequest | None = None,
    ) -> None:
        self._settings = settings or ProductLookupSettings()
        self._request = request or _get_json

    def label_for(self, barcode: str) -> str | None:
        """Return a product label for `barcode`, or None when the product is unknown.

        Raises ProductLookupUnavailable when the database itself is the problem, so the
        route can answer 503 rather than a misleading 404.
        """
        url = f"{self._settings.base_url}/product/{barcode}?fields=product_name,product_name_fr,brands"
        try:
            payload = self._request(
                "GET",
                url,
                headers={"User-Agent": self._settings.user_agent, "Accept": "application/json"},
                timeout=self._settings.timeout,
            )
        except (URLError, TimeoutError, OSError) as error:
            raise ProductLookupUnavailable(str(error)) from error
        if not isinstance(payload, dict):
            raise ProductLookupUnavailable("product database response is not an object")
        if payload.get("status") != 1:
            return None
        product = payload.get("product")
        if not isinstance(product, dict):
            return None
        for field in _NAME_FIELDS:
            value = product.get(field)
            if isinstance(value, str) and value.strip():
                return value.strip()
        return None


def _get_json(method: str, url: str, *, headers: dict[str, str], timeout: float) -> Any:
    request = Request(url, headers=headers, method=method)
    with urlopen(request, timeout=timeout) as response:  # noqa: S310 - fixed https host
        return json_module.loads(response.read().decode())
