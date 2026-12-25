import os
from uuid import uuid4

from fastapi import (
    APIRouter,
    BackgroundTasks,
    Depends,
    File,
    HTTPException,
    UploadFile,
    status,
)

from gaston.domain.intents import Proposal
from gaston.domain.principals import ParentPrincipal
from gaston.domain.receipts import ReceiptNoCandidateResult, receipt_effect
from gaston.security.dependencies import require_parent
from gaston.services.notifications import dispatch_pending_validation
from gaston.services.proposals import proposal_store
from gaston.services.reasoning import GastonReasoningClient, HermesSettings
from gaston.services.receipt_import import (
    InvalidReceipt,
    ReceiptImportUnavailable,
    ReceiptTooLarge,
    import_receipt,
)

router = APIRouter(prefix="", tags=["family"], dependencies=[Depends(require_parent)])
# Module scope allows the route integration boundary to be substituted in tests.
reasoning_client = GastonReasoningClient(settings=HermesSettings.from_environment(os.environ))


@router.post("/receipts/imports", response_model=Proposal | ReceiptNoCandidateResult, status_code=status.HTTP_202_ACCEPTED)
def import_parent_receipt(
    background_tasks: BackgroundTasks,
    file: UploadFile = File(...),
    parent: ParentPrincipal = Depends(require_parent),
) -> Proposal | ReceiptNoCandidateResult:
    try:
        result = import_receipt(file, proposer=reasoning_client.propose_receipt)
        if result.proposal is None:
            return ReceiptNoCandidateResult(
                message=result.message,
                proposal=None,
                durable_change_applied=False,
            )
        proposal = Proposal(
            proposal_id=str(uuid4()),
            status="pending_confirmation",
            effect=receipt_effect(len(result.proposal.items)),
            durable_change_applied=False,
            details={"type": "receipt_purchase_batch", "items": [item.model_dump() for item in result.proposal.items]},
            owner_parent_id=parent.parent_id,
        )
        saved = proposal_store.save(proposal)
        dispatch_pending_validation(saved, background_tasks)
        return saved
    except InvalidReceipt as error:
        raise HTTPException(status_code=status.HTTP_422_UNPROCESSABLE_CONTENT, detail="receipt file is invalid") from error
    except ReceiptTooLarge as error:
        raise HTTPException(status_code=status.HTTP_413_CONTENT_TOO_LARGE, detail="receipt file is too large") from error
    except ReceiptImportUnavailable as error:
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail="receipt import temporarily unavailable") from error
    finally:
        file.file.close()
