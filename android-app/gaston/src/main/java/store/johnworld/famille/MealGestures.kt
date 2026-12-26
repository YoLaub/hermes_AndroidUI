package store.johnworld.famille

import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import store.johnworld.famille.relay.PlanningJob
import store.johnworld.famille.relay.Proposal
import store.johnworld.famille.relay.Recipe

// The gestures of the Repas tab, on the same store and under the same rules: sent once, undone when it can be.

private const val NO_ANSWER = "Pas de réponse : vérifiez le menu avant de recommencer."
private val PlanningJob.running get() = status == "queued" || status == "running"

private fun GastonStore.meals(change: MealsState.() -> MealsState) = current.update { it.copy(meals = it.meals.change()) }
private fun GastonState.withMeals(change: MealsState.() -> MealsState) = copy(meals = meals.change())

/** Reads the week on screen, the plan in progress and the book; then next week, to have it at the shop without a network. */
suspend fun GastonStore.refreshMeals() {
    val week = current.value.meals.week
    attempt(onFailure = { current.update { it.copy(offline = true) } }) { api ->
        val meals = api.week(week.toString())
        val job = api.planInProgress()
        val book = api.book();
        { state: GastonState -> state.withMeals { copy(weeks = weeks + (week to meals), job = job, book = book) } }
    }
    val next = mondayOf(clock().toLocalDate()).plusWeeks(1)
    if (next != week) attempt(onFailure = {}) { api ->
        val meals = api.week(next.toString());
        { state: GastonState -> state.withMeals { copy(weeks = weeks + (next to meals)) } }
    }
    loadDrawings()
}

/** Any past week, and as far ahead as Gaston plans. */
suspend fun GastonStore.showWeek(monday: LocalDate) {
    if (monday >= mondayOf(clock().toLocalDate()).plusWeeks(PLANNED_WEEKS)) return
    meals { copy(week = monday) }
    loadWeek(monday)
}

private suspend fun GastonStore.loadWeek(monday: LocalDate) {
    attempt(onFailure = { current.update { it.copy(offline = true) } }) { api ->
        val meals = api.week(monday.toString());
        { state: GastonState -> state.withMeals { copy(weeks = weeks + (monday to meals)) } }
    }
    loadDrawings()
}

private suspend fun GastonStore.sending(gesture: suspend () -> Unit) {
    if (current.value.meals.sending) return
    meals { copy(sending = true) }
    gesture()
    meals { copy(sending = false) }
}

suspend fun GastonStore.swapMeals(first: MealSlot, second: MealSlot, undoing: Boolean = false) = sending {
    val done = attempt(
        onFailure = { say(NO_ANSWER) },
        onRefusal = { say("Ces deux repas ne peuvent pas être échangés.") },
    ) { api ->
        api.swapMeals(first.wire, second.wire);
        { state: GastonState -> state.copy(notice = if (undoing) null else Notice("Repas échangés", Undo.Meals(first, second))) }
    }
    if (done) refresh()
}

suspend fun GastonStore.swapProposed(proposal: Proposal, first: MealSlot, second: MealSlot, undoing: Boolean = false) = sending {
    attempt(
        onFailure = { say("Pas de réponse : relisez la semaine avant de recommencer.") },
        onRefusal = { say("Cette proposition a changé entre-temps.") },
    ) { api ->
        val changed = api.swapProposed(proposal.proposalId, first.wire, second.wire);
        { state: GastonState ->
            state.copy(proposals = state.proposals.map { if (it.proposalId == changed.proposalId) changed else it },
                notice = if (undoing) null else Notice("Repas échangés", Undo.Proposed(proposal.proposalId, first, second)))
        }
    }
}

/** Asks Gaston to prepare a week: this one, or the first free one. Nothing changes until the proposal is confirmed. */
suspend fun GastonStore.planWeek(monday: LocalDate?): PlanningJob? {
    var started: PlanningJob? = null
    sending { started = askForWeek(monday) }
    return started
}

private suspend fun GastonStore.askForWeek(monday: LocalDate?): PlanningJob? {
    meals { copy(failedWeek = null) }
    var asked: PlanningJob? = null
    attempt(
        onFailure = { say("Pas de réponse : Gaston n’a peut-être pas commencé.") },
        onRefusal = { say(if (it == 409) "Les quatre prochaines semaines sont déjà prévues." else "Gaston est indisponible pour le moment.") },
    ) { api ->
        val job = api.planWeek(monday?.toString())
        asked = job; // the one already under way, if there is one
        { state: GastonState -> state.withMeals { copy(job = job) } }
    }
    asked?.let { showWeek(LocalDate.parse(it.weekStart)) }
    return asked
}

/** One look at the week being prepared; the screen calls it again while it is visible. */
suspend fun GastonStore.followPlan() {
    val followed = current.value.meals.job ?: return
    var over = false
    attempt(
        onFailure = {}, // a silence says nothing about the plan
        onRefusal = { over = it == 404 }, // asked by the other parent: only the list of active plans tells
    ) { api ->
        val job = api.planningJob(followed.jobId)
        over = !job.running;
        { state: GastonState ->
            state.withMeals {
                copy(job = job.takeIf { it.running }, failedWeek = if (job.status == "failed") LocalDate.parse(job.weekStart) else failedWeek)
            }
        }
    }
    if (over) refresh()
}

