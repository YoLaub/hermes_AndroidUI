"""Mario's budget tools on the relay's /mcp endpoint (SPEC-budget-hermes §5).

Only the `mario` profile may use them. Small writes are direct and return a receipt with the change_group_id to undo.
Deletions, merges and batches of more than 10 rows write nothing: they freeze the exact write server side and answer
BUDGET_VALIDATION_REQUIRED with the impact; `budget_confirm` then runs that frozen write once, after the user said
yes in the chat. Errors use INVALID_ARGUMENTS, PROFILE_DENIED and the three BUDGET_* codes of the spec only.
"""
import os
from collections import Counter
from datetime import date as Date
from typing import Callable, Literal, Optional

import budget_views
from budget_crypto import open_store
from budget_store import CATEGORY_COLORS, BudgetStore, IntegrityError, Op, UndoRefused
from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator, model_validator

BUDGET_PROFILE = "mario"
ACTOR = "hermes"
VALIDATION_THRESHOLD = 10  # more rows than this needs the user's validation

Color = Literal[CATEGORY_COLORS]  # type: ignore[valid-type]
ID = {"min_length": 1, "max_length": 64}
LABEL = {"min_length": 1, "max_length": 500}


class BudgetError(Exception):
    def __init__(self, code: str, message: str, payload: Optional[dict] = None):
        super().__init__(f"{code}: {message}")
        self.code = code
        self.message = message
        self.payload = payload


def _iso_date(value: Optional[str]) -> Optional[str]:
    if value is None:
        return value
    try:
        if len(value) != 10:
            raise ValueError
        Date.fromisoformat(value)
    except ValueError:
        raise ValueError("expected a date as YYYY-MM-DD") from None
    return value


class Args(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True)

    @field_validator("date", "due_date", "date_from", "date_to", check_fields=False)
    @classmethod
    def _dates(cls, value):
        return _iso_date(value)


# ── Argument models ──────────────────────────────────────────────────────────

class UpsertAccount(Args):
    """Create an account (name and type required) or, with id, change the given fields only."""
    id: Optional[str] = Field(None, **ID)
    name: Optional[str] = Field(None, **LABEL)
    type: Optional[Literal["checking", "savings"]] = None
    opening_balance: Optional[int] = None


class AddTransaction(Args):
    """Add one transaction. Amount in integer cents, negative for a spending. Use status to_review with a one
    sentence review_hint when the category is doubtful."""
    account_id: str = Field(**ID)
    date: str
    amount: int
    label: str = Field(**LABEL)
    category_id: Optional[str] = None
    kind: Literal["normal", "internal_transfer"] = "normal"
    status: Literal["ok", "to_review"] = "ok"
    review_hint: Optional[str] = Field(default=None, max_length=300)
    source_ref: Optional[str] = Field(default=None, max_length=300)


class UpdateTransaction(Args):
    """Change the given fields of one transaction (category_id null makes it unclassified)."""
    id: str = Field(**ID)
    account_id: Optional[str] = None
    date: Optional[str] = None
    amount: Optional[int] = None
    label: Optional[str] = Field(None, **LABEL)
    category_id: Optional[str] = None
    kind: Optional[Literal["normal", "internal_transfer"]] = None
    status: Optional[Literal["ok", "to_review"]] = None
    review_hint: Optional[str] = Field(default=None, max_length=300)


class ImportRow(Args):
    date: str
    amount: int
    label: str = Field(**LABEL)
    category_id: Optional[str] = None
    kind: Literal["normal", "internal_transfer"] = "normal"
    status: Literal["ok", "to_review"] = "ok"
    review_hint: Optional[str] = Field(default=None, max_length=300)


