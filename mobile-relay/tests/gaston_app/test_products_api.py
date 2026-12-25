from family_app import app
from fastapi.testclient import TestClient
from gaston.services.product_lookup import ProductLookupUnavailable


class _FakeClient:
    def __init__(self, *, label: str | None = None, error: Exception | None = None) -> None:
        self._label = label
        self._error = error
        self.barcodes: list[str] = []

    def label_for(self, barcode: str) -> str | None:
        self.barcodes.append(barcode)
        if self._error is not None:
            raise self._error
        return self._label


def _use(monkeypatch, fake: _FakeClient) -> None:
    from gaston.api import products as products_api

    monkeypatch.setattr(products_api, "_product_lookup_client", lambda: fake)


class TestProductLookup:
    def test_a_known_barcode_returns_its_label(self, parent_client: TestClient, monkeypatch) -> None:
        fake = _FakeClient(label="Pâte à tartiner")
        _use(monkeypatch, fake)

        response = parent_client.get("/api/gaston/products/3017620422003")

        assert response.status_code == 200
        assert response.json() == {"barcode": "3017620422003", "label": "Pâte à tartiner"}
        assert fake.barcodes == ["3017620422003"]

    def test_an_unknown_product_is_404(self, parent_client: TestClient, monkeypatch) -> None:
        _use(monkeypatch, _FakeClient(label=None))

        response = parent_client.get("/api/gaston/products/0000000000000")

        assert response.status_code == 404
        assert response.json() == {"detail": "product not found"}

    def test_a_malformed_barcode_is_422_and_never_calls_the_database(self, parent_client: TestClient, monkeypatch) -> None:
        fake = _FakeClient(label="never")
        _use(monkeypatch, fake)

        for bad in ("12345", "3017620422003X", "notanumber", "1" * 15):
            assert parent_client.get(f"/api/gaston/products/{bad}").status_code == 422
        assert fake.barcodes == []

    def test_an_unreachable_database_is_503(self, parent_client: TestClient, monkeypatch) -> None:
        _use(monkeypatch, _FakeClient(error=ProductLookupUnavailable("down")))

        response = parent_client.get("/api/gaston/products/3017620422003")

        assert response.status_code == 503
        assert response.json() == {"detail": "product database is unavailable"}


def test_product_lookup_requires_a_verified_parent() -> None:
    response = TestClient(app).get("/api/gaston/products/3017620422003")

    assert response.status_code == 401
