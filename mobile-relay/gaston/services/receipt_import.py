"""Private receipt upload staging boundary; receipt content is never interpreted here."""

import os
import stat
import tempfile
from collections.abc import Callable
from pathlib import Path
from typing import BinaryIO, Final

from fastapi import UploadFile

from gaston.domain.receipts import ReceiptReasoningResult
from gaston.reasoning.receipt_raster import InvalidReceiptPdf

MAX_RECEIPT_BYTES: Final = 5 * 1024 * 1024
CHUNK_SIZE: Final = 64 * 1024
_ALLOWED_TYPES: Final = {"application/pdf": ".pdf", "image/jpeg": ".jpg", "image/png": ".png"}
_ALLOWED_EXTENSIONS: Final = {".pdf": "application/pdf", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png"}
_MAGIC_SIGNATURES: Final = {"application/pdf": b"%PDF-", "image/jpeg": b"\xff\xd8\xff", "image/png": b"\x89PNG\r\n\x1a\n"}


class InvalidReceipt(ValueError):
    pass


class ReceiptTooLarge(ValueError):
    pass


class ReceiptImportUnavailable(RuntimeError):
    pass


def import_receipt(upload: UploadFile, *, proposer: Callable[[Path, str], dict[str, object]]) -> ReceiptReasoningResult:
    """Stage one validated upload privately, call reasoning, and erase it in all cases."""
    extension, declared_type = _validated_upload_type(upload)
    temporary_directory: Path | None = None
    temporary_path: Path | None = None
    identity: tuple[int, int] | None = None
    try:
        temporary_directory = Path(tempfile.mkdtemp(prefix="receipt-", dir=_temporary_directory()))
        _make_private(temporary_directory, 0o700)
        directory_stat = temporary_directory.stat()
        identity = (directory_stat.st_dev, directory_stat.st_ino)
        temporary_path = temporary_directory / f"source{extension}"
        with temporary_path.open("xb") as destination:
            _make_private(temporary_path, 0o600)
            if _copy_with_limit(upload, destination, _MAGIC_SIGNATURES[declared_type]) == 0:
                raise InvalidReceipt("receipt must not be empty")
        return ReceiptReasoningResult.model_validate(proposer(temporary_path, declared_type))
    except (InvalidReceipt, ReceiptTooLarge):
        raise
    except InvalidReceiptPdf as error:  # sending the same file again would not help
        raise InvalidReceipt("receipt PDF cannot be read") from error
    except Exception as error:
        raise ReceiptImportUnavailable("receipt import unavailable") from error
    finally:
        if temporary_directory is not None:
            try:
                _cleanup_private_directory(temporary_directory, temporary_path, identity)
            except OSError as error:
                raise ReceiptImportUnavailable("receipt import unavailable") from error


def _cleanup_private_directory(directory: Path, source: Path | None, expected_identity: tuple[int, int] | None = None) -> None:
    flags = os.O_RDONLY | getattr(os, "O_DIRECTORY", 0) | getattr(os, "O_NOFOLLOW", 0)
    try:
        parent_fd = os.open(directory.parent, flags)
    except FileNotFoundError:
        return
    try:
        directory_fd = os.open(directory.name, flags, dir_fd=parent_fd)
    except FileNotFoundError:
        os.close(parent_fd)
        return
    try:
        current = os.fstat(directory_fd)
        if not stat.S_ISDIR(current.st_mode) or (expected_identity is not None and (current.st_dev, current.st_ino) != expected_identity):
            raise OSError("receipt directory changed")
        for entry in os.listdir(directory_fd):
            entry_stat = os.stat(entry, dir_fd=directory_fd, follow_symlinks=False)
            if stat.S_ISDIR(entry_stat.st_mode) and not stat.S_ISLNK(entry_stat.st_mode):
                raise OSError("unexpected receipt child directory")
            os.unlink(entry, dir_fd=directory_fd)
        current_stat = os.stat(directory.name, dir_fd=parent_fd, follow_symlinks=False)
        if (current_stat.st_dev, current_stat.st_ino) != (current.st_dev, current.st_ino):
            raise OSError("receipt directory changed")
        os.rmdir(directory.name, dir_fd=parent_fd)
    except OSError:
        if source is not None:
            _truncate_receipt(source.name, directory_fd)
        raise
    finally:
        os.close(directory_fd)
        os.close(parent_fd)


def _truncate_receipt(name: str, directory_fd: int) -> None:
    try:
        fd = os.open(name, os.O_RDWR | getattr(os, "O_NOFOLLOW", 0), dir_fd=directory_fd)
        try:
            os.ftruncate(fd, 0)
            os.fsync(fd)
        finally:
            os.close(fd)
    except OSError:
        pass


def _validated_upload_type(upload: UploadFile) -> tuple[str, str]:
    if not upload.filename:
        raise InvalidReceipt("receipt filename is required")
    extension = Path(upload.filename).suffix.lower()
    declared_type = upload.content_type
    if extension not in _ALLOWED_EXTENSIONS or declared_type != _ALLOWED_EXTENSIONS[extension]:
        raise InvalidReceipt("receipt type is not allowed")
    return _ALLOWED_TYPES[declared_type], declared_type


def _temporary_directory() -> Path:
    configured = os.getenv("GASTON_RECEIPT_TEMP_DIR")
    directory = Path(configured) if configured else Path(tempfile.gettempdir()) / "gaston-receipts"
    directory.mkdir(parents=True, exist_ok=True, mode=0o700)
    info = os.lstat(directory)
    if not stat.S_ISDIR(info.st_mode) or stat.S_ISLNK(info.st_mode):
        raise OSError("receipt temporary directory is invalid")
    if os.name != "nt":
        if info.st_uid != os.geteuid():
            raise OSError("receipt temporary directory owner is invalid")
        os.chmod(directory, 0o700)
        if stat.S_IMODE(os.lstat(directory).st_mode) & 0o077:
            raise OSError("receipt temporary directory permissions are invalid")
    return directory


def _copy_with_limit(upload: UploadFile, destination: BinaryIO, signature: bytes) -> int:
    total = 0
    prefix = bytearray()
    while chunk := upload.file.read(CHUNK_SIZE):
        total += len(chunk)
        if total > MAX_RECEIPT_BYTES:
            raise ReceiptTooLarge("receipt exceeds size limit")
        if len(prefix) < len(signature):
            prefix.extend(chunk[: len(signature) - len(prefix)])
        destination.write(chunk)
    if total and bytes(prefix) != signature:
        raise InvalidReceipt("receipt signature is invalid")
    return total


def _make_private(path: Path, mode: int) -> None:
    if os.name != "nt":
        os.chmod(path, mode)
