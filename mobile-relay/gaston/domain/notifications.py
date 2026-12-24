from gaston.domain.intents import Proposal

PENDING_VALIDATION = "pending_validation"
WEEKLY_PLANNING_FAILED = "weekly_planning_failed"


def weekly_planning_failed_data() -> dict[str, str]:
    """FCM data payload for "the weekly plan you asked for did not work".

    No `proposalId` and no `subject`: nothing was produced, and there is no meal to
    name. The app renders a plain "relaunch it" notice and opens the Gaston tab.
    """
    return {"type": WEEKLY_PLANNING_FAILED}


def pending_validation_data(proposal: Proposal) -> dict[str, str]:
    """The FCM data payload for a "a proposal is waiting" push (Epic 4, US-4.1).

    `subject` names the meal or the stock item when it can be read off the proposal — it
    is never a person, an allergy, or any conversation text. It is omitted rather than
    guessed when the proposal shape is unfamiliar; the app tolerates its absence.
    """
    data: dict[str, str] = {"type": PENDING_VALIDATION, "proposalId": proposal.proposal_id}
    subject = _subject(proposal.details)
    if subject:
        data["subject"] = subject
    return data


def _subject(details: object) -> str | None:
    if not isinstance(details, dict):
        return None

    recipe = details.get("recipe")
    if isinstance(recipe, dict):
        name = recipe.get("name") or recipe.get("recipe_name")
        if isinstance(name, str) and name.strip():
            return name.strip()

    label = details.get("label")
    if isinstance(label, str) and label.strip():
        return label.strip()

    items = details.get("items")
    if isinstance(items, list) and items:
        return f"{len(items)} articles"

    if details.get("type") == "shopping_list":
        return "liste de courses"

    return None
