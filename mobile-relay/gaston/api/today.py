from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

from fastapi import APIRouter, Depends, HTTPException

from gaston.api.proposals import inventory_store
from gaston.domain.day_notes import alerts, thaw_tasks
from gaston.domain.dish_drawing import drawing_id
from gaston.domain.intents import Proposal
from gaston.domain.menu_slots import MenuSwapRequest
from gaston.domain.principals import ParentPrincipal
from gaston.domain.today import (
    RecipeTechnicalSheet,
    RecipeTechnicalSheetV2,
    TodayView,
    WeekMeal,
    parse_technical_sheet,
)
from gaston.security.dependencies import require_parent
from gaston.services.dish_drawings import dish_drawing_store
from gaston.services.menu_slots import menu_slot_store
from gaston.services.proposals import proposal_store

router = APIRouter(prefix="", tags=["family"], dependencies=[Depends(require_parent)])
_WEEKLY_PLAN_V1 = "family.shopping-proposal/v1"
_WEEKLY_PLAN_V2 = "family.shopping-proposal/v2"
# Rearrangements made against individually confirmed recipes alone share this key.
_NO_WEEKLY_PLAN = "individual"


@router.get("/today", response_model=TodayView)
def get_today(_parent: ParentPrincipal = Depends(require_parent)) -> TodayView:
    """Read-only menu projection of the family's confirmed recipes and weekly plans."""
    view = _with_drawings(menu_for_family()[0])
    stock = [{"label": row.canonical_name, "location": row.location, "status": row.availability}
             for row in inventory_store.list_active()]
    tomorrow = (datetime.now(ZoneInfo("Europe/Paris")).date() + timedelta(days=1)).isoformat()
    ingredients = [ingredient.name for meal in view.week_meals if meal.date == tomorrow and meal.technical_sheet
                   for ingredient in meal.technical_sheet.ingredients]
    return view.model_copy(update={"tasks": thaw_tasks(ingredients, stock), "alerts": alerts(stock)})


@router.get("/menu/weeks/{week_start}", response_model=list[WeekMeal])
def get_menu_week(week_start: date) -> list[WeekMeal]:
    """The confirmed meals of one week, past ones included; `/today` only holds the current week and the next ones."""
    if week_start.weekday() != 0:
        raise HTTPException(status_code=422, detail="a week starts on a Monday")
    days = {(week_start + timedelta(days=offset)).isoformat() for offset in range(7)}
    view = _with_drawings(menu_for_family(from_day=week_start)[0])
    return [meal for meal in view.week_meals if meal.date in days]


def _with_drawings(view: TodayView) -> TodayView:
    ready = dish_drawing_store.ready()
    return view.model_copy(update={"week_meals": [
        meal.model_copy(update={"drawing_id": wanted}) if (wanted := drawing_id(meal.recipe_name)) in ready else meal
        for meal in view.week_meals]})


@router.post("/menu/swaps", response_model=TodayView)
def swap_menu_slots(
    body: MenuSwapRequest,
    parent: ParentPrincipal = Depends(require_parent),
) -> TodayView:
    """Exchange the meals held by two slots of the parent's own menu.

    Nothing Gaston proposed is rewritten: the confirmed plan stays as it was and
    only the parent's own arrangement over it is recorded. Both slots must belong to
    the same week — a drag never moves a meal from one ISO week's plan into another.
    """
    _, slot_to_plan, slots = menu_for_family()
    if body.first.key not in slots or body.second.key not in slots:
        raise HTTPException(status_code=404, detail="menu slot not found")
    if slot_to_plan[body.first.key] != slot_to_plan[body.second.key]:
        raise HTTPException(status_code=409, detail="the two slots are not in the same week")
    menu_slot_store.swap(
        actor_parent_id=parent.parent_id,
        plan_signature=slot_to_plan[body.first.key],
        first=body.first.key,
        second=body.second.key,
    )
    return _with_drawings(menu_for_family()[0])


def menu_for_family(*, from_day: date | None = None) -> tuple[TodayView, dict[tuple[str, str], str], set[tuple[str, str]]]:
    """The family menu, the plan each slot belongs to, and the set of filled slots.

    Every confirmed weekly plan whose ISO week is still current or ahead is projected,
    not just the last one — so the menu can span several stacked weeks. Each plan keeps
    its own signature and its own drag-and-drop arrangement; individually confirmed
    recipes still override the slot they name, within their own week's group.
    """
    now = datetime.now(ZoneInfo("Europe/Paris"))
    today = from_day or now.date()
    confirmations = proposal_store.list_confirmations()
    plans = _active_weekly_plans(confirmations, today=today)

    plan_meals = [meal for _signature, meals in plans for meal in meals.values()]
    window_start, window_end = _individual_recipe_window(plan_meals, today=today)
    individuals: dict[tuple[str, str], WeekMeal] = {}
    for proposal, _confirmed_by in confirmations:
        meal = _confirmed_recipe_meal(proposal, start=window_start, end=window_end)
        if meal is not None:
            individuals[(meal.date, meal.meal_type)] = meal

    groups: dict[str, dict[tuple[str, str], WeekMeal]] = {}
    slot_to_plan: dict[tuple[str, str], str] = {}
    for signature, meals in plans:
        for slot, meal in meals.items():
            groups.setdefault(signature, {})[slot] = meal
            slot_to_plan[slot] = signature
    for slot, meal in individuals.items():
        signature = slot_to_plan.setdefault(slot, _NO_WEEKLY_PLAN)
        groups.setdefault(signature, {})[slot] = meal

    week_meals_by_slot: dict[tuple[str, str], WeekMeal] = {}
    for signature, meals in groups.items():
        week_meals_by_slot.update(_apply_family_arrangement(meals, plan_signature=signature))

    week_meals = sorted(week_meals_by_slot.values(), key=lambda item: (item.date, item.meal_type))
    upcoming = next((meal.recipe_name for meal in week_meals if _meal_start(meal, now) > now), None)
    return TodayView(meals=[upcoming] if upcoming else [], week_meals=week_meals), slot_to_plan, set(week_meals_by_slot)


