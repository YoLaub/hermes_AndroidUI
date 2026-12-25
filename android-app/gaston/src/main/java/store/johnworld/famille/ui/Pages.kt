package store.johnworld.famille.ui

import store.johnworld.famille.Dish
import store.johnworld.famille.GastonState
import store.johnworld.famille.MealSlot
import store.johnworld.famille.dishOf
import store.johnworld.famille.relay.Recipe
import store.johnworld.famille.relay.WeekMeal
import store.johnworld.famille.slot
import store.johnworld.famille.weekPlan

// A page over the tabs is a short text, so that it survives a rotation; its content is always read from the state.

const val SETTINGS_PAGE = "settings"
const val NEW_RECIPE_PAGE = "new"

fun mealPage(slot: MealSlot) = "meal|${slot.date}|${slot.mealType}"
fun bookPage(recipe: Recipe) = "book|${recipe.recipeId}"
fun proposalPage(proposalId: String) = "proposal|$proposalId"
fun proposedMealPage(proposalId: String, slot: MealSlot) = "proposal|$proposalId|${slot.date}|${slot.mealType}"

fun bookRecipe(page: String?, state: GastonState): Recipe? =
    page?.takeIf { it.startsWith("book|") }?.let { id -> state.meals.book?.firstOrNull { bookPage(it) == id } }

/** The dish a page is about; null when it is gone, and the tab shows again. */
fun dishAt(page: String, state: GastonState): Dish? {
    val parts = page.split('|')
    fun List<WeekMeal>.at(from: Int) = firstOrNull { it.slot == MealSlot(parts[from], parts[from + 1]) }
    return when (parts[0]) {
        "meal" -> (state.meals.weeks.values.flatten() + state.today?.weekMeals.orEmpty()).at(1)?.let(::Dish)
        "book" -> bookRecipe(page, state)?.let(::Dish)
        "proposal" -> state.proposals.firstOrNull { it.proposalId == parts[1] }?.let {
            if (parts.size == 4) weekPlan(it)?.meals?.at(2)?.let(::Dish) else dishOf(it)
        }
        else -> null
    }
}
