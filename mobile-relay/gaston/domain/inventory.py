import re
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

InventoryStatus = Literal["confirmed", "estimated", "low", "out", "use_soon"]
InventorySource = Literal["parent_report", "receipt_import"]
InventoryLocation = Literal["cellier", "frigo", "congélateur", "maison"]
# "estimated" is deliberately excluded: only a receipt import may estimate stock,
# a parent editing the inventory always states a fact.
ParentInventoryStatus = Literal["confirmed", "low", "out", "use_soon"]


def canonicalize_item_name(value: str) -> str:
    """Fold one item name onto the single spelling the uniqueness constraint uses."""
    normalized = " ".join(value.split()).casefold()
    if not normalized:
        raise ValueError("label must not be blank")
    if not any(character.isalnum() for character in normalized):
        raise ValueError("label must contain an alphanumeric character")
    return normalized


def reject_negative_quantity(value: str | None) -> str | None:
    if value is not None and re.match(r"^\s*[-−－]\s*(?:\d|[.,]\d)", value):
        raise ValueError("quantity_text must not be negative")
    return value

# A simple article is made of Unicode-letter words, optionally joined by internal
# apostrophes or hyphens. The excluded words introduce an alternative,
# reservation, or coordination, not an unambiguous article name.
_SIMPLE_ARTICLE_WORD = r"(?!(?:sauf|ou|mais|et|ni)\b)[^\W\d_]+(?:[’'-][^\W\d_]+)*"
_SIMPLE_ARTICLE = rf"{_SIMPLE_ARTICLE_WORD}(?: +{_SIMPLE_ARTICLE_WORD})*"
_PARENT_OUT_REPORT = rf"\s*il\s+n[’']y\s+a\s+plus\s+(?:de\s+|d[’'])({_SIMPLE_ARTICLE})\s*"


class InventoryItemView(BaseModel):
    """Minimal parent-visible state; excludes identity and source conversation data."""

    model_config = ConfigDict(extra="forbid")

    item_id: str
    label: str
    location: InventoryLocation
    status: InventoryStatus
    quantity_text: str | None
    observed_at: str
    source: InventorySource


class InventoryItemWritten(InventoryItemView):
    """The item a parent just wrote, and the change to name in `POST /undo/{change_id}`."""

    change_id: str


class InventoryView(BaseModel):
    model_config = ConfigDict(extra="forbid")

    items: list[InventoryItemView]


class StockObservation(BaseModel):
    """A parent-visible observation of one canonical family inventory item."""

    model_config = ConfigDict(strict=True)

    canonical_name: str
    location: InventoryLocation
    status: InventoryStatus
    quantity_text: str | None = None
    confidence: float = Field(ge=0, le=1)
    source: InventorySource
    note: str | None = None

    @field_validator("canonical_name")
    @classmethod
    def canonical_name_must_not_be_blank(cls, value: str) -> str:
        return canonicalize_item_name(value)

    @field_validator("quantity_text")
    @classmethod
    def quantity_text_must_not_be_negative(cls, value: str | None) -> str | None:
        return reject_negative_quantity(value)

    @classmethod
    def from_parent_report(
        cls,
        report: str,
        *,
        location: InventoryLocation,
        confidence: float = 1.0,
        note: str | None = None,
    ) -> "StockObservation":
        """Normalize the explicit French "no more of <item>" parent report."""
        match = re.fullmatch(_PARENT_OUT_REPORT, report, re.IGNORECASE)
        if match is None:
            raise ValueError("unsupported parent stock report")

        item_name = match.group(1)
        return cls(
            canonical_name=item_name,
            location=location,
            status="out",
            confidence=confidence,
            source="parent_report",
            note=note,
        )


class InventoryItemCreate(BaseModel):
    """A parent stating one stock fact directly, outside the proposal flow."""

    model_config = ConfigDict(extra="forbid")

    label: str
    location: InventoryLocation
    status: ParentInventoryStatus
    quantity_text: str | None = None

    @field_validator("label")
    @classmethod
    def label_must_name_an_article(cls, value: str) -> str:
        return canonicalize_item_name(value)

    @field_validator("quantity_text")
    @classmethod
    def quantity_text_must_not_be_negative(cls, value: str | None) -> str | None:
        return reject_negative_quantity(value)


class InventoryItemUpdate(BaseModel):
    """A partial edit. Only the fields actually sent are applied.

    ``quantity_text`` is nullable, so an omitted field and an explicit ``null``
    mean different things; callers must read ``model_fields_set`` to tell them apart.
    """

    model_config = ConfigDict(extra="forbid")

    label: str | None = None
    location: InventoryLocation | None = None
    status: ParentInventoryStatus | None = None
    quantity_text: str | None = None

    @field_validator("label")
    @classmethod
    def label_must_name_an_article(cls, value: str | None) -> str | None:
        return None if value is None else canonicalize_item_name(value)

    @field_validator("quantity_text")
    @classmethod
    def quantity_text_must_not_be_negative(cls, value: str | None) -> str | None:
        return reject_negative_quantity(value)

    @model_validator(mode="after")
    def at_least_one_field_must_be_edited(self) -> "InventoryItemUpdate":
        if not self.model_fields_set:
            raise ValueError("at least one field must be provided")
        return self
