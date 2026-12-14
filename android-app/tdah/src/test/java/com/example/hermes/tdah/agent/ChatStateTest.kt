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
    fun anUndoneReceiptIsMarked() {
        val state = sent.after(HermesSseEvent.Done(null)).withReceipts(listOf(change("g1"))).undone("g1")
        assertTrue(state.lines.last().receipts.single().undone)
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
    fun withdrawingLeavesOtherLinesAlone() {
        val answered = ChatState().send("un").on(HermesSseEvent.Token("Ajouté.")).on(HermesSseEvent.StreamEnd(null))
        assertEquals(answered.lines, answered.withdrawn("autre").lines)
    }
}
