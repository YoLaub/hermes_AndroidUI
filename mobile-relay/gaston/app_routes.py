"""Every family route, mounted by the relay under /api/gaston (app-gaston-hermes/SPEC-gaston-hermes.md §5)."""
from fastapi import APIRouter

from gaston.api import (
    conversations,
    devices,
    dish_drawings,
    family_state,
    intents,
    menu_regenerations,
    products,
    proposals,
    receipts,
    recipe_book,
    shopping_lists,
    stock_reports,
    today,
    undo,
    weekly_planning_jobs,
)

family_router = APIRouter()
for _module in (conversations, devices, dish_drawings, family_state, intents, menu_regenerations, products, proposals, receipts,
                recipe_book, shopping_lists, stock_reports, today, undo, weekly_planning_jobs):
    family_router.include_router(_module.router)
