package com.example.hermes.tdah.agent

import com.example.hermes.core.model.ChatMessage
import com.example.hermes.core.model.ClarifyPayload
import com.example.hermes.core.model.HermesSseEvent
import com.example.hermes.tdah.data.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the conversation with the agent turns into what the Agent tab shows. */
class ChatStateTest {

    private fun ChatState.after(vararg events: HermesSseEvent) = events.fold(this) { state, e -> state.on(e) }

    private val sent = ChatState().send("Appeler le garage avant jeudi")

    private fun change(id: String, actor: String = "agent", undone: Boolean = false) =
        Change(id, actor, "t", undone, mapOf("item" to mapOf("insert" to 1)), listOf("Appeler le garage"))

    @Test
    fun sendingAddsTheUserLineAndAnEmptyStreamingReply() {
        assertEquals(listOf(Role.User, Role.Agent), sent.lines.map { it.role })
        assertTrue(sent.streaming && sent.lines[1].text.isEmpty())
    }

    @Test
    fun tokensAndToolsBuildTheReply() {
        val state = sent.after(
            HermesSseEvent.ToolStarted("mcp_tdah_tdah_add_capture", null, null),
            HermesSseEvent.ToolCompleted(null, null, null, false),
            HermesSseEvent.Token("C'est "), HermesSseEvent.Token("noté."),
        )
        assertEquals("C'est noté.", state.lines.last().text)
        assertEquals(ToolLine.Status.Done, state.lines.last().tools.single().status)
    }

    @Test
    fun lineBreaksBeforeTheFirstWordsAreDropped() {
        val state = sent.after(
            HermesSseEvent.ToolStarted("mcp_tdah_tdah_add_capture", null, null),
            HermesSseEvent.Token("\n"), HermesSseEvent.Token("\n"), HermesSseEvent.Token("Ajouté.\nVoilà"),
        )
        assertEquals("Ajouté.\nVoilà", state.lines.last().text)
    }

    @Test
    fun aQuestionWaitsForThePerson() {
        val state = sent.on(HermesSseEvent.ClarifyRequested(ClarifyPayload("Quel jour ?", listOf("Lundi", "Mardi"))))
        assertEquals(Pending.Question("Quel jour ?", listOf("Lundi", "Mardi")), state.pending)
        assertNull(state.answered().pending)
    }

    /** Gap A5 (issue #65): the question stays in the conversation and the chosen reply shows as the person's own. */
    @Test
    fun aQuickReplyShowsAsThePersonsAnswer() {
        val asked = sent.on(HermesSseEvent.ClarifyRequested(ClarifyPayload("Quel jour ?", listOf("Lundi", "Mardi"))))
        val answered = asked.answered("Lundi")
        assertNull(answered.pending)
        assertTrue(answered.streaming)
        assertEquals(listOf(Line(Role.User, "Appeler le garage avant jeudi"), Line(Role.Agent, "Quel jour ?"),
            Line(Role.User, "Lundi"), Line(Role.Agent, "")), answered.lines)
        val ack = answered.on(HermesSseEvent.Token("D'accord, lundi."))
        assertEquals(Line(Role.Agent, "D'accord, lundi."), ack.lines.last())
        assertEquals(4, ack.lines.size)
    }

    @Test
    fun aQuickReplyKeepsWhatTheAgentAlreadyDidInTheTurn() {
        val asked = sent.after(HermesSseEvent.Token("Je regarde."),
            HermesSseEvent.ClarifyRequested(ClarifyPayload("Quel jour ?", listOf("Lundi"))))
        assertEquals(listOf("Appeler le garage avant jeudi", "Je regarde.", "Quel jour ?", "Lundi", ""),
            asked.answered("Lundi").lines.map { it.text })
    }

    @Test
    fun theTurnEndsOnDoneAndTokensAfterAreIgnored() {
        val state = sent.after(HermesSseEvent.Token("Ok"), HermesSseEvent.Done(null), HermesSseEvent.Token(" titre"))
        assertFalse(state.streaming)
        assertEquals("Ok", state.lines.last().text)
    }

    @Test
    fun theAgentsChangesBecomeReceiptsOnItsLastReplyOnce() {
        val replied = sent.after(HermesSseEvent.Token("Noté"), HermesSseEvent.Done(null))
        val state = replied.withReceipts(listOf(change("g2"), change("g1"), change("g0", actor = "user")))
        assertEquals(listOf("g1", "g2"), state.lines.last().receipts.map { it.change.changeGroupId })
        assertEquals(state, state.withReceipts(listOf(change("g2"), change("g1"))))
    }