class AddTransactionsFromImport(Args):
    """Add the rows of one statement or receipt as one undoable group. Lines already in the account (same date,
    amount and label) are skipped, so sending a statement twice adds nothing. For a bank statement, give its
    opening_balance and closing_balance: the import is refused when the lines do not add up to the difference, which
    means a line was missed. More than 10 new rows needs validation."""
    account_id: str = Field(**ID)
    source_ref: str = Field(min_length=1, max_length=300)
    rows: list[ImportRow] = Field(min_length=1, max_length=1000)
    opening_balance: Optional[int] = Field(
        default=None, description="Bank statement only: its opening balance in cents, to prove no line was missed.")
    closing_balance: Optional[int] = Field(
        default=None, description="Bank statement only: its closing balance in cents, with opening_balance.")

    @model_validator(mode="after")
    def _lines_match_the_balances(self):
        if (self.opening_balance is None) != (self.closing_balance is None):
            raise ValueError("give opening_balance and closing_balance together, or neither")
        if self.opening_balance is not None:
            lines = sum(row.amount for row in self.rows)
            moved = self.closing_balance - self.opening_balance
            if lines != moved:
                raise ValueError(
                    f"the {len(self.rows)} lines add up to {lines / 100:.2f} but the statement balances move by "
                    f"{moved / 100:.2f}: {(moved - lines) / 100:+.2f} is missing. Nothing was written; read the "
                    "statement again for the lines you missed or misread, then send every line.")
        return self


PARENT = ("The group this category belongs to, itself a category: e.g. Alimentaire and Vêtements in Courses. One "
          "level only: a group cannot be in a group.")


class CreateCategory(Args):
    """Create a category. Write its description from the history: it is read at every classification."""
    name: str = Field(**LABEL)
    color: Color
    description: str = Field(default="", max_length=2000)
    monthly_budget: Optional[int] = None
    parent_id: Optional[str] = Field(default=None, description=PARENT)


class UpdateCategory(Args):
    """Rename a category or change its description, color, monthly budget, group or archived flag."""
    id: str = Field(**ID)
    name: Optional[str] = Field(None, **LABEL)
    color: Optional[Color] = None
    description: Optional[str] = Field(default=None, max_length=2000)
    monthly_budget: Optional[int] = None
    parent_id: Optional[str] = Field(default=None, description=PARENT + " null takes it out of its group.")
    archived: Optional[bool] = None


class MergeCategories(Args):
    """Merge categories into a target: transactions, recurring items and rules move, sources are deleted.
    Always needs validation."""
    source_ids: list[str] = Field(min_length=1, max_length=50)
    target_id: str = Field(**ID)


class DeleteCategory(Args):
    """Delete a category, moving its transactions and recurring items to reassign_to (null: unclassified; its
    rules are then deleted). Always needs validation."""
    id: str = Field(**ID)
    reassign_to: Optional[str]


class Reclassify(Args):
    """Put every transaction matching the filters into target_category_id. More than 10 rows needs validation."""
    target_category_id: str = Field(**ID)
    label_contains: Optional[str] = Field(default=None, min_length=1, max_length=200)
    category_id: Optional[str] = None
    uncategorized: bool = False
    account_id: Optional[str] = None
    status: Optional[Literal["ok", "to_review"]] = None
    date_from: Optional[str] = None
    date_to: Optional[str] = None


class UpsertRecurring(Args):
    """Create a recurring item (label, amount, day_of_month, account_id required) or change the given fields."""
    id: Optional[str] = Field(None, **ID)
    label: Optional[str] = Field(None, **LABEL)
    amount: Optional[int] = None
    day_of_month: Optional[int] = Field(default=None, ge=1, le=31)
    account_id: Optional[str] = None
    category_id: Optional[str] = None
    active: Optional[bool] = None


class UpsertGoal(Args):
    """Create a savings goal (name and target_amount required) or change the given fields."""
    id: Optional[str] = Field(None, **ID)
    name: Optional[str] = Field(None, **LABEL)
    target_amount: Optional[int] = None
    due_date: Optional[str] = None
    saved_amount: Optional[int] = None
    account_id: Optional[str] = None


