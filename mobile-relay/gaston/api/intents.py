from fastapi import APIRouter, BackgroundTasks, Depends, HTTPException, status

from gaston.domain.intents import ParentIntent, Proposal, create_proposal
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent
from gaston.services.family_state import family_state_store
from gaston.services.notifications import dispatch_pending_validation
from gaston.services.proposals import proposal_store

router = APIRouter(prefix="", tags=["family"], dependencies=[Depends(require_parent)])


@router.post("/intents", response_model=Proposal, status_code=status.HTTP_201_CREATED)
def submit_intent(
    intent: ParentIntent,
    background_tasks: BackgroundTasks,
    parent: ParentPrincipal = Depends(require_parent),
) -> Proposal:
    try:
        proposal = create_proposal(intent, owner_parent_id=parent.parent_id)
    except ValueError as error:
        raise HTTPException(status_code=422, detail=str(error)) from error
    saved = proposal_store.save(proposal)
    family_state_store.bump("proposals")
    dispatch_pending_validation(saved, background_tasks)
    return saved
