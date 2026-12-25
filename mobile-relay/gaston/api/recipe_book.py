"""The family's own recipe library — CRUD only, shared by both parents like the menu.

No `owner_parent_id` scoping: unlike a `Proposal`, an entry here is not something one
parent submitted for the other to confirm, it is durable shared reference data the
parent chose to keep. It never calls Gaston (see
app-gaston-hermes/SPEC-gaston-hermes.md).
"""

import logging
import os
import sqlite3
import time
from typing import Annotated
from urllib.error import HTTPError, URLError
from uuid import uuid4

from fastapi import APIRouter, Depends, Header, HTTPException, Query, status
from pydantic import ValidationError

from gaston.domain.dish_drawing import drawing_id
from gaston.domain.principals import ParentPrincipal
from gaston.domain.recipe_book import RecipeBookCategory, RecipeBookEntry
from gaston.domain.recipe_draft import RecipeBookDraft, RecipeDraftRequest
from gaston.reasoning.hermes import RecipeOutputError
from gaston.security.dependencies import require_parent
from gaston.services.dish_drawings import dish_drawing_store
from gaston.services.family_state import family_state_store
from gaston.services.gestures import new_change_id
from gaston.services.idempotency import idempotency_store
from gaston.services.lazy import LazyStore
from gaston.services.locks import idempotent
from gaston.services.reasoning import GastonReasoningClient, HermesSettings
from gaston.services.recipe_book import RecipeBookConflict, SQLiteRecipeBookStore

router = APIRouter(prefix="/recipe-book", tags=["family"], dependencies=[Depends(require_parent)])
# Kept at module scope so route integration tests can inject an isolated store.
recipe_book_store = LazyStore(SQLiteRecipeBookStore)

logger = logging.getLogger("gaston")

_STORAGE_UNAVAILABLE_DETAIL = "recipe book storage is temporarily unavailable, please retry"


def _storage_failure(operation_name: str, recipe_id: str | None) -> HTTPException:
    """Turn a storage failure into an actionable error for the client without
    ever logging recipe content — only the operation name and recipe id,
    never the recipe's name, ingredients, or other family content."""
    logger.exception("event=recipe_book_storage_failure operation=%s recipe_id=%s", operation_name, recipe_id)
    return HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail=_STORAGE_UNAVAILABLE_DETAIL)


class RecipeBookEntryView(RecipeBookEntry):
    drawing_id: str | None = None
    """Set once the dish has a drawing, to read with `GET /dish-drawings/{drawing_id}`."""


def _with_drawings(entries: list[RecipeBookEntry]) -> list[RecipeBookEntryView]:
    ready = dish_drawing_store.ready()
    return [RecipeBookEntryView(**entry.model_dump(include=set(RecipeBookEntry.model_fields)),
                                drawing_id=wanted if (wanted := drawing_id(entry.name)) in ready else None)
            for entry in entries]


class RecipeBookEntryCreate(RecipeBookEntry):
    """The client never assigns a `recipe_id`, `revision`, or `updated_at` — the
    server generates and manages them. `expected_revision` is only meaningful on
    `PUT`: when set, the update is rejected with 409 if the stored revision has
    moved since the client last read it (see app-gaston-hermes/SPEC-gaston-hermes.md §5,
    "Family state consistency (v1)")."""

    recipe_id: str = ""
    revision: int = 1
    updated_at: str | None = None
    expected_revision: int | None = None


@router.post("", response_model=RecipeBookEntryView, status_code=status.HTTP_201_CREATED)
def create_recipe_book_entry(
    body: RecipeBookEntryCreate,
    parent: ParentPrincipal = Depends(require_parent),
    idempotency_key: Annotated[str | None, Header(alias="Idempotency-Key")] = None,
) -> RecipeBookEntryView:
    """Create a recipe. A retry carrying the same Idempotency-Key (the first attempt's answer
    was lost) returns the entry it created instead of adding a duplicate."""
    with idempotent(parent.parent_id, idempotency_key):
        if idempotency_key:
            created_id = idempotency_store.lookup(idempotency_key=idempotency_key, parent_id=parent.parent_id)
            existing = recipe_book_store.get(created_id) if created_id else None
            if existing is not None:
                return _with_drawings([existing])[0]
        entry = body.model_copy(update={"recipe_id": str(uuid4())})
        try:
            recipe_book_store.save(entry)
            # Reflects what was actually persisted rather than trusting the write to
            # have gone through exactly as requested.
            persisted = recipe_book_store.get(entry.recipe_id)
        except sqlite3.Error:
            raise _storage_failure("create", entry.recipe_id) from None
        if persisted is None:  # pragma: no cover - defensive, should be unreachable
            raise _storage_failure("create", entry.recipe_id)
        if idempotency_key:
            idempotency_store.remember(
                idempotency_key=idempotency_key, parent_id=parent.parent_id, kind="recipe_create", ref=persisted.recipe_id
            )
    family_state_store.bump("recipe_book")
    return _with_drawings([persisted])[0]


