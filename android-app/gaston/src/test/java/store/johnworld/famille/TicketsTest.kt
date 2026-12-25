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
class TicketsTest {
    private val relay = FakeRelay().apply {
        on("GET /today", "today")
        on("GET /proposals", "no_proposals")
        on("GET /shopping-lists/active", "list_active")
        on("GET /shopping-lists/suggestions", "suggestions")
        on("GET /menu/weeks/2026-12-21", "week")
        on("GET /recipe-book", "book")
        on("GET /weekly-planning-jobs/active", "list_none")
        on("POST /receipts/imports", "receipt_read", 202)
    }
    private val photo = Ticket("PHOTO".toByteArray(), "image/jpeg")

    private suspend fun TestScope.store() = GastonStore(MemoryTokens("t"), relay::api, backgroundScope, MemoryDrafts(), MemoryKept(),
        UnconfinedTestDispatcher(testScheduler)) { LocalDateTime.parse("2026-12-24T10:00") }.apply { start() }

    private fun run(test: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { test() }
    private fun sent() = relay.asked.last { it.method != "GET" }
    private fun GastonStore.problem() = state.value.ticket as TicketReading.Problem

    @Test fun `a ticket becomes lines to check, only the sure ones ticked`() = run {
        val store = store()
        store.readTicket(fromCamera = true) { photo }
        val proposal = store.state.value.proposals.single()
        assertEquals(TicketReading.Read(proposal.proposalId), store.state.value.ticket)
        val lines = ticketLines(proposal)!!
        assertEquals(TicketLine("Lait demi-écrémé", "1 L", doubtful = false), lines.first())
        assertEquals(TicketLine("Gruyère râpé", null, doubtful = true), lines.last())
        assertEquals(setOf(0, 1, 2), sureLines(lines))
        assertEquals("Ticket de caisse", proposalTitle(proposal))
        assertEquals("5 articles reconnus, dont 2 à vérifier.", proposalText(proposal))
        assertFalse(decidableHere(proposal))
    }

    @Test fun `the file leaves without its name`() = run {
        store().readTicket(fromCamera = false) { Ticket("%PDF-1".toByteArray(), "application/pdf") }
        val body = FakeRelay.bodyOf(sent())
        assertTrue(body, body.contains("name=\"file\"; filename=\"ticket.pdf\"") && body.contains("Content-Type: application/pdf") && body.contains("%PDF-1"))
    }

    @Test fun `only the ticked lines are added`() = run {
        val store = store()
        store.readTicket(fromCamera = true) { photo }
        val proposal = store.state.value.proposals.single()
        relay.on("POST /proposals/${proposal.proposalId}/confirm", "confirmed")
        store.confirm(proposal, kept = setOf(4, 0))
        assertEquals("""{"kept_items":[0,4]}""", FakeRelay.bodyOf(relay.asked.last { it.method == "POST" }))
        assertEquals("2 articles ajoutés à la maison", store.state.value.notice!!.text)
        assertTrue(store.state.value.proposals.isEmpty())
    }

    @Test fun `each failure says what to do, and none adds anything`() = run {
        val store = store()
        relay.on("POST /receipts/imports", "receipt_empty", 202)
        store.readTicket(fromCamera = true) { photo }
        assertEquals("Ticket illisible.", store.problem().title)
        assertTrue(store.problem().fromCamera)
        for ((code, title) in listOf(422 to "Ticket illisible.", 413 to "Fichier trop lourd.", 503 to "Gaston ne peut pas lire de ticket pour l’instant.")) {
            relay.on("POST /receipts/imports", null, code)
            store.readTicket(fromCamera = false) { photo }
            assertEquals(title, store.problem().title)
        }
        relay.offline = true
        store.readTicket(fromCamera = false) { photo }
        assertEquals("Pas de réponse.", store.problem().title)
        assertTrue(store.state.value.proposals.isEmpty())
    }

    @Test fun `a file that cannot be opened or is too heavy is not sent`() = run {
        val store = store()
        val before = relay.asked.size
        store.readTicket(fromCamera = false) { null }
        assertEquals("Fichier illisible.", store.problem().title)
        store.readTicket(fromCamera = false) { Ticket(ByteArray(MAX_TICKET_BYTES + 1), "application/pdf") }
        assertEquals("Fichier trop lourd.", store.problem().title)
        assertEquals(before, relay.asked.size)
    }

    @Test fun `a reading given up opens nothing, but what Gaston read still waits`() = run {
        val store = store()
        store.readTicket(fromCamera = true) { store.leaveTicket(); photo }
        assertNull(store.state.value.ticket)
        assertEquals(1, store.state.value.proposals.size)
    }

    @Test fun `a barcode gives the name of the product`() = run {
        val store = store()
        relay.on("GET /products/3017620422003", "product")
        assertEquals("Nutella", store.productNamed("3017620422003"))
        assertNull(store.productNamed("00000000"))
        assertEquals("Produit inconnu : écrivez son nom.", store.state.value.notice!!.text)
        assertNull(store.productNamed("https://x/../today"))
        assertTrue(relay.asked.none { "x" in it.url.encodedPath.substringAfter("products/", "") })
    }

    @Test fun `Gaston's list waits for the parent`() = run {
        val store = store()
        relay.on("POST /conversations/gaston/messages", "chat_shopping")
        store.askForList()
        val list = proposedLists(store.state.value).single()
        assertEquals(listOf("Riz" to "1 kg", "Citron" to "2"), articles(list))
        assertFalse(store.state.value.listAsked)
        relay.on("POST /proposals/${list.proposalId}/confirm", "confirmed")
        store.confirm(list)
        assertEquals("2 articles ajoutés à vos courses", store.state.value.notice!!.text)
    }

    @Test fun `without a list, Gaston's answer is shown`() = run {
        val store = store()
        relay.on("POST /conversations/gaston/messages", "chat_answer")
        store.askForList()
        assertTrue(proposedLists(store.state.value).isEmpty())
        assertTrue(store.state.value.notice!!.text.startsWith("Comptez 60 g"))
        relay.on("POST /conversations/gaston/messages", null, 503)
        store.askForList()
        assertEquals("Gaston n’a pas répondu. Rien n’a été changé.", store.state.value.notice!!.text)
    }

    @Test fun `a photo is reduced before it leaves`() {
        assertEquals(1, reduction(2000, 1500))
        assertEquals(1, reduction(4000, 3000))
        assertEquals(2, reduction(8160, 6144))
        assertEquals(4, reduction(16320, 12240))
    }
}
