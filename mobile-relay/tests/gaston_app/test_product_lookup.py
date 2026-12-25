from urllib.error import URLError

import pytest
from gaston.services.product_lookup import (
    ProductLookupClient,
    ProductLookupSettings,
    ProductLookupUnavailable,
)


def _found(**product: object) -> dict[str, object]:
    return {"code": "3017620422003", "status": 1, "product": product}


def _client(request) -> ProductLookupClient:
    return ProductLookupClient(settings=ProductLookupSettings(base_url="http://products.test"), request=request)


class TestLabelExtraction:
    def test_prefers_the_french_name(self) -> None:
        calls: list[str] = []

        def request(_method, url, **_kwargs):
            calls.append(url)
            return _found(product_name_fr="Pâte à tartiner", product_name="Hazelnut spread", brands="Nutella")

        label = _client(request).label_for("3017620422003")

        assert label == "Pâte à tartiner"
        assert calls[0] == "http://products.test/product/3017620422003?fields=product_name,product_name_fr,brands"

    def test_falls_back_to_the_generic_name_then_the_brand(self) -> None:
        assert _client(lambda *_a, **_k: _found(product_name="Hazelnut spread")).label_for("3017620422003") == "Hazelnut spread"
        assert _client(lambda *_a, **_k: _found(brands="Nutella")).label_for("3017620422003") == "Nutella"

    def test_a_blank_or_missing_name_is_treated_as_not_found(self) -> None:
        assert _client(lambda *_a, **_k: _found(product_name_fr="   ")).label_for("3017620422003") is None
        assert _client(lambda *_a, **_k: _found()).label_for("3017620422003") is None

    def test_status_zero_is_not_found(self) -> None:
        assert _client(lambda *_a, **_k: {"status": 0, "status_verbose": "product not found"}).label_for("0000000000000") is None


class TestUnavailable:
    def test_a_network_error_raises_product_lookup_unavailable(self) -> None:
        def request(*_args, **_kwargs):
            raise URLError("connection refused")

        with pytest.raises(ProductLookupUnavailable):
            _client(request).label_for("3017620422003")

    def test_a_timeout_raises_product_lookup_unavailable(self) -> None:
        def request(*_args, **_kwargs):
            raise TimeoutError

        with pytest.raises(ProductLookupUnavailable):
            _client(request).label_for("3017620422003")

    def test_a_non_object_body_raises_product_lookup_unavailable(self) -> None:
        with pytest.raises(ProductLookupUnavailable):
            _client(lambda *_a, **_k: ["unexpected"]).label_for("3017620422003")

    def test_it_identifies_itself_with_a_user_agent(self) -> None:
        seen: dict[str, str] = {}

        def request(_method, _url, *, headers, timeout):
            seen.update(headers)
            return _found(product_name_fr="Lait")

        _client(request).label_for("3033710065967")

        assert "gaston-family-api" in seen.get("User-Agent", "")
