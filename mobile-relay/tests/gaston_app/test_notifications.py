from gaston.domain.intents import Proposal
from gaston.domain.notifications import pending_validation_data


def proposal(details: dict[str, object]) -> Proposal:
    return Proposal(
        proposal_id="p-42",
        status="pending_confirmation",
        effect="…",
        durable_change_applied=False,
        details=details,
        owner_parent_id="parent-a",
    )


def test_payload_always_carries_the_type_and_proposal_id() -> None:
    data = pending_validation_data(proposal({}))
    assert data == {"type": "pending_validation", "proposalId": "p-42"}


def test_subject_names_the_recipe() -> None:
    data = pending_validation_data(proposal({"recipe": {"name": "Gratin de courgettes"}}))
    assert data["subject"] == "Gratin de courgettes"


def test_subject_names_the_stock_item() -> None:
    data = pending_validation_data(proposal({"type": "report_stock", "label": "Lait", "status": "out"}))
    assert data["subject"] == "Lait"


def test_subject_counts_a_batch() -> None:
    data = pending_validation_data(proposal({"type": "report_stock_batch", "items": [1, 2, 3]}))
    assert data["subject"] == "3 articles"


def test_subject_is_omitted_for_an_unfamiliar_shape_rather_than_guessed() -> None:
    assert "subject" not in pending_validation_data(proposal({"mystery": True}))
    assert "subject" not in pending_validation_data(proposal({"label": "   "}))