class AddCategoryRule(Args):
    """Remember that a label (or pattern) belongs to a category, e.g. Pharmacie -> Santé."""
    match: str = Field(min_length=1, max_length=200)
    category_id: str = Field(**ID)


class Undo(Args):
    """Undo a whole change group from a receipt."""
    change_group_id: str = Field(**ID)


class Confirm(Args):
    """Run a write the user validated in the Budget app, exactly as it was frozen. Once, within 30 minutes."""
    confirmation_id: str = Field(**ID)


class ListCategories(Args):
    """Categories with their descriptions, the category rules and the number of transactions to review."""


class ListAccounts(Args):
    """Accounts with their id (needed by every write), type and balance today in cents."""


class QueryTransactions(Args):
    """Read transactions, most recent first. month as YYYY-MM."""
    month: Optional[str] = Field(default=None, pattern=r"^\d{4}-(0[1-9]|1[0-2])$")
    account_id: Optional[str] = None
    category_id: Optional[str] = None
    status: Optional[Literal["ok", "to_review"]] = None
    limit: int = Field(default=50, ge=1, le=200)


class GetForecast(Args):
    """Day-by-day balance forecast from today: recurring items, known future transactions and the estimated daily
    variable spending; gives the low point and whether an overdraft is expected. scope: checking (default) or all."""
    days: int = Field(default=30, ge=1, le=366)
    scope: Literal["checking", "savings", "all"] = "checking"


class ReviewItem(Args):
    text: str = Field(min_length=1, max_length=300)
    amount: Optional[int] = None
    date: Optional[str] = None


ITEMS = {"default": [], "max_length": 10}


class BankStatus(Args):
    """Read the state of the bank links (SPEC-bank-sync): for each linked bank, its budget account, until when the
    consent runs (valid_until), status (active or expired), last fetch time, last error (BANK_UNAVAILABLE or
    BANK_LINK_EXPIRED) and balance_gap (bank balance minus the budget's, in cents). Read only: linking, unlinking and
    fetching are done by the relay and the Budget app. Bank lines arrive as to_review with source_ref bank:<bank>."""


class PublishReview(Args):
    """Publish the fortnightly review to the Budget app, which notifies the user. Write only your comments, short
    and in French: the relay adds the figures itself (balances at period_end, income, spending, lines to review,
    15-day forecast). watch: what deserves attention (price changes, missing or unknown debits, notable category
    gaps); todo: what the user has to do; upcoming: due dates in the next 15 days; pending: open points carried
    over. Amounts in cents, dates as YYYY-MM-DD. status provisional when a statement of the period is missing."""
    period_start: str
    period_end: str
    status: Literal["complete", "provisional"]
    headline: str = Field(min_length=1, max_length=200)
    watch: list[ReviewItem] = Field(**ITEMS)
    todo: list[ReviewItem] = Field(**ITEMS)
    upcoming: list[ReviewItem] = Field(**ITEMS)
    pending: list[ReviewItem] = Field(**ITEMS)

    @field_validator("period_start", "period_end")
    @classmethod
    def _period_dates(cls, value):
        return _iso_date(value)

    @model_validator(mode="after")
    def _period(self):
        if self.period_end < self.period_start:
            raise ValueError("period_end is before period_start")
        return self


MODELS: dict[str, type[Args]] = {
    "budget_upsert_account": UpsertAccount,
    "budget_add_transaction": AddTransaction,
    "budget_update_transaction": UpdateTransaction,
    "budget_add_transactions_from_import": AddTransactionsFromImport,
    "budget_create_category": CreateCategory,
    "budget_update_category": UpdateCategory,
    "budget_merge_categories": MergeCategories,
    "budget_delete_category": DeleteCategory,
    "budget_reclassify": Reclassify,
    "budget_upsert_recurring": UpsertRecurring,
    "budget_upsert_goal": UpsertGoal,
    "budget_add_category_rule": AddCategoryRule,
    "budget_undo": Undo,
    "budget_confirm": Confirm,
    "budget_list_categories": ListCategories,
    "budget_list_accounts": ListAccounts,
    "budget_query_transactions": QueryTransactions,
    "budget_get_forecast": GetForecast,
    "budget_publish_review": PublishReview,
    "budget_bank_status": BankStatus,
}

