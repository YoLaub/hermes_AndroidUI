package store.johnworld.famille

import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GastonStoreTest {
    private val relay = FakeRelay().apply {
        on("GET /today", "today")
        on("GET /proposals", "proposals")
        on("GET /shopping-lists/active", "list_active")
        on("GET /shopping-lists/suggestions", "suggestions")
        on("GET /recipe-book", "book")
        on("GET /weekly-planning-jobs/active", "list_none")
        on("GET /menu/weeks/2026-12-21", "week")
    }
    private val tokens = MemoryTokens("a-token")
    private fun TestScope.store(tokens: MemoryTokens = this@GastonStoreTest.tokens) =
        GastonStore(tokens, relay::api, backgroundScope, MemoryDrafts(), UnconfinedTestDispatcher(testScheduler)) { LocalDateTime.parse("2026-12-24T10:00") }

    private fun run(test: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { test() }
    private val GastonStore.now get() = state.value
    private fun GastonStore.item(label: String) = now.list!!.items.first { it.label == label }

    @Test fun `a stored token opens the app and loads the day`() = run {
        val store = store().apply { start() }

        assertEquals(Session.SignedIn, store.now.session)
        assertEquals(listOf("Gratin de courgettes"), store.now.today!!.meals)
        assertEquals(1, store.now.proposals.size)
        assertEquals("Bearer a-token", relay.asked.first().header("Authorization"))
    }

    @Test fun `without a token the app asks for one, checks it, then keeps it`() = run {
        val empty = MemoryTokens()
        val store = store(empty).apply { start() }
        assertEquals(Session.SignedOut(), store.now.session)

        store.signIn("  pasted\n")

        assertEquals("pasted", empty.token)
        assertEquals(Session.SignedIn, store.now.session)
    }

    @Test fun `a refused token, a missing network and a full keystore are told apart`() = run {
        val empty = MemoryTokens(storable = false)
        val store = store(empty).apply { start() }

        store.signIn("fine")
        assertEquals(Session.SignedOut(SignInProblem.NotStored), store.now.session)
        relay.on("GET /today", "unauthorized", 401)
        store.signIn("wrong")
        assertEquals(Session.SignedOut(SignInProblem.Refused), store.now.session)
        relay.offline = true
        store.signIn("any")
        assertEquals(Session.SignedOut(SignInProblem.Network), store.now.session)
        assertNull(empty.token)
    }

    @Test fun `a revoked token sends back to the sign-in screen and is forgotten`() = run {
        val store = store().apply { start() }
        relay.on("GET /today", "unauthorized", 401)

        store.refresh()

        assertEquals(Session.SignedOut(SignInProblem.Refused), store.now.session)
        assertNull(tokens.token)
        assertNull("nothing of the family stays on screen", store.now.today)
    }

    @Test fun `losing the network keeps what was read and says so`() = run {
        val store = store().apply { start() }
        relay.offline = true

        store.refresh()

        assertTrue(store.now.offline)
        assertNotNull(store.now.today)
        assertEquals(Session.SignedIn, store.now.session)
    }

    @Test fun `ticking shows at once and can be undone`() = run {
        val store = store().apply { start() }
        val item = store.item("Courgettes")
        relay.on("PATCH /shopping-lists/${store.now.list!!.listId}/items/${item.itemId}", "item_checked")

        store.setChecked(item, true)
        assertTrue(store.item("Courgettes").checked)
        assertEquals("Courgettes : dans le panier", store.now.notice!!.text)

        relay.on("PATCH /shopping-lists/${store.now.list!!.listId}/items/${item.itemId}", "list_active")
        store.undo()
        assertEquals("""{"checked":false}""", FakeRelay.bodyOf(relay.asked.last()))
        assertTrue(!store.item("Courgettes").checked)
        assertNull(store.now.notice)
    }

    @Test fun `a tick the relay did not take is put back`() = run {
        val store = store().apply { start() }
        relay.offline = true

        store.setChecked(store.item("Courgettes"), true)

        assertTrue(!store.item("Courgettes").checked)
        assertNull("nothing to undo", store.now.notice!!.undo)
    }

    @Test fun `adding again after a lost answer sends the same key`() = run {
        val store = store().apply { start() }
        relay.offline = true
        assertTrue(!store.add("Lait", "1 L"))
        relay.offline = false
        relay.on("POST /shopping-lists/active/items", "item_added")

        assertTrue(store.add("Lait", "1 L"))

        val sent = relay.asked.filter { it.method == "POST" }
        assertEquals("""{"label":"Lait","quantity_text":"1 L"}""", FakeRelay.bodyOf(sent.last()))
        assertEquals(sent.first().header("Idempotency-Key"), sent.last().header("Idempotency-Key"))
        assertNotNull(sent.last().header("Idempotency-Key"))

        store.add("Lait", "1 L")
        assertTrue("a second real add is a new gesture",
            relay.asked.last { it.method == "POST" }.header("Idempotency-Key") != sent.last().header("Idempotency-Key"))
    }

    @Test fun `closing keeps what is left and undoes through the relay`() = run {
        val store = store().apply { start() }
        relay.on("POST /shopping-lists/${store.now.list!!.listId}/complete", "list_closed")

        store.closeList()
        assertEquals(3, store.now.list!!.items.size)
        val undo = store.now.notice!!.undo as Undo.Change

        relay.on("POST /undo/${undo.changeId}", "undone")
        store.undo()
        assertEquals("the list is read again", 4, store.now.list!!.items.size)

        relay.on("POST /undo/${undo.changeId}", "undo_twice", 409)
        relay.on("POST /shopping-lists/${store.now.list!!.listId}/complete", "list_closed")
        store.closeList()
        store.undo()
        assertEquals("Trop tard : quelque chose a changé depuis.", store.now.notice!!.text)
    }

    @Test fun `a decision without an answer is never sent again by the app`() = run {
        val store = store().apply { start() }
        val proposal = store.now.proposals.single()
        relay.offline = true

        store.confirm(proposal)
        relay.offline = false
        store.refresh()

        assertEquals(1, relay.calls("POST").size)
        assertEquals(1, store.now.proposals.size)
    }

    @Test fun `confirming and setting aside remove the card`() = run {
        val store = store().apply { start() }
        val proposal = store.now.proposals.single()
        relay.on("POST /proposals/${proposal.proposalId}/reject", null, 204)
        relay.on("GET /proposals", "no_proposals")

        store.reject(proposal)

        assertEquals(emptyList<Any>(), store.now.proposals)
        assertNull(store.now.deciding)
    }

    @Test fun `signing out forgets the token and the family's data`() = run {
        val store = store().apply { start() }
        store.signOut()
        assertEquals(Session.SignedOut(), store.now.session)
        assertNull(store.now.today)
        assertEquals(emptyMap<Any, Any>(), store.now.meals.weeks)
        assertNull(tokens.token)
    }
}
