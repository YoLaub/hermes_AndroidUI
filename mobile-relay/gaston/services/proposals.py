import json
import sqlite3
from pathlib import Path

from gaston.domain.intents import Proposal
from gaston.services.gestures import ensure_schema, log_change, row_of
from gaston.services.lazy import LazyStore


class MealPlanSlotNotFound(ValueError):
    """Raised by `swap_meal_plan_slots` when a requested slot does not exist in
    the proposal's meal plan — either the proposal has no `meal_plan` at all, or
    the (date, meal_type) pair is not one of its fourteen meals."""


class SQLiteProposalStore:
    def __init__(self, database_path: str | Path) -> None:
        self._database_path = Path(database_path)
        self._database_path.parent.mkdir(parents=True, exist_ok=True)
        self._initialize()

    def _connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self._database_path)
        connection.row_factory = sqlite3.Row
        return connection

    @property
    def database_path(self) -> Path:
        """The configured state database, shared by durable family stores."""
        return self._database_path

    def _initialize(self) -> None:
        with self._connect() as connection:
            ensure_schema(connection)
            connection.executescript(
                """
                CREATE TABLE IF NOT EXISTS proposals (
                    proposal_id TEXT PRIMARY KEY,
                    owner_parent_id TEXT NOT NULL,
                    effect TEXT NOT NULL,
                    details_json TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS confirmations (
                    proposal_id TEXT PRIMARY KEY,
                    confirmed_by TEXT NOT NULL,
                    confirmed_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    FOREIGN KEY (proposal_id) REFERENCES proposals(proposal_id)
                );
                CREATE TABLE IF NOT EXISTS rejections (
                    proposal_id TEXT PRIMARY KEY,
                    rejected_by TEXT NOT NULL,
                    rejected_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    FOREIGN KEY (proposal_id) REFERENCES proposals(proposal_id)
                );
                """
            )

    def save(self, proposal: Proposal) -> Proposal:
        with self._connect() as connection:
            self._insert(connection, proposal)
        return proposal

    def save_confirmed(self, proposal: Proposal, *, change_id: str) -> Proposal:
        """Store what a parent decided themselves: never pending, not even for an instant, and undoable."""
        with self._connect() as connection:
            self._insert(connection, proposal)
            connection.execute(
                "INSERT INTO confirmations (proposal_id, confirmed_by) VALUES (?, ?)",
                (proposal.proposal_id, proposal.owner_parent_id),
            )
            for table in ("proposals", "confirmations"):
                log_change(connection, change_id=change_id, parent_id=proposal.owner_parent_id, table=table,
                           before=None, after=row_of(connection, table, proposal.proposal_id))
        return proposal

    @staticmethod
    def _insert(connection: sqlite3.Connection, proposal: Proposal) -> None:
        connection.execute(
            "INSERT INTO proposals (proposal_id, owner_parent_id, effect, details_json) VALUES (?, ?, ?, ?)",
            (
                proposal.proposal_id,
                proposal.owner_parent_id,
                proposal.effect,
                json.dumps(proposal.details, ensure_ascii=False, sort_keys=True),
            ),
        )

    def get(self, proposal_id: str) -> Proposal | None:
        with self._connect() as connection:
            row = connection.execute(
                """
                SELECT proposal_id, owner_parent_id, effect, details_json
                FROM proposals WHERE proposal_id = ?
                """,
                (proposal_id,),
            ).fetchone()
        return self._proposal_from_row(row)

    def get_for_parent(self, proposal_id: str, *, parent_id: str) -> Proposal | None:
        with self._connect() as connection:
            row = connection.execute(
                """
                SELECT proposal_id, owner_parent_id, effect, details_json
                FROM proposals WHERE proposal_id = ? AND owner_parent_id = ?
                """,
                (proposal_id, parent_id),
            ).fetchone()
        return self._proposal_from_row(row)

    def list_pending(self) -> list[Proposal]:
        """Every pending proposal — the two parents share one family queue."""
        with self._connect() as connection:
            rows = connection.execute(
                """
                SELECT p.proposal_id, p.owner_parent_id, p.effect, p.details_json
                FROM proposals AS p
                LEFT JOIN confirmations AS c ON c.proposal_id = p.proposal_id
                LEFT JOIN rejections AS r ON r.proposal_id = p.proposal_id
                WHERE c.proposal_id IS NULL AND r.proposal_id IS NULL
                ORDER BY p.rowid ASC
                """
            ).fetchall()
        return [self._proposal_from_row(row) for row in rows]

    def list_confirmations(self) -> list[tuple[Proposal, str]]:
        with self._connect() as connection:
            rows = connection.execute(
                """
                SELECT p.proposal_id, p.owner_parent_id, p.effect, p.details_json, c.confirmed_by
                FROM confirmations AS c
                JOIN proposals AS p ON p.proposal_id = c.proposal_id
                ORDER BY c.confirmed_at ASC, p.rowid ASC
                """
            ).fetchall()
        return [(self._proposal_from_row(row), row["confirmed_by"]) for row in rows]

    def replace_menu_slot(self, proposal_id: str, *, menu_slot: dict[str, object]) -> Proposal | None:
        """Persist a parent's selected placement while the menu proposal is still pending."""
        with self._connect() as connection:
            row = connection.execute(
                "SELECT proposal_id, owner_parent_id, effect, details_json FROM proposals "
                "WHERE proposal_id = ? AND proposal_id NOT IN (SELECT proposal_id FROM confirmations)",
                (proposal_id,),
            ).fetchone()
            proposal = self._proposal_from_row(row)
            if proposal is None or not isinstance(proposal.details.get("recipe"), dict):
                return None
            details = {**proposal.details, "menu_slot": menu_slot}
            connection.execute(
                "UPDATE proposals SET details_json = ? WHERE proposal_id = ?",
                (json.dumps(details, ensure_ascii=False, sort_keys=True), proposal_id),
            )
        return Proposal(
            proposal_id=proposal.proposal_id, status=proposal.status, effect=proposal.effect,
            durable_change_applied=False, details=details, owner_parent_id=proposal.owner_parent_id,
        )

    def confirm_by(self, proposal_id: str, *, confirmed_by: str, as_applied: Proposal | None = None) -> Proposal | None:
        """Confirm a pending proposal on behalf of whichever parent acted.

        [as_applied]: the proposal reduced to what the parent kept, so that the history tells what really happened.
        """
        with self._connect() as connection:
            row = connection.execute(
                "SELECT proposal_id, owner_parent_id, effect, details_json FROM proposals WHERE proposal_id = ?",
                (proposal_id,),
            ).fetchone()
            proposal = self._proposal_from_row(row)
            if proposal is None:
                return None
            self._raise_if_rejected(connection, proposal_id)
            try:
                connection.execute(
                    "INSERT INTO confirmations (proposal_id, confirmed_by) VALUES (?, ?)",
                    (proposal_id, confirmed_by),
                )
            except sqlite3.IntegrityError as error:
                raise ValueError("proposal has already been confirmed") from error
            if as_applied is not None and as_applied != proposal:
                connection.execute(
                    "UPDATE proposals SET effect = ?, details_json = ? WHERE proposal_id = ?",
                    (as_applied.effect, json.dumps(as_applied.details, ensure_ascii=False, sort_keys=True), proposal_id),
                )
                return as_applied
        return proposal

    def reject_by(self, proposal_id: str, *, rejected_by: str) -> Proposal | None:
        """Reject a pending proposal on behalf of whichever parent acted — the family
        queue is shared, so either parent can dismiss what the other saw too. A
        rejected proposal never applies its durable effect and never reappears in
        `list_pending`."""
        with self._connect() as connection:
            row = connection.execute(
                "SELECT proposal_id, owner_parent_id, effect, details_json FROM proposals WHERE proposal_id = ?",
                (proposal_id,),
            ).fetchone()
            proposal = self._proposal_from_row(row)
            if proposal is None:
                return None
            if connection.execute(
                "SELECT 1 FROM confirmations WHERE proposal_id = ?", (proposal_id,)
            ).fetchone():
                raise ValueError("proposal has already been confirmed")
            try:
                connection.execute(
                    "INSERT INTO rejections (proposal_id, rejected_by) VALUES (?, ?)",
                    (proposal_id, rejected_by),
                )
            except sqlite3.IntegrityError as error:
                raise ValueError("proposal has already been rejected") from error
        return proposal

    @staticmethod
    def _raise_if_rejected(connection: sqlite3.Connection, proposal_id: str) -> None:
        if connection.execute("SELECT 1 FROM rejections WHERE proposal_id = ?", (proposal_id,)).fetchone():
            raise ValueError("proposal has already been rejected")

    def list_pending_for_parent(self, *, parent_id: str) -> list[Proposal]:
        with self._connect() as connection:
            rows = connection.execute(
                """
                SELECT p.proposal_id, p.owner_parent_id, p.effect, p.details_json
                FROM proposals AS p
                LEFT JOIN confirmations AS c ON c.proposal_id = p.proposal_id
                LEFT JOIN rejections AS r ON r.proposal_id = p.proposal_id
                WHERE p.owner_parent_id = ? AND c.proposal_id IS NULL AND r.proposal_id IS NULL
                ORDER BY p.rowid ASC
                """,
                (parent_id,),
            ).fetchall()
        return [self._proposal_from_row(row) for row in rows]

    def list_confirmations_for_parent(self, *, parent_id: str) -> list[tuple[Proposal, str]]:
        with self._connect() as connection:
            rows = connection.execute(
                """
                SELECT p.proposal_id, p.owner_parent_id, p.effect, p.details_json, c.confirmed_by
                FROM confirmations AS c
                JOIN proposals AS p ON p.proposal_id = c.proposal_id
                WHERE p.owner_parent_id = ?
                ORDER BY c.confirmed_at ASC, p.rowid ASC
                """,
                (parent_id,),
            ).fetchall()
        return [(self._proposal_from_row(row), row["confirmed_by"]) for row in rows]

    def replace_menu_slot_for_parent(
        self, proposal_id: str, *, parent_id: str, menu_slot: dict[str, object]
    ) -> Proposal | None:
        """Persist a parent's selected placement while the menu proposal is still pending."""
        with self._connect() as connection:
            row = connection.execute(
                "SELECT proposal_id, owner_parent_id, effect, details_json FROM proposals "
                "WHERE proposal_id = ? AND owner_parent_id = ? AND proposal_id NOT IN (SELECT proposal_id FROM confirmations)",
                (proposal_id, parent_id),
            ).fetchone()
            proposal = self._proposal_from_row(row)
            if proposal is None or not isinstance(proposal.details.get("recipe"), dict):
                return None
            details = {**proposal.details, "menu_slot": menu_slot}
            connection.execute("UPDATE proposals SET details_json = ? WHERE proposal_id = ?", (json.dumps(details, ensure_ascii=False, sort_keys=True), proposal_id))
        return Proposal(
            proposal_id=proposal.proposal_id, status=proposal.status, effect=proposal.effect,
            durable_change_applied=False, details=details, owner_parent_id=proposal.owner_parent_id,
        )

    def confirm(self, proposal_id: str, *, parent_id: str) -> Proposal | None:
        with self._connect() as connection:
            row = connection.execute(
                """
                SELECT proposal_id, owner_parent_id, effect, details_json
                FROM proposals WHERE proposal_id = ? AND owner_parent_id = ?
                """,
                (proposal_id, parent_id),
            ).fetchone()
            proposal = self._proposal_from_row(row)
            if proposal is None:
                return None
            self._raise_if_rejected(connection, proposal_id)
            try:
                connection.execute(
                    "INSERT INTO confirmations (proposal_id, confirmed_by) VALUES (?, ?)",
                    (proposal_id, parent_id),
                )
            except sqlite3.IntegrityError as error:
                raise ValueError("proposal has already been confirmed") from error
        return proposal

    def swap_meal_plan_slots(
        self, proposal_id: str, *, first: tuple[str, str], second: tuple[str, str]
    ) -> Proposal | None:
        """Exchange the recipe held by two slots of a still-pending weekly-plan
        proposal's own draft — mutating the draft in place rather than creating a
        derived proposal (see app-gaston-hermes/SPEC-gaston-hermes.md §5, "Échanger deux
        repas d'un plan hebdomadaire en attente"). Confirming the proposal
        afterwards writes exactly this swapped order; nothing durable
        changes here.

        Returns `None` if the proposal does not exist, or is no longer pending
        (confirmed or rejected) — a swap is a draft-only operation. Raises
        `MealPlanSlotNotFound` if either slot is not one of the plan's meals,
        including when the proposal has no meal plan at all. Neither case writes
        anything.
        """
        with self._connect() as connection:
            row = connection.execute(
                "SELECT proposal_id, owner_parent_id, effect, details_json FROM proposals "
                "WHERE proposal_id = ? AND proposal_id NOT IN (SELECT proposal_id FROM confirmations) "
                "AND proposal_id NOT IN (SELECT proposal_id FROM rejections)",
                (proposal_id,),
            ).fetchone()
            proposal = self._proposal_from_row(row)
            if proposal is None:
                return None
            meal_plan = proposal.details.get("meal_plan")
            if not isinstance(meal_plan, list):
                raise MealPlanSlotNotFound(f"proposal {proposal_id} has no meal plan to swap slots in")
            indexed = {(meal.get("date"), meal.get("meal_type")): index for index, meal in enumerate(meal_plan)}
            for slot in (first, second):
                if slot not in indexed:
                    raise MealPlanSlotNotFound(f"slot {slot} is not part of this proposal's meal plan")
            updated_meal_plan = [dict(meal) for meal in meal_plan]
            first_index, second_index = indexed[first], indexed[second]
            first_meal, second_meal = updated_meal_plan[first_index], updated_meal_plan[second_index]
            swappable_fields = ("recipe_name", "technical_sheet")
            for field in swappable_fields:
                first_meal[field], second_meal[field] = second_meal.get(field), first_meal.get(field)
            details = {**proposal.details, "meal_plan": updated_meal_plan}
            connection.execute(
                "UPDATE proposals SET details_json = ? WHERE proposal_id = ?",
                (json.dumps(details, ensure_ascii=False, sort_keys=True), proposal_id),
            )
        return Proposal(
            proposal_id=proposal.proposal_id, status=proposal.status, effect=proposal.effect,
            durable_change_applied=False, details=details, owner_parent_id=proposal.owner_parent_id,
        )

    @staticmethod
    def _proposal_from_row(row: sqlite3.Row | None) -> Proposal | None:
        if row is None:
            return None
        return Proposal(
            proposal_id=row["proposal_id"],
            status="pending_confirmation",
            effect=row["effect"],
            durable_change_applied=False,
            details=json.loads(row["details_json"]),
            owner_parent_id=row["owner_parent_id"],
        )


proposal_store = LazyStore(SQLiteProposalStore)
