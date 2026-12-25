"""A single, cheap endpoint both parent apps can poll to detect that some shared
family resource changed elsewhere, without re-fetching every resource in full.

See app-gaston-hermes/SPEC-gaston-hermes.md §5, "Family state consistency (v1)", for
the full contract and for which domain a given write belongs to.
"""

from fastapi import APIRouter, Depends

from gaston.domain.family_state import FamilyStateSnapshot
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent
from gaston.services.family_state import family_state_store

router = APIRouter(prefix="/family-state", tags=["family"], dependencies=[Depends(require_parent)])


@router.get("", response_model=FamilyStateSnapshot)
def get_family_state(
    _parent: ParentPrincipal = Depends(require_parent),
) -> FamilyStateSnapshot:
    return family_state_store.snapshot()
