from fastapi import APIRouter, Depends, status

from gaston.domain.devices import DeviceRegistration, DeviceUnregistration
from gaston.domain.principals import ParentPrincipal
from gaston.security.dependencies import require_parent
from gaston.services.devices import SQLiteDeviceStore
from gaston.services.lazy import LazyStore

router = APIRouter(prefix="", tags=["family"], dependencies=[Depends(require_parent)])
# Module scope so route tests can inject an isolated store.
device_store = LazyStore(SQLiteDeviceStore)


@router.post("/devices", status_code=status.HTTP_204_NO_CONTENT)
def register_device(
    body: DeviceRegistration,
    parent: ParentPrincipal = Depends(require_parent),
) -> None:
    """Register the calling parent's FCM token. Idempotent on (parent, token)."""
    device_store.register(
        parent_id=parent.parent_id,
        fcm_token=body.fcm_registration_token,
        platform=body.platform,
    )


@router.delete("/devices", status_code=status.HTTP_204_NO_CONTENT)
def unregister_device(
    body: DeviceUnregistration,
    parent: ParentPrincipal = Depends(require_parent),
) -> None:
    """Drop the token at sign-out. A token that was never registered is a no-op."""
    device_store.unregister(parent_id=parent.parent_id, fcm_token=body.fcm_registration_token)
