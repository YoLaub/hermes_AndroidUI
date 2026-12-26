package store.johnworld.famille

import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import store.johnworld.famille.relay.Proposal

@OptIn(ExperimentalCoroutinesApi::class)
class MealsTest {
    private val monday = LocalDate.parse("2026-12-21")
    private val relay = FakeRelay().apply {
        on("GET /today", "today")
        on("GET /proposals", "week_plan_proposals")
        on("GET /shopping-lists/active", "list_active")
        on("GET /shopping-lists/suggestions", "suggestions")
        on("GET /menu/weeks/$monday", "week")
        on("GET /menu/weeks/2026-12-14", "week_past")
        on("GET /menu/weeks/2026-12-28", "no_proposals")
        on("GET /menu/weeks/2027-01-04", "no_proposals")
        on("GET /recipe-book", "book")
        on("GET /weekly-planning-jobs/active", "list_none")
    }
    private val drafts = MemoryDrafts()

    private suspend fun TestScope.store() = GastonStore(MemoryTokens("t"), relay::api, backgroundScope, drafts, MemoryKept(),
        UnconfinedTestDispatcher(testScheduler)) { LocalDateTime.parse("2026-12-24T10:00") }.apply { start() }

    private fun run(test: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { test() }
    private val GastonStore.now get() = state.value
    private val GastonStore.meals get() = state.value.meals
    private val friday = MealSlot("2026-12-25", "dîner")
    private val saturday = MealSlot("2026-12-26", "déjeuner")
    private fun GastonStore.dish(slot: MealSlot) = meals.weeks[monday]!!.first { it.slot == slot }.recipeName

    @Test fun `the tab opens on this week and turns pages`() = run {
        val store = store()
        assertEquals(monday, store.meals.week)
        assertEquals(14, store.meals.shown!!.size)
        store.showWeek(monday.minusWeeks(1))
        assertEquals("Soupe de légumes", store.meals.shown!!.first().recipeName)
        store.showWeek(monday.plusWeeks(4))
        assertEquals("four weeks can be planned, not five", monday.minusWeeks(1), store.meals.week)
    }

    @Test fun `exchanging two meals can be undone by doing it again`() = run {
        val store = store()
        val (before, other) = store.dish(friday) to store.dish(saturday)
        relay.on("POST /menu/swaps", "today")
        relay.on("GET /menu/weeks/$monday", "week_swapped")

        store.swapMeals(friday, saturday)
        assertEquals(other, store.dish(friday))
        assertEquals(before, store.dish(saturday))
        assertEquals("""{"first":{"date":"2026-12-25","meal_type":"dîner"},"second":{"date":"2026-12-26","meal_type":"déjeuner"}}""",
            FakeRelay.bodyOf(relay.asked.last { it.method == "POST" }))

        relay.on("GET /menu/weeks/$monday", "week")
        store.undo()
        assertEquals(before, store.dish(friday))
        assertEquals(2, relay.calls("POST").size)
    }

    @Test fun `asking for a week follows it until it fails or is ready`() = run {
        val store = store()
        store.showWeek(monday.plusWeeks(2))
        relay.on("POST /weekly-planning-jobs", "job_queued", 202)
        store.planWeek(monday.plusWeeks(2))
        val job = store.meals.job!!
        assertEquals("""{"week_start":"2027-01-04"}""", FakeRelay.bodyOf(relay.asked.last { it.method == "POST" }))

        relay.on("GET /weekly-planning-jobs/${job.jobId}", "job_active")
        store.followPlan()
        assertNotNull(store.meals.job)
        relay.offline = true
        store.followPlan()
        assertNotNull("a silence is not a failure", store.meals.job)
        relay.offline = false
        relay.on("GET /weekly-planning-jobs/${job.jobId}", "job_failed")
        store.followPlan()
        assertNull(store.meals.job)
        assertEquals(monday.plusWeeks(2), store.meals.failedWeek)
        store.planWeek(monday.plusWeeks(2))
        assertNull(store.meals.failedWeek)
    }

    @Test fun `a plan the other parent asked for is over when it is no longer active`() = run {
        relay.on("GET /weekly-planning-jobs/active", "job_active")
        val store = store()
        assertNotNull(store.meals.job)
        relay.on("GET /weekly-planning-jobs/active", "list_none")
        store.followPlan() // reading the job itself answers 404: it is not ours
        assertNull(store.meals.job)
        assertNull(store.meals.failedWeek)
    }

    @Test fun `a full horizon is explained`() = run {
        val store = store()
        relay.on("POST /weekly-planning-jobs", null, 409)
        store.planWeek(null)
        assertEquals("Les quatre prochaines semaines sont déjà prévues.", store.now.notice!!.text)
    }

    @Test fun `a proposed week is read, rearranged, then confirmed as a whole`() = run {
        val store = store()
        val proposal = store.now.proposals.first { it.proposalId == "w2" }
        val plan = weekPlan(proposal)!!
        assertEquals(monday.plusWeeks(1), plan.week)
        assertEquals(14, plan.meals.size)
        assertEquals(listOf("Poireaux · 4", "Pesto · 1 pot", "Riz arborio · 500 g"), plan.articles)
        assertEquals("Semaine du 28 décembre", proposalTitle(proposal))
        val (first, second) = plan.meals[0].slot to plan.meals[1].slot
        relay.on("POST /proposals/w2/meal-plan-swaps", "plan_swapped")

        store.swapProposed(proposal, first, second)

        val swapped = weekPlan(store.now.proposals.first { it.proposalId == "w2" })!!
        assertEquals(plan.meals[0].recipeName, swapped.meals.first { it.slot == second }.recipeName)
        assertEquals(Undo.Proposed("w2", first, second), store.now.notice!!.undo)
        relay.on("POST /proposals/w2/confirm", "confirmed")
        relay.on("GET /proposals", "no_proposals")
        store.confirm(store.now.proposals.first { it.proposalId == "w2" })
        assertEquals(Notice("Semaine validée, 3 articles dans vos courses", toShopping = true), store.now.notice)
    }

    @Test fun `another idea arrives as a proposal for that meal`() = run {
        val store = store()
        relay.on("POST /menu/regenerations", "another_idea", 201)
        relay.on("GET /proposals", "another_idea_listed")
        store.askAnotherIdea(friday)
        val idea = store.now.proposals.single()
        assertEquals("Curry de pois chiches", proposalTitle(idea))
        assertEquals("2026-12-25", proposedSlot(idea)!!.date)
        assertEquals("400 g", dishOf(idea)!!.sheet!!.ingredients.single().amount())
        assertNull(store.meals.asking)
        relay.on("POST /menu/regenerations", null, 503)
        store.askAnotherIdea(friday)
        assertEquals("Gaston n’a pas trouvé d’autre idée. Votre menu n’a pas changé.", store.now.notice!!.text)
    }

    @Test fun `one of our recipes goes on the menu at once, with undo`() = run {
        val store = store()
        relay.on("POST /menu/book-swaps", "book_swapped", 201)
        store.putOnMenu(store.meals.book!!.first(), friday)
        assertTrue(store.now.notice!!.undo is Undo.Change)
    }

    @Test fun `Gaston's draft is kept on the phone until it is saved, under one key`() = run {
        val store = store()
        relay.on("POST /recipe-book/drafts", "recipe_draft")
        assertTrue(store.draftFrom("Mon cake"))
        val form = store.meals.editing!!
        assertEquals("Cake aux lardons", form.name)
        assertEquals(setOf("categories", "portions", "duration_total"), form.estimated)
        assertEquals(emptyList<String>(), form.missing())
        assertEquals(form, drafts.kept)

        store.edit(form.copy(name = "Cake"))
        store.stopEditing()
        assertNull(store.meals.editing)
        assertEquals("Cake", store.meals.draft!!.name)

        store.resumeDraft()
        relay.offline = true
        store.saveRecipe()
        assertNotNull("nothing typed is lost", store.meals.editing)
        relay.offline = false
        relay.on("POST /recipe-book", "recipe_created", 201)
        store.saveRecipe()
        val sent = relay.asked.filter { it.method == "POST" && it.url.encodedPath.endsWith("/recipe-book") }
        assertEquals(1, sent.map { it.header("Idempotency-Key") }.toSet().size)
        assertFalse("estimated" in FakeRelay.bodyOf(sent.last()))
        assertNull(store.meals.editing)
        assertNull(drafts.kept)
    }

    @Test fun `editing a recipe says which version was read and never overwrites the other parent`() = run {
        val store = store()
        val recipe = store.meals.book!!.first { it.recipeId == "b2" }
        store.editRecipe(recipe)
        assertNull("only a new recipe is a draft", drafts.kept)
        relay.on("PUT /recipe-book/b2", "recipe_conflict", 409)
        store.saveRecipe()
        assertTrue(""""expected_revision":1""" in FakeRelay.bodyOf(relay.asked.last { it.method == "PUT" }))
        assertEquals("L’autre parent vient de modifier cette recette. Rien n’a été écrasé.", store.now.notice!!.text)
        assertNotNull(store.meals.editing)
    }

    @Test fun `closing a changed recipe asks first, an untouched one just closes`() = run {
        val store = store()
        val recipe = store.meals.book!!.first { it.recipeId == "b2" }
        store.editRecipe(recipe)
        store.stopEditing()
        assertNull("nothing to lose", store.meals.editing)

        store.editRecipe(recipe)
        store.edit(store.meals.editing!!.copy(name = "Autre nom"))
        store.stopEditing()
        assertTrue(store.meals.leaving)
        store.keepEditing()
        assertFalse(store.meals.leaving)
        assertEquals("Autre nom", store.meals.editing!!.name)

        store.edit(store.meals.editing!!.copy(name = recipe.name))
        store.stopEditing()
        assertNull("typed, then put back", store.meals.editing)

        store.editRecipe(recipe)
        store.edit(store.meals.editing!!.copy(name = "Autre nom"))
        store.stopEditing()
        store.dropChanges()
        assertNull(store.meals.editing)
        assertFalse(store.meals.leaving)
        store.editRecipe(recipe)
        assertEquals(recipe.name, store.meals.editing!!.name)
    }

    @Test fun `deleting a recipe can be undone`() = run {
        val store = store()
        relay.on("DELETE /recipe-book/b2", "recipe_deleted")
        store.deleteRecipe(store.meals.book!!.first { it.recipeId == "b2" })
        assertTrue(store.now.notice!!.undo is Undo.Change)
        assertTrue(store.meals.book!!.none { it.recipeId == "b2" })
    }

    @Test fun `weeks are named as one says them`() {
        assertEquals("21 – 27 décembre", weekTitle(monday))
        assertEquals("28 décembre – 3 janvier", weekTitle(monday.plusWeeks(1)))
        assertEquals("Semaine en cours", weekDistance(monday, monday.plusDays(3)))
        assertEquals("Dans 1 semaine", weekDistance(monday.plusWeeks(1), monday.plusDays(6)))
        assertEquals("Il y a 2 semaines", weekDistance(monday.minusWeeks(2), monday))
    }

    @Test fun `quantities follow the portions when they are numbers`() {
        assertEquals("1200", scaled("800", 4, 6))
        assertEquals("1", scaled("2", 4, 2))
        assertEquals("0,5", scaled("1", 4, 2))
        assertEquals("1", scaled("1/2", 2, 4))
        assertEquals("2,25", scaled("1,5", 4, 6))
        assertEquals("une pincée", scaled("une pincée", 4, 6))
        assertEquals("2 à 3", scaled("2 à 3", 4, 8))
        assertEquals("0,3", scaled("0,3", 4, 4))
    }

    @Test fun `an incomplete recipe says what is missing`() {
        assertEquals(listOf("le titre", "une catégorie", "les durées", "la difficulté", "les ustensiles", "un ingrédient avec sa quantité", "une étape"),
            RecipeForm(key = "k").missing())
    }

    @Test fun `odd plans are not shown as weeks`() {
        val odd = Json { ignoreUnknownKeys = true }.decodeFromString<Proposal>(
            """{"proposal_id":"1","status":"s","effect":"E","details":{"meal_plan":[{"date":"x"}],"items":3}}""")
        assertNull(weekPlan(odd))
        assertEquals("E", proposalTitle(odd))
    }
}