# Tools that only the Budget app may run: the user's own validation of a frozen write.
APP_ONLY = {"budget_confirm"}

TOOLS = [
    {"name": name, "description": " ".join((model.__doc__ or "").split()), "inputSchema": model.model_json_schema()}
    for name, model in MODELS.items() if name not in APP_ONLY
]


def _bools_as_ints(values: dict) -> dict:
    return {k: int(v) if isinstance(v, bool) else v for k, v in values.items()}


def _line_key(transaction: dict) -> tuple:
    return transaction["date"], transaction["amount"], " ".join(transaction["label"].split()).casefold()


def _impact(transactions: list) -> dict:
    dates = sorted(t["date"] for t in transactions)
    return {"rows": len(transactions), "from": dates[0] if dates else None, "to": dates[-1] if dates else None,
            "amount": sum(t["amount"] for t in transactions)}


class BudgetTools:
    """`actor` is who writes: "hermes" for Mario's MCP tools, "user" for the Budget app. From the app (the user's own
    gesture), a merge of at most 10 transactions runs directly, as the spec's app routes say."""

    def __init__(self, store: BudgetStore, actor: str = ACTOR):
        self.store = store
        self.actor = actor
        self._handlers: dict[str, Callable] = {
            "budget_upsert_account": self._upsert_account,
            "budget_add_transaction": self._add_transaction,
            "budget_update_transaction": self._update_transaction,
            "budget_add_transactions_from_import": self._add_from_import,
            "budget_create_category": self._create_category,
            "budget_update_category": self._update_category,
            "budget_merge_categories": self._merge_categories,
            "budget_delete_category": self._delete_category,
            "budget_reclassify": self._reclassify,
            "budget_upsert_recurring": self._upsert_recurring,
            "budget_upsert_goal": self._upsert_goal,
            "budget_add_category_rule": self._add_category_rule,
            "budget_undo": self._undo,
            "budget_confirm": self._confirm,
            "budget_list_categories": self._list_categories,
            "budget_list_accounts": self._list_accounts,
            "budget_query_transactions": self._query_transactions,
            "budget_get_forecast": self._get_forecast,
            "budget_publish_review": self._publish_review,
            "budget_bank_status": self._bank_status,
        }

    def call(self, profile: str, name: str, arguments: dict) -> dict:
        if str(profile or "").strip().lower() != BUDGET_PROFILE:
            raise BudgetError("PROFILE_DENIED", f"budget tools are reserved to the {BUDGET_PROFILE} profile")
        if name in APP_ONLY:
            raise BudgetError("INVALID_ARGUMENTS", "only the user confirms a validation, from the Budget app")
        return self.run(name, arguments)

    def run(self, name: str, arguments: dict) -> dict:
        """Validates and runs one tool as this instance's actor, without the profile check (the caller did it)."""
        model = MODELS.get(name)
        if model is None:
            raise BudgetError("INVALID_ARGUMENTS", f"unknown budget tool: {name}")
        try:
            args = model.model_validate(arguments if isinstance(arguments, dict) else {})
        except ValidationError as error:
            details = "; ".join(f"{'.'.join(map(str, e['loc'])) or 'arguments'}: {e['msg']}" for e in error.errors())
            raise BudgetError("INVALID_ARGUMENTS", details) from None
        try:
            return self._handlers[name](args)
        except LookupError as error:
            raise BudgetError("BUDGET_NOT_FOUND", str(error).strip("'\"")) from None
        except UndoRefused as error:
            raise BudgetError("BUDGET_UNDO_REFUSED", str(error)) from None
        except IntegrityError as error:
            raise BudgetError("INVALID_ARGUMENTS", f"rejected by the budget schema: {error}") from None

    # ── Helpers ──────────────────────────────────────────────────────────────

    def _require(self, entity: str, entity_id: Optional[str]) -> None:
        if entity_id is not None and self.store.get(entity, entity_id) is None:
            raise LookupError(f"{entity} {entity_id} not found")

    def _receipt(self, group: str, rows: int, summary: str, entity_id: Optional[str] = None) -> dict:
        receipt = {"change_group_id": group, "rows": rows, "summary": summary}
        if entity_id is not None:
            receipt["id"] = entity_id
        return receipt

    def _write_one(self, op: Op, summary: str) -> dict:
        group = self.store.apply(self.actor, [op])
        return self._receipt(group, 1, summary, self.store.changes(group)[0]["entity_id"])

    def _upsert(self, entity: str, args: Args, required: tuple, summary: str) -> dict:
        values = _bools_as_ints(args.model_dump(exclude_unset=True, exclude={"id"}))
        if args.id is None:
            missing = [field for field in required if values.get(field) is None]
            if missing:
                raise BudgetError("INVALID_ARGUMENTS", f"missing to create the {entity}: {', '.join(missing)}")
            return self._write_one(Op.insert(entity, values), f"{summary} created")
        self._require(entity, args.id)
        return self._write_one(Op.update(entity, args.id, values), f"{summary} updated")

    def _validation_required(self, tool: str, arguments: dict, impact: dict, question: str) -> None:
        confirmation_id = self.store.create_pending(tool, arguments, impact, actor=self.actor, question=question)
        next_step = "Nothing was written. The user validates or rejects it with the buttons of the Budget app; " \
                    "you cannot confirm it yourself."
        raise BudgetError("BUDGET_VALIDATION_REQUIRED", f"{question} {next_step}",
                          {"confirmation_id": confirmation_id, "impact": impact, "question": question,
                           "next": next_step})

    # ── Direct writes ────────────────────────────────────────────────────────

    def _upsert_account(self, args: UpsertAccount) -> dict:
        return self._upsert("account", args, ("name", "type"), "account")

    def _add_transaction(self, args: AddTransaction) -> dict:
        self._require("account", args.account_id)
        self._require("category", args.category_id)
        values = {**args.model_dump(exclude_none=True), "source": "hermes"}
        return self._write_one(Op.insert("transactions", values), f"transaction {args.label} added")

    def _update_transaction(self, args: UpdateTransaction) -> dict:
        self._require("transactions", args.id)
        self._require("account", args.account_id)
        self._require("category", args.category_id)
        values = args.model_dump(exclude_unset=True, exclude={"id"})
        return self._write_one(Op.update("transactions", args.id, values), "transaction updated")

    def _add_from_import(self, args: AddTransactionsFromImport) -> dict:
        self._require("account", args.account_id)
        for row in args.rows:
            self._require("category", row.category_id)
        new_rows = self._new_rows(args)
        if len(new_rows) > VALIDATION_THRESHOLD:
            impact = _impact([row.model_dump() for row in new_rows])
            self._validation_required("budget_add_transactions_from_import", args.model_dump(), impact,
                                      f"Add {impact['rows']} transactions from {args.source_ref}?")
        return self._run_import(args)

    def _new_rows(self, args: AddTransactionsFromImport) -> list:
        """The rows not yet in the account. A line already there (same date, amount and label, ignoring case and
        spacing) is skipped, once per copy: a statement with two identical lines adds the second one only if the
        account holds a single copy."""
        present = Counter(_line_key(t) for t in self.store.rows("transactions", account_id=args.account_id))
        new_rows = []
        for row in args.rows:
            key = _line_key(row.model_dump())
            if present[key]:
                present[key] -= 1
            else:
                new_rows.append(row)
        return new_rows

    def _run_import(self, args: AddTransactionsFromImport, author: Optional[str] = None) -> dict:
        new_rows = self._new_rows(args)
        skipped = len(args.rows) - len(new_rows)
        summary = f"{len(new_rows)} transactions imported from {args.source_ref}"
        if skipped:
            summary += f", {skipped} already present skipped"
        if not new_rows:
            return {"change_group_id": None, "rows": 0, "skipped": skipped, "summary": summary}
        ops = [Op.insert("transactions", {**row.model_dump(exclude_none=True), "account_id": args.account_id,
                                          "source": "import", "source_ref": args.source_ref})
               for row in new_rows]
        group = self.store.apply(author or self.actor, ops)
        return {**self._receipt(group, len(ops), summary), "skipped": skipped}

    def import_bank_lines(self, account_id: str, aspsp: str, lines: list) -> dict:
        """Fetched bank lines (SPEC-bank-sync §3): each enters once, as `to_review`, in one undoable group.

        A line is skipped when its bank reference is already on the account, or when the account holds the same line
        (date, amount, label) entered another way, e.g. from a statement. No validation step: every line waits for
        the household's review anyway. Written by the relay, not through Mario's tools."""
        self._require("account", account_id)
        rows = self.store.rows("transactions", account_id=account_id)
        known = {t["external_id"] for t in rows if t.get("external_id")}
        present = Counter(_line_key(t) for t in rows if not t.get("external_id"))
        new_lines = []
        for bank_line in lines:
            if bank_line["external_id"] in known:
                continue
            key = _line_key(bank_line)
            if present[key]:
                present[key] -= 1
                continue
            known.add(bank_line["external_id"])
            new_lines.append(bank_line)
        skipped = len(lines) - len(new_lines)
        summary = f"{len(new_lines)} bank transactions from {aspsp}"
        if skipped:
            summary += f", {skipped} already present skipped"
        if not new_lines:
            return {"change_group_id": None, "rows": 0, "skipped": skipped, "summary": summary}
        ops = [Op.insert("transactions", {"account_id": account_id, "date": b["date"], "amount": b["amount"],
                                          "label": b["label"][:LABEL["max_length"]], "external_id": b["external_id"], "status": "to_review",
                                          "source": "import", "source_ref": f"bank:{aspsp}"})
               for b in new_lines]
        group = self.store.apply(ACTOR, ops)
        return {**self._receipt(group, len(ops), summary), "skipped": skipped}

    def _create_category(self, args: CreateCategory) -> dict:
        self._check_group(None, args.parent_id)
        return self._write_one(Op.insert("category", args.model_dump(exclude_none=True)),
                               f"category {args.name} created")

    def _update_category(self, args: UpdateCategory) -> dict:
        self._require("category", args.id)
        if "parent_id" in args.model_fields_set:
            self._check_group(args.id, args.parent_id)
        values = _bools_as_ints(args.model_dump(exclude_unset=True, exclude={"id"}))
        return self._write_one(Op.update("category", args.id, values), "category updated")

    def _check_group(self, category_id: Optional[str], parent_id: Optional[str]) -> None:
        """Groups have one level: the parent is a top-level category, and a category holding others stays on top."""
        if parent_id is None:
            return
        if parent_id == category_id:
            raise BudgetError("INVALID_ARGUMENTS", "a category cannot be its own group")
        self._require("category", parent_id)
        if self.store.get("category", parent_id)["parent_id"] is not None:
            raise BudgetError("INVALID_ARGUMENTS", "the group is itself in a group: groups have one level only")
        if category_id is not None and self.store.rows("category", parent_id=category_id):
            raise BudgetError("INVALID_ARGUMENTS", "this category is a group: take its categories out first")

    def _upsert_recurring(self, args: UpsertRecurring) -> dict:
        self._require("account", args.account_id)
        self._require("category", args.category_id)
        return self._upsert("recurring", args, ("label", "amount", "day_of_month", "account_id"), "recurring item")

    def _upsert_goal(self, args: UpsertGoal) -> dict:
        self._require("account", args.account_id)
        return self._upsert("goal", args, ("name", "target_amount"), "goal")

    def _add_category_rule(self, args: AddCategoryRule) -> dict:
        self._require("category", args.category_id)
        return self._write_one(Op.insert("category_rule", args.model_dump()), f"rule {args.match} added")

    def _undo(self, args: Undo) -> dict:
        rows = len(self.store.changes(args.change_group_id))
        self.store.undo(args.change_group_id, actor=self.actor)
        return {"change_group_id": args.change_group_id, "rows": rows, "summary": "change group undone"}

    # ── Writes that need validation ──────────────────────────────────────────

    def _merge_categories(self, args: MergeCategories) -> dict:
        sources = list(dict.fromkeys(args.source_ids))
        if args.target_id in sources:
            raise BudgetError("INVALID_ARGUMENTS", "the target cannot be one of the merged categories")
        for category_id in (*sources, args.target_id):
            self._require("category", category_id)
        impact = _impact([t for c in sources for t in self.store.find_transactions(category_id=c)])
        if self.actor == "user" and impact["rows"] <= VALIDATION_THRESHOLD:
            return self._run_merge(sources, args.target_id, self.actor)
        self._validation_required("budget_merge_categories", {"source_ids": sources, "target_id": args.target_id},
                                  impact, f"Merge {len(sources)} categories ({impact['rows']} transactions)?")

    def _delete_category(self, args: DeleteCategory) -> dict:
        self._require("category", args.id)
        self._require("category", args.reassign_to)
        if args.reassign_to == args.id:
            raise BudgetError("INVALID_ARGUMENTS", "reassign_to cannot be the deleted category")
        impact = _impact(self.store.find_transactions(category_id=args.id))
        self._validation_required("budget_delete_category", args.model_dump(), impact,
                                  f"Delete the category and move its {impact['rows']} transactions?")

    def _reclassify(self, args: Reclassify) -> dict:
        filters = args.model_dump(exclude={"target_category_id"}, exclude_defaults=True)
        if not filters:
            raise BudgetError("INVALID_ARGUMENTS", "give at least one filter")
        self._require("category", args.target_category_id)
        found = self.store.find_transactions(**filters)
        if len(found) > VALIDATION_THRESHOLD:
            frozen = {"transaction_ids": [t["id"] for t in found], "target_category_id": args.target_category_id}
            self._validation_required("budget_reclassify", frozen, _impact(found),
                                      f"Reclassify {len(found)} transactions?")
        return self._run_reclassify([t["id"] for t in found], args.target_category_id)

    def _run_reclassify(self, transaction_ids: list, target: str, author: Optional[str] = None) -> dict:
        ops = [Op.update("transactions", tid, {"category_id": target}) for tid in transaction_ids]
        if not ops:
            return {"change_group_id": None, "rows": 0, "summary": "no transaction matched"}
        group = self.store.apply(author or self.actor, ops)
        return self._receipt(group, len(ops), f"{len(ops)} transactions reclassified")

    def _move_category_ops(self, category_id: str, target: Optional[str], merge: bool = False) -> tuple:
        moved = self.store.find_transactions(category_id=category_id)
        ops = [Op.update("transactions", t["id"], {"category_id": target}) for t in moved]
        ops += [Op.update("recurring", r["id"], {"category_id": target})
                for r in self.store.rows("recurring", category_id=category_id)]
        for rule in self.store.rows("category_rule", category_id=category_id):
            ops.append(Op.update("category_rule", rule["id"], {"category_id": target}) if target
                       else Op.delete("category_rule", rule["id"]))
        # A merge hands its categories to a top-level target; otherwise (deletion, or a target inside the merged
        # group) they go back to the top.
        target_row = self.store.get("category", target) if target and merge else None
        holder = target if target_row and target_row["parent_id"] is None else None
        for child in self.store.rows("category", parent_id=category_id):
            ops.append(Op.update("category", child["id"], {"parent_id": holder}))
        ops.append(Op.delete("category", category_id))
        return ops, len(moved)

    def _run_merge(self, sources: list, target: str, author: str) -> dict:
        self._require("category", target)
        ops, moved = [], 0
        for source in sources:
            self._require("category", source)
            source_ops, count = self._move_category_ops(source, target, merge=True)
            ops += source_ops
            moved += count
        return self._receipt(self.store.apply(author, ops), moved, f"categories merged, {moved} moved")

    def _confirm(self, args: Confirm) -> dict:
        pending = self.store.open_pending(args.confirmation_id)
        if pending is None:
            raise LookupError("confirmation unknown, already used or expired")
        frozen = pending["arguments"]
        tool = pending["tool"]
        author = pending["actor"]
        if tool == "budget_add_transactions_from_import":
            receipt = self._run_import(AddTransactionsFromImport.model_validate(frozen), author)
        elif tool == "budget_reclassify":
            self._require("category", frozen["target_category_id"])
            receipt = self._run_reclassify(frozen["transaction_ids"], frozen["target_category_id"], author)
        elif tool == "budget_delete_category":
            self._require("category", frozen["id"])
            self._require("category", frozen["reassign_to"])
            ops, moved = self._move_category_ops(frozen["id"], frozen["reassign_to"])
            receipt = self._receipt(self.store.apply(author, ops), moved, f"category deleted, {moved} moved")
        else:
            receipt = self._run_merge(frozen["source_ids"], frozen["target_id"], author)
        self.store.mark_pending_used(args.confirmation_id)
        return receipt

    # ── Review ───────────────────────────────────────────────────────────────

    def _bank_status(self, args: BankStatus) -> dict:
        fields = ("id", "aspsp", "account_id", "valid_until", "status", "last_fetch_at", "last_error", "balance_gap")
        return {"links": [{f: link[f] for f in fields} for link in self.store.bank_links()]}

    def _publish_review(self, args: PublishReview) -> dict:
        if args.period_end > self.store.today():
            raise BudgetError("INVALID_ARGUMENTS", "period_end is in the future")
        figures = budget_views.review_figures(self.store, args.period_start, args.period_end)
        comments = args.model_dump(include={"watch", "todo", "upcoming", "pending"})
        review_id = self.store.add_review(args.period_start, args.period_end, args.status, args.headline, figures,
                                          comments)
        return {"id": review_id, "summary": f"review {args.period_start} → {args.period_end} published",
                "figures": figures}

    # ── Reads ────────────────────────────────────────────────────────────────

    def _list_categories(self, args: ListCategories) -> dict:
        return {"categories": self.store.rows("category"), "rules": self.store.rows("category_rule"),
                "to_review": len(self.store.find_transactions(status="to_review"))}

    def _list_accounts(self, args: ListAccounts) -> dict:
        return {"accounts": budget_views.accounts(self.store)}

    def _get_forecast(self, args: GetForecast) -> dict:
        return budget_views.forecast(self.store, days=args.days, scope=args.scope)

    def _query_transactions(self, args: QueryTransactions) -> dict:
        filters = args.model_dump(exclude_none=True)
        return {"transactions": self.store.find_transactions(**filters)}


_instances: dict[tuple, BudgetTools] = {}


def tools_for(actor: str) -> BudgetTools:
    """The tools on the budget file named by BUDGET_DB_PATH (read at call time), one instance per path and actor.

    The file is encrypted with the key in BUDGET_DB_KEY_FILE when that file exists (SPEC-bank-sync §4)."""
    path = os.environ.get("BUDGET_DB_PATH", "/data/budget.db")
    key = (path, actor)
    if key not in _instances:
        store = next((t.store for (p, _), t in _instances.items() if p == path), None) or open_store(
            path, os.environ.get("BUDGET_DB_KEY_FILE", "/data/secrets/budget.key"))
        _instances[key] = BudgetTools(store, actor=actor)
    return _instances[key]


def default_tools() -> BudgetTools:
    """Mario's tools (actor hermes)."""
    return tools_for(ACTOR)
