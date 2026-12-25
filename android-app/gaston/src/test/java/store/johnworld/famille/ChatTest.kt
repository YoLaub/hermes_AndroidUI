package store.johnworld.famille

import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatTest {
    private val relay = FakeRelay().apply {
        on("GET /today", "today")
        on("GET /proposals", "no_proposals")
        on("GET /shopping-lists/active", "list_active")
        on("GET /shopping-lists/suggestions", "suggestions")
        on("GET /menu/weeks/2026-12-21", "week")
        on("GET /recipe-book", "book")
        on("GET /weekly-planning-jobs/active", "list_none")
    }

    private suspend fun TestScope.store() = GastonStore(MemoryTokens("t"), relay::api, backgroundScope, MemoryDrafts(), MemoryKept(),
        UnconfinedTestDispatcher(testScheduler)) { LocalDateTime.parse("2026-12-24T10:00") }.apply { start() }

    private fun run(test: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { test() }
    private fun answers(fixture: String?, code: Int = 200) = relay.on("POST /conversations/gaston/messages", fixture, code)
    private val GastonStore.thread get() = state.value.chat.exchanges

    @Test fun `a question gets its answer, with what Gaston understood`() = run {
        val store = store()
        answers("chat_answer")
        store.ask("  Combien de riz pour 4 ? ")
        val exchange = store.thread.single()
        assertEquals("Combien de riz pour 4 ?", exchange.question)
        assertEquals("Comptez 60 g de riz cru par personne, soit 240 g pour vous quatre.", exchange.reply!!.message)
        assertEquals(listOf("Riz", "4 personnes"), exchange.reply!!.understood)
        assertEquals("""{"message":"Combien de riz pour 4 ?"}""", FakeRelay.bodyOf(relay.asked.last { it.method == "POST" }))
        store.ask("   ")
        assertEquals(1, store.thread.size)
    }

    @Test fun `a proposal is decided in the conversation, and the thread remembers it`() = run {
        val store = store()
        answers("chat_meal")
        relay.on("GET /proposals", "chat_meal_listed")
        store.ask("Un dîner sans four pour demain soir ?")
        val proposal = store.thread.single().reply!!.proposal!!
        assertEquals(listOf(proposal.proposalId), store.state.value.proposals.map { it.proposalId })
        relay.on("POST /proposals/${proposal.proposalId}/confirm", "confirmed")
        relay.on("GET /proposals", "no_proposals")
        store.confirm(store.state.value.proposals.single())
        assertEquals(true, store.thread.single().accepted)
    }

    @Test fun `without an answer nothing is sent again until the parent asks`() = run {
        val store = store()
        relay.offline = true
        store.ask("Il manque du lait")
        assertTrue(store.thread.single().failed)
        assertEquals(1, relay.calls("POST").size)
        relay.offline = false
        answers("chat_stock")
        store.askAgain(store.thread.single())
        assertFalse(store.thread.single().failed)
        assertEquals("Il manque du lait", store.thread.single().question)
        assertEquals(2, relay.calls("POST").size)
    }

    @Test fun `Gaston being unavailable is said in the thread`() = run {
        val store = store()
        answers(null, 503)
        store.ask("Bonjour")
        assertTrue(store.thread.single().failed)
        assertFalse(store.state.value.chat.waiting)
    }

    @Test fun `planning a week goes through the planning page, not through a sentence`() = run {
        val store = store()
        relay.on("POST /weekly-planning-jobs", "job_queued", 202)
        relay.on("GET /menu/weeks/2027-01-04", "no_proposals")
        store.ask("Planifie la semaine")
        assertEquals(listOf("/weekly-planning-jobs"), relay.calls("POST"))
        assertEquals("Je prépare la semaine du 4 janvier. Vous la relirez dans l’onglet Repas.", store.thread.single().reply!!.message)
    }

    @Test fun `the week a parent names is the one planned`() {
        val today = LocalDate.parse("2026-12-24")
        assertEquals(WeekAsked(null), weekAsked("Planifie la semaine", today))
        assertEquals(WeekAsked(LocalDate.parse("2026-12-28")), weekAsked("Tu planifies la semaine prochaine ?", today))
        assertEquals(WeekAsked(LocalDate.parse("2026-12-21")), weekAsked("planifie cette semaine", today))
        assertNull(weekAsked("Une idée pour la semaine", today))
    }

    @Test fun `a recipe without a day is confirmed for the day the parent picks`() = run {
        val store = store()
        answers("chat_no_day")
        store.ask("Une idée sans viande")
        val proposal = store.thread.single().reply!!.proposal!!
        assertNull(proposedSlot(proposal))
        assertFalse(decidableHere(proposal))
        relay.on("POST /proposals/${proposal.proposalId}/confirm", "confirmed")
        store.confirm(proposal, MealSlot("2026-12-26", "dîner"))
        assertEquals("""{"menu_slot":{"date":"2026-12-26","meal_type":"dîner","timezone":"Europe/Paris"}}""",
            FakeRelay.bodyOf(relay.asked.last { it.method == "POST" }))
    }

    @Test fun `the days offered are the seven the relay accepts, with what is already planned`() = run {
        val store = store()
        val days = freeChoice(store.state.value, LocalDate.parse("2026-12-24"))
        assertEquals(14, days.size)
        assertEquals("2026-12-30", days.last().first.date)
        assertNotNull(days.first { it.first == MealSlot("2026-12-25", "dîner") }.second)
        assertNull(days.last().second)
    }

    @Test fun `each kind of proposal names itself`() = run {
        val store = store()
        answers("chat_stock")
        store.ask("Il manque du lait")
        assertEquals("Lait : il n’y en a plus", proposalTitle(store.thread.last().reply!!.proposal!!))
        answers("chat_shopping")
        store.ask("Fais les courses")
        val list = store.thread.last().reply!!.proposal!!
        assertEquals("Courses", proposalTitle(list))
        assertEquals("Riz · 1 kg, Citron · 2", proposalText(list))
    }

    @Test fun `signing out forgets the conversation`() = run {
        val store = store()
        answers("chat_answer")
        store.ask("Combien de riz pour 4 ?")
        store.signOut()
        assertEquals(emptyList<Exchange>(), store.thread)
    }
}
