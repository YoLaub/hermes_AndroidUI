from fastapi import HTTPException, Request, status

from gaston.domain.principals import ParentPrincipal


def require_parent(request: Request) -> ParentPrincipal:
    """The parent the relay identified from its token (gaston/app_routes.py). Closed when nobody checked."""
    parent = getattr(request.state, "gaston_parent", None)
    if not isinstance(parent, ParentPrincipal):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="A parent token is required")
    return parent
