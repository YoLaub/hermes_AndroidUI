from dataclasses import dataclass

PARENT_SCOPES = frozenset({"family:read", "family:propose", "family:confirm"})


@dataclass(frozen=True)
class ParentPrincipal:
    parent_id: str
    scopes: frozenset[str] = PARENT_SCOPES

    def __post_init__(self) -> None:
        if not self.parent_id.strip():
            raise ValueError("parent_id must not be blank")


def require_parent(*, role: str, subject_id: str) -> ParentPrincipal:
    if role != "parent":
        raise PermissionError("parent role is required")
    return ParentPrincipal(parent_id=subject_id)
