"""What the family routes ask of Gaston: the contract gaston-internal served over HTTP, now plain calls.

Answers keep the JSON shape they had on the wire. Failures are RuntimeError, URLError, TimeoutError or OSError.
"""
import json
import logging
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from urllib.error import HTTPError

from pydantic import ValidationError

from gaston.reasoning.hermes import (
    ConversationOutputError,
    HermesResponsesClient,
    HermesSettings,
)
from gaston.reasoning.receipt_raster import rasterize_receipt_pdf
from gaston.reasoning.weekly_planning_models import WeeklyPlanningProduceRequest

logger = logging.getLogger("gaston.reasoning")

_UNUSABLE_ANSWER = "Je n’ai pas pu produire une proposition vérifiable. Rien n’a été créé ; réessayez dans un instant."


class WeeklyContractRejected(RuntimeError):
    """The planning request broke its own contract: a bug on this side. `fields` are paths, never values."""

    def __init__(self, fields: list[str]) -> None:
        super().__init__("weekly planning request is invalid")
        self.fields = fields


@contextmanager
def _traced(call: str) -> Iterator[None]:
    """Log why a call failed by exception class (and HTTP status) only: never the family's words nor the model's."""
    try:
        yield
    except Exception as error:
        code = f":{error.code}" if isinstance(error, HTTPError) else ""
        logger.warning("event=gaston_call_failed call=%s cause=%s%s", call, type(error).__name__, code)
        raise


class GastonReasoningClient:
    def __init__(self, *, settings: HermesSettings, hermes: HermesResponsesClient | None = None) -> None:
        self._hermes = hermes or HermesResponsesClient(settings=settings)

    def respond_to_conversation(
        self, *, conversation_id: str, message: str, context: dict[str, object]
    ) -> dict[str, object]:
        """One stateless turn; [conversation_id] is not used by Hermes."""
        try:
            with _traced("conversation"):
                return self._hermes.respond(message=message, context=context).model_dump(mode="json")
        except ConversationOutputError:
            return {"kind": "answer", "message": _UNUSABLE_ANSWER, "suggested_domains": ["shopping"]}

    def structure_recipe(self, text: str) -> dict[str, object]:
        """Read a parent's recipe text into a non-durable book draft; RecipeOutputError when it cannot be read."""
        with _traced("recipe"):
            return self._hermes.structure_recipe(text).model_dump(mode="json")

    def draw_dish(self, name: str, ingredients: list[str]) -> str:
        with _traced("drawing"):
            return self._hermes.draw_dish(name, ingredients)

    def generate_weekly_meal_plan(self, *, request_body: dict[str, object]) -> dict[str, object]:
        """A complete weekly plan: up to about ten minutes, for the background worker only."""
        try:
            request = WeeklyPlanningProduceRequest.model_validate_json(json.dumps(request_body))
        except ValidationError as error:
            raise WeeklyContractRejected([".".join(map(str, item["loc"])) for item in error.errors()]) from None
        with _traced("weekly_plan"):
            return self._hermes.produce_weekly_planning(request).model_dump(mode="json")

    def propose_receipt(self, receipt_path: Path, mime_type: str) -> dict[str, object]:
        """Products read on a staged receipt. A PDF becomes bounded images; its text is never read here."""
        with _traced("receipt"):
            source: bytes | list[bytes] = receipt_path.read_bytes()
            if mime_type == "application/pdf":
                source, mime_type = rasterize_receipt_pdf(source), "image/jpeg"
            filename = {"image/jpeg": "receipt.jpg", "image/png": "receipt.png"}[mime_type]
            draft = self._hermes.draft_receipt(source=source, media_type=mime_type, filename=filename)
            return draft.model_dump(mode="json")
