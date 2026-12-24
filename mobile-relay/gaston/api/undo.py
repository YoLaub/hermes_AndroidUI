from fastapi import APIRouter, Depends, HTTPException

from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent
from gaston.services.family_state import family_state_store
from gaston.services.gestures import GestureNotFound, GestureUndoRefused, gesture_store

router = APIRouter(prefix="/undo", tags=["family"], dependencies=[Depends(require_parent)])


@router.post("/{change_id}")
def undo_gesture(change_id: str, parent: ParentPrincipal = Depends(require_parent)) -> dict[str, str]:
    """Take back one of the calling parent's own gestures, unless something changed it since."""
    try:
        domains = gesture_store.undo(change_id, parent_id=parent.parent_id)
    except GestureNotFound:
        raise HTTPException(status_code=404, detail="change not found") from None
    except GestureUndoRefused as error:
        raise HTTPException(status_code=409, detail=str(error)) from error
    for domain in sorted(domains):
        family_state_store.bump(domain)
    return {"change_id": change_id, "status": "undone"}
