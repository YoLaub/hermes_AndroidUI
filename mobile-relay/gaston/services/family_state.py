import sqlite3
from datetime import UTC, datetime
from pathlib import Path

from gaston.domain.family_state import DomainRevision, FamilyStateSnapshot
from gaston.services.lazy import LazyStore

# The fixed set of domains this API tracks change-detection for. Adding a new
# shared resource means adding its name here and bumping it on every durable
# mutation — see app-gaston-hermes/SPEC-gaston-hermes.md §5, "Family state consistency
# (v1)", for which domain a given endpoint belongs to.
KNOWN_FAMILY_DOMAINS: tuple[str, ...] = (
    "recipe_book",
    "inventory",
    "shopping_list",
    "proposals",
    "menu",
)


class SQLiteFamilyStateStore:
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
            connection.execute(
                """
                CREATE TABLE IF NOT EXISTS family_state_revisions (
                    domain TEXT PRIMARY KEY,
                    revision INTEGER NOT NULL,
                    updated_at TEXT NOT NULL
                )
                """
            )

    def bump(self, domain: str) -> DomainRevision:
        """Atomically increment one domain's revision and return the new value.

        Never fails silently: a caller that cannot bump the revision (a storage
        error) should treat that the same as any other durable-write failure —
        the mutation itself may have already succeeded, but staleness detection
        for it did not, and that is worth surfacing rather than swallowing.
        """
        updated_at = datetime.now(UTC).isoformat()
        with self._connect() as connection:
            connection.execute(
                """
                INSERT INTO family_state_revisions (domain, revision, updated_at)
                VALUES (?, 1, ?)
                ON CONFLICT(domain) DO UPDATE SET
                    revision = revision + 1,
                    updated_at = excluded.updated_at
                """,
                (domain, updated_at),
            )
            row = connection.execute(
                "SELECT revision, updated_at FROM family_state_revisions WHERE domain = ?", (domain,)
            ).fetchone()
        return DomainRevision(revision=row["revision"], updated_at=row["updated_at"])

    def snapshot(self) -> FamilyStateSnapshot:
        with self._connect() as connection:
            rows = connection.execute("SELECT domain, revision, updated_at FROM family_state_revisions").fetchall()
        stored = {row["domain"]: DomainRevision(revision=row["revision"], updated_at=row["updated_at"]) for row in rows}
        domains = {domain: stored.get(domain, DomainRevision(revision=0, updated_at=None)) for domain in KNOWN_FAMILY_DOMAINS}
        highest = max((entry.revision for entry in domains.values()), default=0)
        return FamilyStateSnapshot(revision=highest, domains=domains)


family_state_store = LazyStore(SQLiteFamilyStateStore)