    @Test
    fun theFreshChangesAreTheAgentsOnesNotShownYetOldestFirst() {
        val replied = sent.after(HermesSseEvent.Done(null)).withReceipts(listOf(change("g1")))
        val fresh = replied.fresh(listOf(change("g3"), change("g2"), change("g1"), change("g0", actor = "user")))
        assertEquals(listOf("g2", "g3"), fresh.map { it.changeGroupId })
    }

    @Test
    fun aChangeOfThePreviousConversationIsNeverFreshForTheNewOne() {
        val old = sent.after(HermesSseEvent.Done(null)).withReceipts(listOf(change("g1")))
        val renewed = old.newConversation()
        // The new turn reads « since start − 2 min »: g1, from the previous conversation, comes back with g2.
        assertEquals(listOf("g2"), renewed.fresh(listOf(change("g2"), change("g1"))).map { it.changeGroupId })
        // Changes read for the previous conversation (its turn cancelled by the reset) are never this one's.
        assertEquals(emptyList<Change>(), renewed.fresh(listOf(change("g3")), conversation = old.conversation))
    }

    @Test
    fun changesSetAsideAtStartAreNeverFresh() {
        val reloaded = ChatState().setAside(listOf(change("g1"), change("g0", actor = "user")))
        assertEquals(listOf("g2"), reloaded.fresh(listOf(change("g2"), change("g1"))).map { it.changeGroupId })
        assertEquals(reloaded, reloaded.withReceipts(listOf(change("g1"))))
    }

    @Test
    fun anUndoneReceiptIsMarked() {
        val state = sent.after(HermesSseEvent.Done(null)).withReceipts(listOf(change("g1"))).undone("g1")
        assertTrue(state.lines.last().receipts.single().undone)
    }

    /**
     * Defect 3 (issue #65, recu2.png): each turn asks the relay for its changes since « start − 2 min » (clock skew
     * margin), so the first turn of a new conversation also gets the last changes of the previous one.
     */
    @Test
    fun aNewConversationDoesNotShowTheReceiptsOfThePreviousOne() {
        val previous = sent.after(HermesSseEvent.Token("Noté"), HermesSseEvent.Done(null))
            .withReceipts(listOf(change("old2"), change("old1")))
        val firstTurn = previous.newConversation().send("Réparer le vélo")
            .after(HermesSseEvent.Token("Noté"), HermesSseEvent.Done(null))
            .withReceipts(listOf(change("new"), change("old2"), change("old1")))
        assertEquals(listOf("new"), firstTurn.lines.flatMap { line -> line.receipts.map { it.change.changeGroupId } })
    }

    /** The turn cancelled by « nouvelle conversation » still reads its changes; they belong to the old one. */
    @Test
    fun receiptsReadForThePreviousConversationNeverLandInTheNewOne() {
        val previous = sent.after(HermesSseEvent.Token("Noté"))
        val fresh = previous.newConversation()
        val late = fresh.withReceipts(listOf(change("cancelled")), conversation = previous.conversation)
        assertEquals(fresh.lines, late.lines)
        val firstTurn = late.send("Réparer le vélo").after(HermesSseEvent.Done(null))
            .withReceipts(listOf(change("new"), change("cancelled")), conversation = late.conversation)
        assertEquals(listOf("new"), firstTurn.lines.flatMap { line -> line.receipts.map { it.change.changeGroupId } })
    }

    /** Decision D4 (issue #65): tool progress rows show while the agent works, not once its turn is done. */
    @Test
    fun toolRowsShowOnlyWhileTheTurnRuns() {
        val working = sent.after(HermesSseEvent.ToolStarted("mcp_tdah_tdah_list_items", null, null))
        assertTrue(working.showsTools(working.lines.lastIndex))
        val done = working.after(HermesSseEvent.ToolCompleted(null, null, null, false), HermesSseEvent.Token("Noté"),
            HermesSseEvent.Done(null))
        assertFalse(done.showsTools(done.lines.lastIndex))
        val next = done.send("Et le plombier").on(HermesSseEvent.ToolStarted("mcp_tdah_tdah_list_items", null, null))
        assertFalse(next.showsTools(1))
        assertTrue(next.showsTools(next.lines.lastIndex))
    }

