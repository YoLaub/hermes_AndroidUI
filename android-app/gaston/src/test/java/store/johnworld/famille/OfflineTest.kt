package store.johnworld.famille

import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineTest {
    private val relay = FakeRelay().apply {
        on("GET /today", "today")
        on("GET /proposals", "proposals")
        on("GET /shopping-lists/active", "list_active")
        on("GET /shopping-lists/suggestions", "suggestions")
        on("GET /menu/weeks/2026-12-21", "week")
        on("GET /recipe-book", "book")
        on("GET /weekly-planning-jobs/active", "list_none")
    }
    private val phone = MemoryKept()
    private var now = LocalDateTime.parse("2026-12-24T10:00")
    private val monday = LocalDate.parse("2026-12-21")
    private val listId = "eeaf8e3f-0dde-481e-978c-86212b786901"

    private suspend fun TestScope.opened(token: String? = "t") = GastonStore(MemoryTokens(token), relay::api, backgroundScope, MemoryDrafts(), phone,
        UnconfinedTestDispatcher(testScheduler)) { now }.apply { start() }

    /** Opened with a network, which is then lost. */
    private suspend fun TestScope.cutOff() = opened().also { relay.offline = true; it.refresh() }

    private fun run(test: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { test() }
    private val GastonStore.now get() = state.value
    private fun GastonStore.item(label: String) = now.list!!.items.first { it.label == label }
    private fun writes() = relay.asked.filter { it.method != "GET" }
    private fun checking(label: GastonStore, name: String) = "PATCH /shopping-lists/$listId/items/${label.item(name).itemId}"

    @Test fun `opened without a network, the app shows what it last read and how old it is`() = run {
        opened()
        relay.offline = true
        now = now.plusHours(2)

        val store = opened()

        assertTrue(store.now.offline)
        assertEquals(listOf("Gratin de courgettes"), store.now.today!!.meals)
        assertEquals(4, store.now.list!!.items.size)
        assertEquals(9, store.now.stock!!.size)
        assertEquals("il y a 2 h", ago(store.now.readAt!!, now))
        assertEquals("a proposal may have been decided since: it is not kept", 0, store.now.proposals.size)
    }

    @Test fun `opened without a network, the book, the menus and their pictures are still there`() = run {
        relay.on("GET /menu/weeks/2026-12-28", "week_swapped")
        relay.on("GET /menu/weeks/2026-12-14", "week_past")
        relay.on("GET /dish-drawings/47dddd4f5bb4e1d739e9bcf055d8b6b7", "dish_drawing")
        val drawn = opened().apply { showWeek(monday.minusWeeks(1)) }.now
        val picture = drawn.meals.book!!.firstNotNullOf { it.drawingId }
        assertTrue(drawn.drawings.getValue(picture).isNotEmpty())
        relay.offline = true

        val store = opened()

        assertEquals(drawn.meals.book, store.now.meals.book)
        assertEquals(drawn.meals.weeks[monday], store.now.meals.shown)
        assertEquals("next week's menu is read without being opened", drawn.meals.weeks[monday.plusWeeks(1)]!!, store.now.meals.weeks[monday.plusWeeks(1)])
        assertEquals("no use for the past", setOf(monday, monday.plusWeeks(1)), store.now.meals.weeks.keys)
        assertEquals(drawn.drawings[picture], store.now.drawings[picture])
        val kept = phone.kept!!
        assertEquals(kept, Json.decodeFromString<Kept>(Json.encodeToString(kept)))
    }

    @Test fun `a next week that cannot be read does not make the app look offline`() = run {
        assertFalse(opened().now.offline)
    }

    @Test fun `a picture that could not be read is asked for again`() = run {
        opened() // answered 404
        assertEquals(emptyMap<String, Any>(), phone.kept!!.drawings)
        relay.on("GET /dish-drawings/47dddd4f5bb4e1d739e9bcf055d8b6b7", "dish_drawing")
        opened()
        assertEquals(setOf("47dddd4f5bb4e1d739e9bcf055d8b6b7"), phone.kept!!.drawings.keys)
        opened()
        assertEquals("already on the phone", 2, relay.calls("GET").count { it.endsWith("47dddd4f5bb4e1d739e9bcf055d8b6b7") })
    }

    @Test fun `what is kept survives being written down`() = run {
        cutOff().apply { add("Lait", "1 L"); setChecked(item("Courgettes"), true); setStatus(now.stock!!.first { it.label == "œufs" }, "out") }
        val kept = phone.kept!!
        assertEquals(3, kept.waiting.size)
        assertEquals(kept, Json.decodeFromString<Kept>(Json.encodeToString(kept)))
    }

    @Test fun `an add without a network shows at once, waits, and leaves with one key`() = run {
        val store = cutOff()

        assertTrue("the field can be emptied", store.add("Lait", "1 L"))

        assertEquals("1 L", store.item("Lait").quantityText)
        val key = store.now.waiting.single().key
        assertTrue(writes().all { it.header("Idempotency-Key") == key })
        relay.offline = false
        relay.on("POST /shopping-lists/active/items", "item_added")
        store.refresh()

        assertEquals(key, writes().last().header("Idempotency-Key"))
        assertEquals("""{"label":"Lait","quantity_text":"1 L"}""", FakeRelay.bodyOf(writes().last()))
        assertEquals(emptyList<Any>(), store.now.waiting)
        assertFalse(store.now.offline)
        val sent = writes().size
        store.refresh()
        assertEquals("sent once", sent, writes().size)
    }

    @Test fun `an answer lost on the way leaves the add waiting under the key already sent`() = run {
        val store = opened()
        relay.offline = true
        store.add("Lait", null)
        assertEquals(writes().single().header("Idempotency-Key"), store.now.waiting.single().key)
        assertTrue(store.now.offline)
    }

    @Test fun `a gesture waiting is found again when the app is reopened`() = run {
        cutOff().add("Lait", null)
        relay.offline = false
        relay.on("POST /shopping-lists/active/items", "item_added")
        val before = writes().size

        val store = opened()

        assertEquals(before + 1, writes().size)
        assertEquals(emptyList<Any>(), store.now.waiting)
        assertEquals(emptyList<Any>(), phone.kept!!.waiting)
    }

    @Test fun `the last word on an item is the only one sent`() = run {
        val store = cutOff()
        store.setChecked(store.item("Courgettes"), true)
        assertTrue(store.item("Courgettes").checked)
        store.setChecked(store.item("Courgettes"), false)
        assertFalse(store.item("Courgettes").checked)
        assertEquals("Décoché : Courgettes", waitingText(store.now.waiting.single()))
    }

    @Test fun `an item added then put in the basket without a network ends up checked`() = run {
        val store = cutOff()
        store.add("lentilles corail", null)
        store.setChecked(store.now.list!!.items.last(), true)
        assertTrue(store.now.list!!.items.last().checked)
        assertEquals("one gesture on the same item", 1, store.now.waiting.size)
        relay.offline = false
        relay.on("POST /shopping-lists/active/items", "list_active") // the relay's own id for it
        val tick = checking(store, "Lentilles corail")
        relay.on(tick, "item_checked")
        store.refresh()

        assertEquals(tick, writes().last().let { "${it.method} ${it.url.encodedPath.removePrefix("/api/gaston")}" })
        assertEquals("""{"checked":true}""", FakeRelay.bodyOf(writes().last()))
        assertEquals(emptyList<Any>(), store.now.waiting)
    }

    @Test fun `a shortage without a network marks the stock and joins the list`() = run {
        val store = cutOff()
        store.setStatus(store.now.stock!!.first { it.label == "œufs" }, "out")
        assertEquals("out", store.now.stock!!.first { it.label == "œufs" }.status)
        assertNotNull(store.item("Œufs"))
        relay.offline = false
        relay.on("POST /inventory/shortages", "stock_shortage", 201)
        store.refresh()
        assertEquals("""{"label":"Œufs","status":"out"}""", FakeRelay.bodyOf(writes().last()))
        assertEquals(emptyList<Any>(), store.now.waiting)
    }

    @Test fun `a waiting gesture can be cancelled, from the bar or from the list`() = run {
        val store = cutOff()
        store.setChecked(store.item("Courgettes"), true)
        store.undo()
        assertFalse(store.item("Courgettes").checked)
        store.add("Lait", null)
        store.cancelWaiting(store.now.waiting.single().key)
        assertEquals(4, store.now.list!!.items.size)
        val sent = writes().size
        relay.offline = false
        store.refresh()
        assertEquals("nothing leaves", sent, writes().size)
    }

    @Test fun `cancelled while it was leaving, a gesture is taken back`() = run {
        val store = cutOff()
        store.add("Lait", null)
        store.setChecked(store.item("Courgettes"), true)
        val tick = checking(store, "Courgettes")
        relay.offline = false
        relay.on("POST /shopping-lists/active/items", "item_added")
        relay.on("POST /undo/${FakeRelay.recorded("item_added").substringAfter("change_id\": \"").substringBefore('"')}", "undone")
        relay.on(tick, "item_checked")
        relay.meanwhile = { call -> if (call.method != "GET" && "/undo/" !in call.url.encodedPath) store.now.waiting.firstOrNull()?.let { store.cancelWaiting(it.key) } }
        store.refresh()

        assertEquals(listOf("POST", "POST", "PATCH", "PATCH"), writes().takeLast(4).map { it.method })
        assertTrue(writes()[writes().size - 3].url.encodedPath.contains("/undo/"))
        assertEquals("""{"checked":false}""", FakeRelay.bodyOf(writes().last()))
        assertEquals(emptyList<Any>(), store.now.waiting)
        assertFalse(store.item("Courgettes").checked)
    }

    @Test fun `after a day a gesture is dropped, and the parent is told`() = run {
        cutOff().add("Lait", null)
        now = now.plusHours(24)
        relay.offline = false
        val before = writes().size

        val store = opened()

        assertEquals(before, writes().size)
        assertEquals(emptyList<Any>(), store.now.waiting)
        assertEquals("« Lait » attendait depuis plus de 24 h : pas envoyé.", store.now.notice!!.text)
    }

    @Test fun `a gesture the relay refuses does not hold the others`() = run {
        val store = cutOff()
        store.setChecked(store.item("Courgettes"), true) // answered 404: no longer on the list
        store.add("Lait", null)
        relay.offline = false
        relay.on("POST /shopping-lists/active/items", "item_added")
        store.refresh()
        assertEquals(emptyList<Any>(), store.now.waiting)
        assertEquals("« Courgettes » a changé entre-temps : pas envoyé.", store.now.notice!!.text)
    }

    @Test fun `a relay being restarted is as good as no network`() = run {
        val store = opened()
        relay.on("POST /shopping-lists/active/items", null, 502)
        assertTrue(store.add("Lait", null))
        store.refresh()
        assertEquals(1, store.now.waiting.size)
        assertFalse("the reading worked", store.now.offline)
        relay.on("POST /shopping-lists/active/items", null, 429)
        store.refresh()
        assertEquals("asked to slow down: it waits", 1, store.now.waiting.size)
    }

    @Test fun `the list is not closed before what waits has left`() = run {
        val store = cutOff()
        store.setChecked(store.item("Courgettes"), true)
        store.closeList()
        assertTrue(writes().none { it.url.encodedPath.endsWith("/complete") })
        relay.offline = false
        relay.on(checking(store, "Courgettes"), "item_checked")
        relay.on("POST /shopping-lists/$listId/complete", "list_closed")
        store.closeList()
        assertEquals(listOf("PATCH", "POST"), writes().takeLast(2).map { it.method })
    }

    @Test fun `a decision never waits`() = run {
        val store = opened()
        val proposal = store.now.proposals.single()
        relay.offline = true
        store.confirm(proposal)
        store.reject(proposal)
        assertEquals(emptyList<Any>(), store.now.waiting)
        val sent = writes().size
        relay.offline = false
        store.refresh()
        assertEquals(sent, writes().size)
    }

    @Test fun `signing out leaves nothing of the family on the phone`() = run {
        val store = cutOff()
        store.add("Lait", null)
        store.signOut()
        assertNull(phone.kept)
    }

    @Test fun `ages and delays are said simply`() {
        val at = LocalDateTime.parse("2026-12-24T10:00")
        assertEquals("à l’instant", ago(at, at.plusSeconds(40)))
        assertEquals("il y a 5 min", ago(at, at.plusMinutes(5)))
        assertEquals("il y a 1 jour", ago(at, at.plusHours(30)))
        assertEquals("il y a 3 jours", ago(at, at.plusDays(3)))
        val add = Waiting.Add("k", "Lait", at.toString())
        assertEquals("Expire dans 22 h", expiryText(add, at.plusMinutes(90)))
        assertEquals("Expire dans moins d’une heure", expiryText(add, at.plusMinutes(23 * 60 + 30)))
        assertEquals("Ajout : Lait", waitingText(add))
        assertEquals("Pénurie signalée : Beurre", waitingText(Waiting.Shortage("k", "Beurre", at.toString(), "out")))
        assertEquals("Presque fini : Beurre", waitingText(Waiting.Shortage("k", "Beurre", at.toString(), "low")))
    }
}