@router.post("/drafts", response_model=RecipeBookDraft)
def draft_recipe_from_text(
    body: RecipeDraftRequest,
    _parent: ParentPrincipal = Depends(require_parent),
) -> RecipeBookDraft:
    """Have Gaston read a parent's own recipe text into a draft for the editor.

    Nothing is stored and no proposal is created: the draft only fills the form, and the recipe
    reaches the book when the parent saves it (`POST /api/gaston/recipe-book`). The text is family
    content, so it is never logged.
    """
    client = GastonReasoningClient(settings=HermesSettings.from_environment(os.environ))
    started = time.monotonic()

    def trace(outcome: str, extra: str = "") -> None:
        # Content-free: the outcome, the duration and counts, never the recipe or the answer.
        logger.info("event=recipe_draft outcome=%s duration_ms=%d%s", outcome, (time.monotonic() - started) * 1000, extra)

    try:
        answer = client.structure_recipe(body.text)
    except RecipeOutputError as error:
        trace("unreadable")
        raise HTTPException(status_code=422, detail="recipe could not be read") from error
    except HTTPError as error:
        trace(f"unavailable:HTTPError:{error.code}")
        raise HTTPException(status_code=503, detail="Gaston recipe is unavailable") from error
    except (RuntimeError, URLError, TimeoutError, OSError) as error:
        trace(f"unavailable:{type(error).__name__}")
        raise HTTPException(status_code=503, detail="Gaston recipe is unavailable") from error
    try:
        draft = RecipeBookDraft.model_validate(answer)
    except ValidationError as error:
        trace("invalid")
        raise HTTPException(status_code=502, detail="Gaston recipe draft is invalid") from error
    trace("ok", f" ingredients={len(draft.ingredients)} steps={len(draft.preparation)} estimated={len(draft.estimated_fields)}")
    return draft


@router.get("", response_model=list[RecipeBookEntryView])
def list_recipe_book_entries(
    category: RecipeBookCategory | None = Query(default=None),
    _parent: ParentPrincipal = Depends(require_parent),
) -> list[RecipeBookEntryView]:
    try:
        return _with_drawings(recipe_book_store.list(category=category))
    except sqlite3.Error:
        raise _storage_failure("list", None) from None


@router.get("/{recipe_id}", response_model=RecipeBookEntryView)
def get_recipe_book_entry(
    recipe_id: str,
    _parent: ParentPrincipal = Depends(require_parent),
) -> RecipeBookEntryView:
    try:
        entry = recipe_book_store.get(recipe_id)
    except sqlite3.Error:
        raise _storage_failure("get", recipe_id) from None
    if entry is None:
        raise HTTPException(status_code=404, detail="recipe not found")
    return _with_drawings([entry])[0]


@router.put("/{recipe_id}", response_model=RecipeBookEntryView)
def update_recipe_book_entry(
    recipe_id: str,
    body: RecipeBookEntryCreate,
    _parent: ParentPrincipal = Depends(require_parent),
) -> RecipeBookEntryView:
    """The body's own `recipe_id`, if any, is ignored — the URL is authoritative.

    A `409` on `expected_revision` mismatch carries the currently-stored entry in
    its `detail`, so the client can show the other parent's edit and let this
    parent decide whether to retry against it rather than silently losing either
    version.
    """
    try:
        updated = recipe_book_store.update(recipe_id, body, expected_revision=body.expected_revision)
    except RecipeBookConflict as conflict:
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail={
                "message": "recipe was changed by the other parent since you last read it",
                "current": conflict.current.model_dump(),
            },
        ) from None
    except sqlite3.Error:
        raise _storage_failure("update", recipe_id) from None
    if updated is None:
        raise HTTPException(status_code=404, detail="recipe not found")
    try:
        # Reflects what was actually persisted rather than trusting the write to
        # have gone through exactly as requested.
        persisted = recipe_book_store.get(recipe_id)
    except sqlite3.Error:
        raise _storage_failure("update", recipe_id) from None
    if persisted is None:  # pragma: no cover - defensive, should be unreachable
        raise _storage_failure("update", recipe_id)
    family_state_store.bump("recipe_book")
    return _with_drawings([persisted])[0]


@router.delete("/{recipe_id}")
def delete_recipe_book_entry(
    recipe_id: str,
    parent: ParentPrincipal = Depends(require_parent),
) -> dict[str, str]:
    """Remove a recipe; the answer names the change to undo."""
    change_id = new_change_id(parent.parent_id)
    try:
        deleted = recipe_book_store.delete(recipe_id, parent_id=parent.parent_id, change_id=change_id)
    except sqlite3.Error:
        raise _storage_failure("delete", recipe_id) from None
    if not deleted:
        raise HTTPException(status_code=404, detail="recipe not found")
    family_state_store.bump("recipe_book")
    return {"change_id": change_id}
