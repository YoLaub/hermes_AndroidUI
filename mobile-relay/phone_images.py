"""Images on their way from the agent to its own phone (MOBILE_CONTROL_SPEC.md 2.15). Memory only, never logged.

A ticket lets the agent upload one image without holding any credential in its shell; an image id lets the one phone it
is meant for fetch it once. At most one ticket per phone, and images are dropped as soon as the phone has answered.
"""
import secrets
import time
from dataclasses import dataclass
from typing import AsyncIterator, Dict, Optional, Tuple

MAX_IMAGE_BYTES = 10 * 1024 * 1024
TICKET_SECONDS = 300


def now() -> float:
    return time.time()


@dataclass(frozen=True)
class PhoneImage:
    device_id: str
    data: bytes
    mime: str


class ImageTooLarge(Exception):
    pass


class ImageTransfers:
    def __init__(self) -> None:
        self._tickets: Dict[str, Tuple[str, float]] = {}  # device_id -> (ticket, expires_at)
        self._images: Dict[str, PhoneImage] = {}

    def issue_ticket(self, device_id: str) -> str:
        ticket = secrets.token_urlsafe(32)
        self._tickets[device_id] = (ticket, now() + TICKET_SECONDS)
        return ticket

    def redeem_ticket(self, candidate: str) -> Optional[str]:
        """The phone this ticket is for, once; None if it is unknown, used, replaced or expired."""
        for device_id, (ticket, expires_at) in list(self._tickets.items()):
            if secrets.compare_digest(ticket.encode(), candidate.encode()):
                del self._tickets[device_id]
                return device_id if now() < expires_at else None
        return None

    def put(self, device_id: str, data: bytes, mime: str) -> str:
        image_id = secrets.token_urlsafe(32)
        self._images[image_id] = PhoneImage(device_id, data, mime)
        return image_id

    def claim(self, image_id: str, device_id: str) -> Optional[PhoneImage]:
        """The image, once, and only for the phone it is meant for."""
        image = self._images.get(image_id)
        if image is None or image.device_id != device_id:
            return None
        return self._images.pop(image_id)

    def discard(self, image_id: str) -> None:
        self._images.pop(image_id, None)


transfers = ImageTransfers()


def image_mime(data: bytes) -> Optional[str]:
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if data.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    return None


async def read_bounded(chunks: AsyncIterator[bytes]) -> bytes:
    """The whole body, given up on as soon as it passes the limit, whatever length it declared."""
    data = bytearray()
    async for chunk in chunks:
        data += chunk
        if len(data) > MAX_IMAGE_BYTES:
            raise ImageTooLarge
    return bytes(data)
