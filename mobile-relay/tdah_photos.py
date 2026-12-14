"""Photo files of the TDAH app (issue #61, SPEC-tdah-hermes §12.2).

A photo drop is stored by the relay, in its own folder next to the TDAH database, and kept as long as the capture
that points to it exists; undoing the drop deletes the file (decided 2026-12-14). A chat attachment in the WebUI is
only a passing copy for the agent to look at, since the WebUI deletes attachments with their conversation.

A file_ref is an opaque name made here (32 hex characters and the image extension), never a path given by a client.
"""
import os
import re
import time
import uuid
from typing import Iterable

MAX_PHOTO_BYTES = 10 * 1024 * 1024

_TYPES = {
    "image/jpeg": (".jpg", lambda b: b.startswith(b"\xff\xd8\xff")),
    "image/png": (".png", lambda b: b.startswith(b"\x89PNG\r\n\x1a\n")),
    "image/webp": (".webp", lambda b: len(b) >= 12 and b[:4] == b"RIFF" and b[8:12] == b"WEBP"),
}
_REF = re.compile(r"^[0-9a-f]{32}\.(jpg|png|webp)$")


class PhotoRejected(ValueError):
    """Not an accepted image, too large, or not a ref this store made."""


class PhotoStore:
    def __init__(self, directory: str):
        self.directory = directory

    def save(self, data: bytes, mime: str) -> str:
        kind = _TYPES.get((mime or "").split(";")[0].strip().lower())
        if kind is None:
            raise PhotoRejected("only JPEG, PNG or WebP photos are accepted")
        if len(data) > MAX_PHOTO_BYTES:
            raise PhotoRejected(f"photo larger than {MAX_PHOTO_BYTES // (1024 * 1024)} MB")
        extension, matches = kind
        if not data or not matches(data):
            raise PhotoRejected("the file content does not match its image type")
        os.makedirs(self.directory, exist_ok=True)
        ref = uuid.uuid4().hex + extension
        temporary = self._file(ref) + ".part"
        with open(temporary, "wb") as out:
            out.write(data)
        os.replace(temporary, self._file(ref))
        return ref

    def path(self, ref: str) -> str:
        if not isinstance(ref, str) or not _REF.match(ref):
            raise PhotoRejected("not a photo ref")
        return self._file(ref)

    def exists(self, ref: str) -> bool:
        try:
            return os.path.isfile(self.path(ref))
        except PhotoRejected:
            return False

    def delete(self, ref: str) -> bool:
        if not self.exists(ref):
            return False
        os.remove(self.path(ref))
        return True

    def purge_orphans(self, referenced: Iterable[str], older_than_seconds: int) -> list:
        """Deletes photos no capture points to and older than the given age (an upload whose drop never came);
        returns their refs. A recent one is left alone: its drop may still be on its way."""
        if not os.path.isdir(self.directory):
            return []
        keep = set(referenced)
        cutoff = time.time() - older_than_seconds
        purged = []
        for name in sorted(os.listdir(self.directory)):
            if _REF.match(name) and name not in keep and os.path.getmtime(self._file(name)) < cutoff:
                os.remove(self._file(name))
                purged.append(name)
        return purged

    def _file(self, ref: str) -> str:
        return os.path.join(self.directory, ref)
