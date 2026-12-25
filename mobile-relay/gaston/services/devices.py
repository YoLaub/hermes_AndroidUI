import sqlite3
from pathlib import Path


class SQLiteDeviceStore:
    """FCM tokens for the two parent devices (Epic 4, US-4.1).

    Keyed by (parent_id, token): re-registering the same token is idempotent, and a
    token that rotates is a new row while the old one is dropped on the next sign-out or
    can be pruned once FCM reports it stale.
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
                CREATE TABLE IF NOT EXISTS parent_devices (
                    parent_id TEXT NOT NULL,
                    fcm_token TEXT NOT NULL,
                    platform TEXT NOT NULL,
                    registered_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    PRIMARY KEY (parent_id, fcm_token)
                );
                """
            )

    def register(self, *, parent_id: str, fcm_token: str, platform: str) -> None:
        with self._connect() as connection:
            connection.execute(
                """
                INSERT INTO parent_devices (parent_id, fcm_token, platform)
                VALUES (?, ?, ?)
                ON CONFLICT (parent_id, fcm_token)
                DO UPDATE SET platform = excluded.platform, registered_at = CURRENT_TIMESTAMP
                """,
                (parent_id, fcm_token, platform),
            )

    def unregister(self, *, parent_id: str, fcm_token: str) -> None:
        with self._connect() as connection:
            connection.execute(
                "DELETE FROM parent_devices WHERE parent_id = ? AND fcm_token = ?",
                (parent_id, fcm_token),
            )

    def delete_token(self, fcm_token: str) -> None:
        """Drop a token FCM reported as gone, whichever parent it belonged to."""
        with self._connect() as connection:
            connection.execute("DELETE FROM parent_devices WHERE fcm_token = ?", (fcm_token,))

    def forget_parent(self, *, parent_id: str) -> None:
        """Stop notifying a parent whose access is revoked."""
        with self._connect() as connection:
            connection.execute("DELETE FROM parent_devices WHERE parent_id = ?", (parent_id,))

    def list_tokens_for_parent(self, *, parent_id: str) -> list[str]:
        with self._connect() as connection:
            rows = connection.execute(
                "SELECT fcm_token FROM parent_devices WHERE parent_id = ? ORDER BY registered_at DESC",
                (parent_id,),
            ).fetchall()
        return [row["fcm_token"] for row in rows]

    def list_all_tokens(self) -> list[str]:
        """Every parent's tokens — a pending-validation push goes to both parents."""
        with self._connect() as connection:
            rows = connection.execute(
                "SELECT DISTINCT fcm_token FROM parent_devices ORDER BY registered_at DESC"
            ).fetchall()
        return [row["fcm_token"] for row in rows]
