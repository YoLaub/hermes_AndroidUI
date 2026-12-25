"""Serialize work that must not interleave for one key (a proposal, an idempotency key).

The API runs as a single uvicorn process whose sync endpoints share a thread pool, so an
in-process lock is enough to stop two requests on the same key from both passing a
"has this happened yet?" check. Locks are striped by key hash: unrelated keys may share one,
which only costs a short wait, and nothing needs cleaning up.
"""

import threading
from contextlib import AbstractContextManager, nullcontext

_STRIPES = tuple(threading.Lock() for _ in range(64))


def lock_for(*key_parts: str) -> threading.Lock:
    return _STRIPES[hash(key_parts) % len(_STRIPES)]


def idempotent(parent_id: str, idempotency_key: str | None) -> AbstractContextManager[object]:
    """Hold the key's lock across check, work and remember; a no-op without a key."""
    if not idempotency_key:
        return nullcontext()
    return lock_for("idempotency", parent_id, idempotency_key)
