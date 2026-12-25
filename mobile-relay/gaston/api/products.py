from fastapi import APIRouter, Depends, HTTPException

from gaston.domain.principals import ParentPrincipal
from gaston.domain.products import ProductLookupResult, is_valid_barcode
from gaston.security.dependencies import require_parent
from gaston.services.product_lookup import ProductLookupClient, ProductLookupUnavailable

router = APIRouter(prefix="/products", tags=["family"], dependencies=[Depends(require_parent)])


def _product_lookup_client() -> ProductLookupClient:
    """Module-scoped so route tests can swap in an isolated client."""
    return ProductLookupClient()


@router.get("/{barcode}", response_model=ProductLookupResult)
def look_up_product(
    barcode: str,
    _parent: ParentPrincipal = Depends(require_parent),
) -> ProductLookupResult:
    """Resolve one scanned barcode to a product label.

    Nothing durable is written. The label is a suggestion the parent edits and confirms
    before it lands on the shopping list.
    """
    if not is_valid_barcode(barcode):
        raise HTTPException(status_code=422, detail="barcode must be 8 to 14 digits")
    try:
        label = _product_lookup_client().label_for(barcode)
    except ProductLookupUnavailable:
        raise HTTPException(status_code=503, detail="product database is unavailable") from None
    if label is None:
        raise HTTPException(status_code=404, detail="product not found")
    return ProductLookupResult(barcode=barcode, label=label)