    /** Without its tool rows, a finished reply with no words has nothing to show in a bubble. */
    @Test
    fun aFinishedReplyMadeOfToolsOnlyHasNoBubble() {
        val toolsOnly = sent.after(HermesSseEvent.ToolStarted("mcp_tdah_tdah_list_items", null, null))
        assertTrue(toolsOnly.showsBubble(toolsOnly.lines.lastIndex))
        val done = toolsOnly.after(HermesSseEvent.ToolCompleted(null, null, null, false), HermesSseEvent.Done(null))
        assertFalse(done.showsBubble(done.lines.lastIndex))
        assertTrue(done.showsBubble(0))
    }

    @Test
    fun messagesTypedWhileTheAgentAnswersLeaveTogetherAfter() {
        val queued = sent.enqueue("Et le plombier").enqueue("lundi")
        assertEquals(null, queued.flushQueue())
        val (next, outgoing) = queued.after(HermesSseEvent.Done(null)).flushQueue()!!
        assertEquals("Et le plombier\n\nlundi", outgoing)
        assertTrue(next.streaming && next.queued.isEmpty())
    }

    @Test
    fun historyKeepsOnlyTheConversation() {
        val state = ChatState.fromHistory(listOf(
            ChatMessage(role = "user", content = "Appeler le garage"),
            ChatMessage(role = "tool", content = "{}"),
            ChatMessage(role = "assistant", content = "C'est noté."),
        ))
        assertEquals(listOf(Role.User, Role.Agent), state.lines.map { it.role })
    }

    @Test
    fun aPhotoDropInTheHistoryShowsAsAPhotoNeverItsRef() {
        val state = ChatState.fromHistory(listOf(ChatMessage(role = "user",
            content = "Courrier\n\n[Photo TDAH : file_ref=0123456789abcdef0123456789abcdef.jpg]\n\n[Attached files: photo.jpg]")))
        assertEquals("Photo déposée · Courrier", state.lines.single().text)
    }

    @Test
    fun historyDropsLineBreaksBeforeTheAgentsFirstWords() {
        val state = ChatState.fromHistory(listOf(ChatMessage(role = "assistant", content = "\n\nAjouté.")))
        assertEquals("Ajouté.", state.lines.single().text)
    }

    @Test
    fun aCaptureThatDidNotLeaveIsTakenBackOutOfTheConversation() {
        val before = ChatState(lines = listOf(Line(Role.User, "Bonjour"), Line(Role.Agent, "Salut")), queued = listOf("après"))
        val withdrawn = before.send("Appeler le garage").withdrawn("Appeler le garage")
        assertEquals(before.lines, withdrawn.lines)
        assertEquals(listOf("après"), withdrawn.queued)
        assertFalse(withdrawn.streaming)
        assertNull(withdrawn.error)
    }

    @Test
    fun aMessageThatCouldNotReachTheAgentGoesBackToTheField() {
        val before = ChatState(lines = listOf(Line(Role.User, "Bonjour"), Line(Role.Agent, "Salut")))
        val unsent = before.send("Fais-en la carte").notSent("Fais-en la carte")
        assertEquals(before.lines, unsent.lines)
        assertEquals("Fais-en la carte", unsent.unsent)
        assertEquals(ChatState.NOT_SENT, unsent.error)
        assertFalse(unsent.streaming)
        assertNull(unsent.unsentTaken().unsent)
    }

    @Test
    fun theUnsentMessageNeverOverwritesWhatIsAlreadyTyped() {
        assertEquals("Fais-en la carte", ChatState.refilled("", "Fais-en la carte"))
        assertEquals("Fais-en la carte\n\net aussi", ChatState.refilled("et aussi", "Fais-en la carte"))
    }

    @Test
    fun withdrawingLeavesOtherLinesAlone() {
        val answered = ChatState().send("un").on(HermesSseEvent.Token("Ajouté.")).on(HermesSseEvent.StreamEnd(null))
        assertEquals(answered.lines, answered.withdrawn("autre").lines)
    }

    @Test
    fun anApprovalIsAskedInTheMockUpsWordsWithValiderLast() {
        // #65 A6, mock-up « Agent »: « Demande de validation », then Refuser | Valider (the amber one on the right).
        assertEquals("Demande de validation", Pending.Approval.TITLE)
        assertEquals(listOf("Refuser" to false, "Valider" to true), Pending.Approval.choices)
    }
}
