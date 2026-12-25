import hashlib
import secrets
import sqlite3
from pathlib import Path

from gaston.services.lazy import LazyStore

MAX_PARENTS = 2


class TooManyParents(ValueError):
    """Two parents already hold a token; one has to be revoked first."""


class SQLiteParentTokenStore:
    """One token per parent, kept as its SHA-256 only (SPEC-gaston-hermes §3)."""

    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        with self._connect() as connection:
            connection.execute(
                """
                CREATE TABLE IF NOT EXISTS parent_tokens (
                    parent_id TEXT PRIMARY KEY,
                    token_hash TEXT NOT NULL UNIQUE,
                    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
                """
            )

    def _connect(self) -> sqlite3.Connection:
        return sqlite3.connect(self._database_path)

    def issue(self, parent_id: str) -> str:
        """A new token for this parent; their previous one stops working at once."""
        token = secrets.token_urlsafe(32)
        with self._connect() as connection:
            connection.execute("BEGIN IMMEDIATE")
            others = connection.execute(
                "SELECT COUNT(*) FROM parent_tokens WHERE parent_id != ?", (parent_id,)
            ).fetchone()[0]
            if others >= MAX_PARENTS:
                raise TooManyParents("two parents already hold a token")
            connection.execute(
                "INSERT INTO parent_tokens (parent_id, token_hash) VALUES (?, ?) ON CONFLICT (parent_id) DO UPDATE "
                "SET token_hash = excluded.token_hash, created_at = CURRENT_TIMESTAMP",
                (parent_id, _hash(token)),
            )
        return token

    def revoke(self, parent_id: str) -> bool:
        with self._connect() as connection:
            return connection.execute("DELETE FROM parent_tokens WHERE parent_id = ?", (parent_id,)).rowcount == 1

    def verify(self, token: str) -> str | None:
        """The parent holding this token, if any."""
        with self._connect() as connection:
            row = connection.execute(
                "SELECT parent_id FROM parent_tokens WHERE token_hash = ?", (_hash(token),)
            ).fetchone()
        return None if row is None else row[0]


def _hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


parent_token_store = LazyStore(SQLiteParentTokenStore)
