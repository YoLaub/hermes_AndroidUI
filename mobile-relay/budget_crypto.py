"""Encryption at rest of budget.db (SPEC-bank-sync §4).

The key is 64 hex characters in a file on the relay volume, readable by the relay only. It is never logged, never
put in an error message, never passed through environment variables (only the file's path is)."""
from __future__ import annotations

import os
import stat
from typing import Optional

import sqlcipher3
from budget_store import _HEX_KEY, BudgetStore

_PLAIN_HEADER = b"SQLite format 3\x00"


def read_owner_only(path: str) -> Optional[str]:
    """The text of the secret file [path] (stripped), or None when it does not exist. Refuses a file others can read."""
    try:
        mode = os.stat(path).st_mode
    except FileNotFoundError:
        return None
    if mode & (stat.S_IRWXG | stat.S_IRWXO):
        raise ValueError(f"{path} must be readable by its owner only (chmod 600)")
    with open(path, encoding="ascii", errors="replace") as file:
        return file.read().strip()


def load_key(path: str) -> Optional[str]:
    """The key in [path], or None when there is no such file. Refuses a malformed key or a file others can read."""
    key = read_owner_only(path)
    if key is None:
        return None
    if not _HEX_KEY.fullmatch(key):
        raise ValueError(f"{path} must hold 64 lowercase hex characters")
    return key


def is_plain(path: str) -> bool:
    """True when [path] is an unencrypted SQLite file."""
    try:
        with open(path, "rb") as file:
            return file.read(len(_PLAIN_HEADER)) == _PLAIN_HEADER
    except FileNotFoundError:
        return False


def encrypt_in_place(path: str, key: str) -> None:
    """Rewrites the plain file [path] encrypted with [key]. The clear file is replaced, no copy is kept."""
    if not _HEX_KEY.fullmatch(key):
        raise ValueError("the budget key must be 64 lowercase hex characters")
    target = path + ".encrypting"
    if os.path.exists(target):
        os.remove(target)
    conn = sqlcipher3.connect(path)
    try:
        conn.execute(f"ATTACH DATABASE ? AS encrypted KEY \"x'{key}'\"", (target,))
        conn.execute("SELECT sqlcipher_export('encrypted')")
        conn.execute("DETACH DATABASE encrypted")
    finally:
        conn.close()
    with open(target, "rb+") as file:
        os.fsync(file.fileno())
    os.chmod(target, stat.S_IMODE(os.stat(path).st_mode))
    os.replace(target, path)


def open_store(path: str, key_file: str) -> BudgetStore:
    """The relay's budget store: encrypted when [key_file] exists, after encrypting an old plain file once."""
    key = load_key(key_file)
    if key is not None and is_plain(path):
        encrypt_in_place(path, key)
    return BudgetStore(path, key=key)
