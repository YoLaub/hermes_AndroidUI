package store.johnworld.famille

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.add
import store.johnworld.famille.relay.Ingredient
import store.johnworld.famille.relay.PlanningJob
import store.johnworld.famille.relay.Recipe
import store.johnworld.famille.relay.TechnicalSheet
import store.johnworld.famille.relay.WeekMeal

/** Gaston plans this week and the three after it. */
const val PLANNED_WEEKS = 4L

fun mondayOf(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

@Serializable
data class MealSlot(val date: String, val mealType: String) : java.io.Serializable {
    val wire: Pair<String, String> get() = date to mealType
}

val WeekMeal.slot: MealSlot get() = MealSlot(date, mealType)

data class WeekPlan(val week: LocalDate, val meals: List<WeekMeal>, val articles: List<String>)

/** What the recipe page shows, wherever the dish comes from. */
data class Dish(val name: String, val sheet: TechnicalSheet?, val drawingId: String?, val categories: List<String> = emptyList()) {
    constructor(meal: WeekMeal) : this(meal.recipeName, meal.sheet, meal.drawingId)

    constructor(recipe: Recipe) : this(
        recipe.name,
        TechnicalSheet(recipe.portions, recipe.planning.durationTotal, recipe.planning.difficulty, recipe.planning.equipment,
            recipe.ingredients, recipe.preparation, recipe.attentionPoints),
        recipe.drawingId, recipe.categories,
    )
}

data class MealsState(
    /** The Monday of the week on screen. */
    val week: LocalDate = LocalDate.MIN,
    val weeks: Map<LocalDate, List<WeekMeal>> = emptyMap(),
    /** The week Gaston is preparing, asked by either parent. */
    val job: PlanningJob? = null,
    val failedWeek: LocalDate? = null,
    /** The meal Gaston is looking another idea for. */
    val asking: MealSlot? = null,
    /** A gesture on the menu or the book is on its way. */
    val sending: Boolean = false,
    val book: List<Recipe>? = null,
    /** The recipe open in the editor, and the new one waiting to be finished. */
    val editing: RecipeForm? = null,
    val draft: RecipeForm? = null,
    /** The book's recipe as the editor opened it. */
    val opened: RecipeForm? = null,
    /** Asked to close the editor while it holds changes: the parent has to say. */
    val leaving: Boolean = false,
    /** Gaston is putting the parent's words in order. */
    val reading: Boolean = false,
) {
    val shown: List<WeekMeal>? get() = weeks[week]

    /** Closing would lose something. A new recipe never does: it is kept as a draft. */
    val changed: Boolean get() = editing != null && !editing.isNew && editing.copy(estimated = emptySet()) != opened?.copy(estimated = emptySet())
}

val RECIPE_CATEGORIES = listOf("petit-déjeuner", "déjeuner", "dîner", "collation", "accompagnement", "dessert", "batch-cooking")
val DIFFICULTIES = listOf("facile", "moyen", "difficile")

/** The recipe page being filled in. [key] goes with the save, so that saving again after a lost answer adds it once. */
@Serializable
data class RecipeForm(
    val key: String,
    /** Empty for a new recipe. */
    val recipeId: String = "",
    val revision: Int = 1,
    val name: String = "",
    val categories: List<String> = emptyList(),
    val portions: Int = 4,
    val preparationActive: String = "",
    val cookingOrWaiting: String = "",
    val durationTotal: String = "",
    val difficulty: String = "",
    /** Separated by commas, as typed. */
    val equipment: String = "",
    val ingredients: List<Ingredient> = listOf(Ingredient("")),
    val steps: List<String> = listOf(""),
    val attentionPoints: String = "",
    /** What the parent did not say and Gaston guessed; a field leaves the set once touched. */
    val estimated: Set<String> = emptySet(),
) {
    constructor(recipe: Recipe) : this(
        key = UUID.randomUUID().toString(), recipeId = recipe.recipeId, revision = recipe.revision, name = recipe.name,
        categories = recipe.categories, portions = recipe.portions, preparationActive = recipe.planning.preparationActive,
        cookingOrWaiting = recipe.planning.cookingOrWaiting, durationTotal = recipe.planning.durationTotal,
        difficulty = recipe.planning.difficulty, equipment = recipe.planning.equipment.joinToString(", "),
        ingredients = recipe.ingredients.ifEmpty { listOf(Ingredient("")) }, steps = recipe.preparation.ifEmpty { listOf("") },
        attentionPoints = recipe.attentionPoints, estimated = recipe.estimatedFields.toSet(),
    )

    val isNew: Boolean get() = recipeId.isEmpty()

    /** Something worth keeping was typed. */
    val started: Boolean get() = copy(key = "") != RecipeForm(key = "")

    private val tools get() = equipment.split(',').map(String::trim).filter(String::isNotEmpty)
    private val fullIngredients get() = ingredients.filter { it.name.isNotBlank() && it.quantity.isNotBlank() }

    /** What the book still needs, in the order of the page. An ingredient without a quantity is not silently dropped. */
    fun missing(): List<String> = buildList {
        if (name.isBlank()) add("le titre")
        if (categories.isEmpty()) add("une catégorie")
        if (listOf(preparationActive, cookingOrWaiting, durationTotal).any(String::isBlank)) add("les durées")
        if (difficulty.isBlank()) add("la difficulté")
        if (tools.isEmpty()) add("les ustensiles")
        val unmeasured = ingredients.firstOrNull { it.name.isNotBlank() && it.quantity.isBlank() }
        if (unmeasured != null) add("la quantité de « ${unmeasured.name.trim()} »")
        else if (fullIngredients.isEmpty()) add("un ingrédient avec sa quantité")
        if (steps.all(String::isBlank)) add("une étape")
    }

    fun toJson(): JsonObject = buildJsonObject {
        put("name", name.trim())
        putJsonArray("categories") { categories.forEach { add(it) } }
        put("portions", portions)
        putJsonObject("planning") {
            put("preparation_active", preparationActive.trim())
            put("cooking_or_waiting", cookingOrWaiting.trim())
            put("duration_total", durationTotal.trim())
            put("difficulty", difficulty.trim())
            putJsonArray("essential_equipment") { tools.forEach { add(it) } }
        }
        putJsonArray("ingredients") {
            for (line in fullIngredients) addJsonObject {
                put("name", line.name.trim())
                put("quantity", line.quantity.trim())
                put("unit", line.unit.trim())
                put("note", line.note.trim())
            }
        }
        putJsonArray("preparation") { steps.map(String::trim).filter(String::isNotEmpty).forEach { add(it) } }
        put("attention_points", attentionPoints.trim())
        if (!isNew) put("expected_revision", JsonPrimitive(revision))
    }
}