def _meal_start(meal: WeekMeal, reference: datetime) -> datetime:
    """When a meal begins, for picking the next one: déjeuner 12h30, dîner 19h30.
    Carries `reference`'s tz so the comparison never mixes naive and aware."""
    hour, minute = (12, 30) if meal.meal_type == "déjeuner" else (19, 30)
    return datetime.fromisoformat(meal.date).replace(hour=hour, minute=minute, tzinfo=reference.tzinfo)


def _apply_family_arrangement(
    meals: dict[tuple[str, str], WeekMeal], *, plan_signature: str
) -> dict[tuple[str, str], WeekMeal]:
    """Move each meal into the slot a parent dragged it to, keeping the week complete."""
    assignments = menu_slot_store.assignments(plan_signature=plan_signature)
    if not assignments:
        return meals
    arranged: dict[tuple[str, str], WeekMeal] = {}
    for slot, meal in meals.items():
        source = meals.get(assignments.get(slot, slot), meal)
        arranged[slot] = WeekMeal(
            date=slot[0], meal_type=slot[1], recipe_name=source.recipe_name, technical_sheet=source.technical_sheet
        )
    return arranged


def _active_weekly_plans(
    confirmations: list[tuple[Proposal, str]], *, today
) -> list[tuple[str, dict[tuple[str, str], WeekMeal]]]:
    """Every confirmed weekly plan whose ISO week is still current or ahead, oldest first.

    A plan is dropped once its whole ISO week is behind the current one. When two plans
    land on the same ISO week, the later confirmation wins that week. A historical v1
    plan contains titles only; it stays visible with no technical sheet.
    """
    current_week = today.isocalendar()[:2]
    by_week: dict[tuple[int, int], tuple[str, dict[tuple[str, str], WeekMeal]]] = {}
    for proposal, _confirmed_by in confirmations:
        plan = _weekly_plan_meals(proposal)
        if not plan:
            continue
        dates = [datetime.fromisoformat(meal.date).date() for meal in plan.values()]
        if max(dates).isocalendar()[:2] < current_week:
            continue
        by_week[min(dates).isocalendar()[:2]] = (proposal.proposal_id, plan)
    return [by_week[week] for week in sorted(by_week)]


def _weekly_plan_meals(proposal: Proposal) -> dict[tuple[str, str], WeekMeal]:
    details = proposal.details
    if not isinstance(details, dict) or details.get("type") != "shopping_list":
        return {}
    contract = details.get("contract")
    if contract not in {_WEEKLY_PLAN_V1, _WEEKLY_PLAN_V2}:
        return {}
    meal_plan = details.get("meal_plan")
    if not isinstance(meal_plan, list) or len(meal_plan) != 14:
        return {}
    meals: dict[tuple[str, str], WeekMeal] = {}
    for entry in meal_plan:
        if not isinstance(entry, dict):
            return {}
        date = entry.get("date")
        meal_type = entry.get("meal_type")
        recipe_name = entry.get("recipe_name")
        if not isinstance(date, str) or not isinstance(meal_type, str) or not isinstance(recipe_name, str):
            return {}
        try:
            datetime.fromisoformat(date).date()
        except ValueError:
            return {}
        if meal_type not in {"déjeuner", "dîner"} or not recipe_name.strip():
            return {}
        technical_sheet = _weekly_technical_sheet(entry, contract=contract)
        if contract == _WEEKLY_PLAN_V2 and technical_sheet is None:
            return {}
        key = (date, meal_type)
        if key in meals:
            return {}
        meals[key] = WeekMeal(date=date, meal_type=meal_type, recipe_name=recipe_name.strip(), technical_sheet=technical_sheet)
    return meals if len(meals) == 14 else {}


def _weekly_technical_sheet(entry: dict[str, object], *, contract: object) -> RecipeTechnicalSheetV2 | RecipeTechnicalSheet | None:
    if contract == _WEEKLY_PLAN_V1:
        return None
    return parse_technical_sheet(entry.get("technical_sheet"))


def _individual_recipe_window(plan_meals: list[WeekMeal], *, today) -> tuple[object, object]:
    """The dates an individually confirmed recipe may fill: the span of every active
    plan, or the coming seven days when no plan is in play."""
    if plan_meals:
        dates = [datetime.fromisoformat(meal.date).date() for meal in plan_meals]
        return min(dates), max(dates)
    return today, today + timedelta(days=6)


def _confirmed_recipe_meal(proposal: Proposal, *, start, end) -> WeekMeal | None:
    recipe = proposal.details.get("recipe")
    slot = proposal.details.get("menu_slot")
    if not isinstance(recipe, dict) or not isinstance(slot, dict):
        return None
    date = slot.get("date")
    meal_type = slot.get("meal_type")
    recipe_name = recipe.get("name")
    if not isinstance(date, str) or not isinstance(meal_type, str) or not isinstance(recipe_name, str):
        return None
    try:
        selected_date = datetime.fromisoformat(date).date()
    except ValueError:
        return None
    if start <= selected_date <= end and meal_type in {"déjeuner", "dîner"} and recipe_name.strip():
        return WeekMeal(date=date, meal_type=meal_type, recipe_name=recipe_name.strip(), technical_sheet=RecipeTechnicalSheet.from_confirmed_recipe(recipe))
    return None
