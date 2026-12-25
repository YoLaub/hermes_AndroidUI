import sqlite3
from pathlib import Path

from gaston.services.lazy import LazyStore


class SQLiteIdempotencyStore:
    """Remembers the result of a keyed request so a replay is a no-op (Epic 5, US-5.2).

    The Android app queues non-engaging intentions offline and replays them on reconnect;
    each carries a client-generated key. A replay after a success whose receipt never came
    back must return the same result, not create a duplicate.
    """

    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        self._initialize()

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self._database_path)
        connection.row_factory = sqlite3.Row
        return connection

    def _initialize(self) -> None:
        with self._connect() as connection:
            connection.executescript(
                """
                CREATE TABLE IF NOT EXISTS idempotency_keys (
                    idempotency_key TEXT NOT NULL,
                    parent_id TEXT NOT NULL,
                    kind TEXT NOT NULL,
                    ref TEXT NOT NULL DEFAULT '',
                    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    PRIMARY KEY (idempotency_key, parent_id)
                );
                """
            )

    def lookup(self, *, idempotency_key: str, parent_id: str) -> str | None:
        with self._connect() as connection:
            row = connection.execute(
                "SELECT ref FROM idempotency_keys WHERE idempotency_key = ? AND parent_id = ?",
                (idempotency_key, parent_id),
            ).fetchone()
        return None if row is None else row["ref"]

    def remember(self, *, idempotency_key: str, parent_id: str, kind: str, ref: str = "") -> None:
        with self._connect() as connection:
            connection.execute(
                """
                INSERT INTO idempotency_keys (idempotency_key, parent_id, kind, ref)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (idempotency_key, parent_id) DO NOTHING
                """,
                (idempotency_key, parent_id, kind, ref),
            )

    def was_seen(self, *, idempotency_key: str, parent_id: str) -> bool:
        return self.lookup(idempotency_key=idempotency_key, parent_id=parent_id) is not None


idempotency_store = LazyStore(SQLiteIdempotencyStore)
