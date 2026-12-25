from typing import Annotated, Literal

from pydantic import BaseModel, BeforeValidator, ConfigDict, Field, TypeAdapter


def _bounded_criteria(value: object) -> list[str]:
    """A label the parent only reads: a malformed one is dropped, it never costs them the answer."""
    if not isinstance(value, list):
        return []
    return [text.strip() for text in value if isinstance(text, str) and 0 < len(text.strip()) <= 40][:6]


Understood = Annotated[list[str], BeforeValidator(_bounded_criteria)]


class ConversationAnswer(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    kind: Literal["answer"] = "answer"
    message: str
    suggested_domains: list[str]
    understood: Understood = Field(default_factory=list)


class ConversationProposal(BaseModel):
    model_config = ConfigDict(strict=True, extra="forbid")

    kind: Literal["proposal"] = "proposal"
    message: str
    proposal: dict[str, object]
    suggested_domains: list[str]
    durable_change_applied: Literal[False]
    understood: Understood = Field(default_factory=list)


ConversationResponse = Annotated[ConversationAnswer | ConversationProposal, Field(discriminator="kind")]
conversation_response_adapter = TypeAdapter(ConversationResponse)