suspend fun GastonStore.askAnotherIdea(slot: MealSlot) {
    if (current.value.meals.asking != null) return
    meals { copy(asking = slot) }
    val found = attempt(
        onFailure = { say("Pas de réponse : si Gaston trouve une idée, elle apparaîtra ici.") },
        onRefusal = { say("Gaston n’a pas trouvé d’autre idée. Votre menu n’a pas changé.") },
    ) { api ->
        api.anotherIdea(slot.wire);
        { state: GastonState -> state }
    }
    meals { copy(asking = null) }
    if (found) refresh()
}

suspend fun GastonStore.putOnMenu(recipe: Recipe, slot: MealSlot) = sending {
    val done = attempt(
        onFailure = { say(NO_ANSWER) },
        onRefusal = { say("Ce repas ne peut plus être changé.") },
    ) { api ->
        val change = api.putOnMenu(recipe.recipeId, slot.wire);
        { state: GastonState -> state.copy(notice = Notice("${recipe.name} : au menu", Undo.Change(change))) }
    }
    if (done) refresh()
}

// --- the book

fun GastonStore.writeRecipe() = edit(RecipeForm(key = UUID.randomUUID().toString()))

fun GastonStore.resumeDraft() = meals { copy(editing = draft) }

fun GastonStore.editRecipe(recipe: Recipe) = RecipeForm(recipe).let { form ->
    meals { copy(opened = form, leaving = false) }
    edit(form)
}

/** True once Gaston's draft is open in the editor. Nothing is in the book yet. */
suspend fun GastonStore.draftFrom(words: String): Boolean {
    if (words.isBlank() || current.value.meals.reading) return false
    meals { copy(reading = true) }
    var form: RecipeForm? = null
    attempt(
        onFailure = { say("Pas de réponse de Gaston. Votre texte est toujours là.") },
        onRefusal = { say(if (it == 422) "Gaston n’a pas reconnu de recette dans ce texte." else "Gaston est indisponible pour le moment.") },
    ) { api ->
        form = RecipeForm(api.draftRecipe(words.trim()).copy(recipeId = ""));
        { state: GastonState -> state }
    }
    meals { copy(reading = false) }
    form?.let { edit(it) }
    return form != null
}

/** Every keystroke lands here; a new recipe is kept on the phone as it is written. */
fun GastonStore.edit(form: RecipeForm) {
    meals { copy(editing = form, draft = if (form.isNew) form.takeIf { it.started } else draft) }
    if (form.isNew) scope.launch { drafts.keepDraft(form.takeIf { it.started }) }
}

/** Closes the editor, or asks first when changes would be lost. */
fun GastonStore.stopEditing() = meals { if (changed) copy(leaving = true) else copy(editing = null) }

fun GastonStore.keepEditing() = meals { copy(leaving = false) }

fun GastonStore.dropChanges() = meals { copy(editing = null, leaving = false) }

suspend fun GastonStore.discardDraft() {
    meals { copy(editing = null, draft = null) }
    drafts.keepDraft(null)
}

suspend fun GastonStore.saveRecipe() = sending {
    val form = current.value.meals.editing ?: return@sending
    if (form.missing().isNotEmpty()) return@sending
    val saved = attempt(
        onFailure = { say("Pas de réponse : votre recette est toujours là, réessayez.") },
        onRefusal = {
            say(when (it) {
                409 -> "L’autre parent vient de modifier cette recette. Rien n’a été écrasé."
                422 -> "Un des textes est trop long pour le carnet."
                404 -> "Cette recette n’est plus dans le carnet."
                else -> "La recette n’a pas pu être enregistrée. Réessayez."
            })
        },
    ) { api ->
        val recipe = if (form.isNew) api.createRecipe(form.toJson(), form.key) else api.updateRecipe(form.recipeId, form.toJson());
        { state: GastonState ->
            state.copy(notice = Notice("${recipe.name} : dans votre carnet")).withMeals {
                copy(editing = null, draft = if (form.isNew) null else draft, book = book.orEmpty().filter { it.recipeId != recipe.recipeId } + recipe)
            }
        }
    }
    if (!saved) return@sending
    if (form.isNew) drafts.keepDraft(null)
    refreshMeals()
}

suspend fun GastonStore.deleteRecipe(recipe: Recipe) = sending {
    attempt(
        onFailure = { say("Pas de réponse : vérifiez le carnet avant de recommencer.") },
        onRefusal = { say("Cette recette n’est plus dans le carnet.") },
    ) { api ->
        val change = api.deleteRecipe(recipe.recipeId);
        { state: GastonState ->
            state.copy(notice = Notice("${recipe.name} : retirée du carnet", Undo.Change(change)))
                .withMeals { copy(book = book?.filter { it.recipeId != recipe.recipeId }) }
        }
    }
}
