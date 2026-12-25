package store.johnworld.famille

import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StockTest {
    private val relay = FakeRelay().apply {
        on("GET /today", "today")
        on("GET /proposals", "no_proposals")
        on("GET /shopping-lists/active", "list_active")
        on("GET /shopping-lists/suggestions", "suggestions")
        on("GET /menu/weeks/2026-12-21", "week")
        on("GET /recipe-book", "book")
        on("GET /weekly-planning-jobs/active", "list_none")
        on("POST /inventory", "stock_written", 201)
    }

    private suspend fun TestScope.store() = GastonStore(MemoryTokens("t"), relay::api, backgroundScope, MemoryDrafts(), MemoryKept(),
        UnconfinedTestDispatcher(testScheduler)) { LocalDateTime.parse("2026-12-24T10:00") }.apply { start() }

    private fun run(test: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { test() }
    private fun GastonStore.item(name: String) = state.value.stock!!.first { it.label == name }
    private fun sent() = relay.asked.last { it.method != "GET" }

    @Test fun `the stock is shown place by place`() = run {
        val stock = store().state.value.stock!!
        val places = byPlace(stock)
        assertEquals(listOf("Frigo", "Congélateur", "Cellier", "Maison"), places.map { it.first })
        assertEquals("Beurre", places.first().second.first().name)
        assertEquals("Éponges", places.last().second.last().name)
        assertEquals("accents and ligatures do not push a name to the end", "Œufs", places.first().second.last().name)
        assertEquals(stock.count { it.status == "low" || it.status == "out" }, runningOut(stock))
    }

    @Test fun `no more eggs goes on the shopping list at once, and can be undone`() = run {
        val store = store()
        relay.on("POST /inventory/shortages", "stock_shortage", 201)
        store.setStatus(store.item("œufs"), "out")
        assertEquals("""{"label":"Œufs","status":"out"}""", FakeRelay.bodyOf(sent()))
        assertTrue(sent().header("Idempotency-Key")!!.isNotEmpty())
        assertEquals("Œufs : sur la liste de courses", store.state.value.notice!!.text)
        assertTrue(store.state.value.notice!!.undo is Undo.Change)
    }

    @Test fun `an item kept in two places changes only where the parent said`() = run {
        val store = store()
        val frozen = store.state.value.stock!!.first { it.label == "beurre" && it.location == "congélateur" }
        relay.on("PATCH /inventory/${frozen.itemId}", "stock_written")
        store.setStatus(frozen, "out")
        assertEquals("PATCH", sent().method)
        assertEquals("""{"status":"out"}""", FakeRelay.bodyOf(sent()))
    }

    @Test fun `being back in stock is a simple change`() = run {
        val store = store()
        val rice = store.item("riz basmati")
        relay.on("PATCH /inventory/${rice.itemId}", "stock_written")
        store.setStatus(rice, "confirmed")
        assertEquals("""{"status":"confirmed"}""", FakeRelay.bodyOf(sent()))
        assertEquals("Riz basmati : en stock", store.state.value.notice!!.text)
    }

    @Test fun `a new item says where it is`() = run {
        val store = store()
        assertTrue(store.saveStock(StockForm(name = " Éponges ", quantity = "3", location = "maison")))
        assertEquals("""{"label":"Éponges","location":"maison","quantity_text":"3","status":"confirmed"}""", FakeRelay.bodyOf(sent()))
        assertEquals("Éponges : à la maison", store.state.value.notice!!.text)
        assertFalse("a name and a place are needed", StockForm(name = "Sel").complete)
    }

    @Test fun `editing sends what changed, and an emptied quantity is really emptied`() = run {
        val store = store()
        val eggs = store.item("œufs")
        relay.on("PATCH /inventory/${eggs.itemId}", "stock_written")
        assertTrue(store.saveStock(StockForm(eggs).copy(quantity = "", location = "cellier")))
        assertEquals("""{"location":"cellier","quantity_text":null}""", FakeRelay.bodyOf(sent()))
        val before = relay.asked.size
        assertTrue("nothing changed, nothing sent", store.saveStock(StockForm(eggs)))
        assertEquals(before, relay.asked.size)
    }

    @Test fun `a refused edit keeps the form open and says why`() = run {
        val store = store()
        val eggs = store.item("œufs")
        relay.on("PATCH /inventory/${eggs.itemId}", null, 409)
        assertFalse(store.saveStock(StockForm(eggs).copy(location = "cellier")))
        assertEquals("Cet article est déjà noté à cet endroit.", store.state.value.notice!!.text)
        relay.on("PATCH /inventory/${eggs.itemId}", null, 422)
        assertFalse(store.saveStock(StockForm(eggs).copy(quantity = "-2")))
        assertEquals("Ce nom ou cette quantité n’est pas possible.", store.state.value.notice!!.text)
    }

    @Test fun `an item can be taken out and put back`() = run {
        val store = store()
        val eggs = store.item("œufs")
        relay.on("DELETE /inventory/${eggs.itemId}", "stock_deleted")
        val left = relay.asked.size
        store.removeStock(eggs)
        assertTrue(relay.asked.size > left)
        assertTrue(store.state.value.notice!!.undo is Undo.Change)
    }

    @Test fun `typing finds what is already at home`() = run {
        val stock = store().state.value.stock!!
        assertEquals(listOf("Œufs"), stockMatching("oeu", stock).map { it.name })
        assertEquals(2, stockMatching("beurre", stock).size)
        assertEquals(emptyList<Any>(), stockMatching(" ", stock))
    }

    @Test fun `without a network only a shortage can be said`() = run {
        val store = store()
        relay.offline = true
        store.setStatus(store.item("riz basmati"), "confirmed")
        assertEquals("out", store.item("riz basmati").status)
        assertNull(store.state.value.notice!!.undo)
    }
}
