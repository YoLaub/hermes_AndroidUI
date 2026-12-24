from fastapi import APIRouter, Depends, HTTPException

from gaston.security.dependencies import require_parent
from gaston.services.dish_drawings import dish_drawing_store

router = APIRouter(prefix="/dish-drawings", tags=["family"], dependencies=[Depends(require_parent)])


@router.get("/{drawing_id}")
def get_dish_drawing(drawing_id: str) -> dict[str, str]:
    """The checked SVG of one dish. It never changes for a given id, so the app keeps it."""
    svg = dish_drawing_store.get(drawing_id)
    if svg is None:
        raise HTTPException(status_code=404, detail="no drawing yet")
    return {"svg": svg}
