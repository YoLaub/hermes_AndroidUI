from collections.abc import Awaitable, Callable
from typing import Final

from gaston.services.receipt_import import MAX_RECEIPT_BYTES

MULTIPART_OVERHEAD_BYTES: Final = 1024 * 1024
MAX_RECEIPT_REQUEST_BYTES: Final = MAX_RECEIPT_BYTES + MULTIPART_OVERHEAD_BYTES
_RECEIPT_IMPORT_PATH: Final = "/api/gaston/receipts/imports"
_TOO_LARGE_BODY: Final = b'{"detail":"receipt file is too large"}'

Scope = dict[str, object]
Message = dict[str, object]
Receive = Callable[[], Awaitable[Message]]
Send = Callable[[Message], Awaitable[None]]


class _ReceiptRequestTooLarge(Exception):
    """Raised when a streamed receipt import exceeds its request limit."""


class ReceiptUploadLimitMiddleware:
    """Reject oversized receipt upload requests before multipart parsing."""

    def __init__(self, app: Callable[[Scope, Receive, Send], Awaitable[None]]) -> None:
        self.app = app

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if not _is_receipt_import(scope):
            await self.app(scope, receive, send)
            return

        content_length = _content_length(scope)
        if content_length is not None and content_length > MAX_RECEIPT_REQUEST_BYTES:
            await _send_too_large(send)
            return

        total_bytes = 0
        response_started = False

        async def limited_receive() -> Message:
            nonlocal total_bytes
            message = await receive()
            if message["type"] == "http.request":
                total_bytes += len(message.get("body", b""))
                if total_bytes > MAX_RECEIPT_REQUEST_BYTES:
                    raise _ReceiptRequestTooLarge
            return message

        async def tracked_send(message: Message) -> None:
            nonlocal response_started
            if message["type"] == "http.response.start":
                response_started = True
            await send(message)

        try:
            await self.app(scope, limited_receive, tracked_send)
        except _ReceiptRequestTooLarge:
            if response_started:
                raise
            await _send_too_large(send)


def _is_receipt_import(scope: Scope) -> bool:
    return (
        scope.get("type") == "http"
        and scope.get("method") == "POST"
        and scope.get("path") == _RECEIPT_IMPORT_PATH
    )


def _content_length(scope: Scope) -> int | None:
    for name, value in scope.get("headers", []):
        if name.lower() == b"content-length":
            try:
                return int(value)
            except ValueError:
                return None
    return None


async def _send_too_large(send: Send) -> None:
    await send({"type": "http.response.start", "status": 413, "headers": [(b"content-type", b"application/json")]})
    await send({"type": "http.response.body", "body": _TOO_LARGE_BODY})
