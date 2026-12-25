import copy

import pytest
from gaston.api.proposals import _apply_durable_effect
from gaston.domain.intents import Proposal


def menu_proposal() -> Proposal:
    return Proposal(
        proposal_id="proposal-1",
        status="pending_confirmation",
        effect="Ajouter au menu familial",
        durable_change_applied=False,
        owner_parent_id="parent",
        details={
            "recipe": {
                "name": "Sarrasin",
                "status": "proposée",
                "type_repas": "dîner",
                "portions": 4,
                "objective": "repas familial",
                "source": "proposition Gaston",
                "description": "à vérifier",
                "planning": {}, "compatibility": {}, "ingredients": [], "shopping_impact": {},
                "preparation": [], "attention_points": "à vérifier", "service_and_variants": {},
                "conservation": {}, "traceability": {},
            },
            "menu_slot": {"date": "2026-08-28", "meal_type": "dîner", "timezone": "Europe/Paris"},
        },
    )


def menu_details() -> dict[str, object]:
    return copy.deepcopy(menu_proposal().details)


def test_a_complete_menu_proposal_is_applied() -> None:
    assert _apply_durable_effect(menu_proposal(), parent_id="parent") is True


def test_a_menu_proposal_without_its_recipe_shape_is_refused() -> None:
    broken = menu_proposal()
    del broken.details["recipe"]["portions"]

    with pytest.raises(ValueError):
        _apply_durable_effect(broken, parent_id="parent")


def test_non_menu_proposal_remains_audit_only() -> None:
    proposal = Proposal(proposal_id="proposal-2", status="pending_confirmation", effect="Ajouter lait",
                        durable_change_applied=False, details={}, owner_parent_id="parent")

    assert _apply_durable_effect(proposal, parent_id="parent") is False
