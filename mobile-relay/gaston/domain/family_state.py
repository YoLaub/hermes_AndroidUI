"""Family-wide change-detection: a coarse revision counter per shared domain, so
a client can tell it needs to reload without polling every resource in full.

See app-gaston-hermes/SPEC-gaston-hermes.md §5, section "Family state consistency
(v1)", for the full contract this backs.
"""

from pydantic import BaseModel


class DomainRevision(BaseModel):
    revision: int
    updated_at: str | None = None


class FamilyStateSnapshot(BaseModel):
    """`revision` is the highest revision across all domains — a client can use it
    as a single cheap "has anything at all changed" check before looking at which
    domain moved."""

    revision: int
    domains: dict[str, DomainRevision]
