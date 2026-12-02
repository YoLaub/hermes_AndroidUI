package com.example.hermes.budget.agent

import com.example.hermes.core.model.ApprovalPayload
import com.example.hermes.core.model.ChatAttachment
import com.example.hermes.core.model.ChatMessage
import com.example.hermes.core.model.ClarifyPayload
import com.example.hermes.core.model.HermesSseEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the conversation with Mario turns into what the Agent tab shows. */
class ChatStateTest {

    private fun ChatState.after(vararg events: HermesSseEvent) = events.fold(this) { state, e -> state.on(e) }

    private val sent = ChatState().send("Ajoute 42,50 € de courses")

    @Test
    fun sendingAddsTheUserLineAndAnEmptyStreamingReply() {
        assertEquals(listOf(Role.User, Role.Mario), sent.lines.map { it.role })
        assertEquals("Ajoute 42,50 € de courses", sent.lines[0].text)
        assertTrue(sent.streaming && sent.lines[1].text.isEmpty())
    }

    @Test
    fun tokensAppendToTheReply() {
        val state = sent.after(HermesSseEvent.Token("C'est "), HermesSseEvent.Token("noté."))
        assertEquals("C'est noté.", state.lines.last().text)
    }

    @Test
    fun toolsShowWhileRunningThenTheirOutcome() {
        val running = sent.on(HermesSseEvent.ToolStarted("budget_add_transaction", "courses", null))
        assertEquals(listOf(ToolLine("budget_add_transaction", "courses", ToolLine.Status.Running)),
            running.lines.last().tools)
        val done = running.on(HermesSseEvent.ToolCompleted("budget_add_transaction", "{\"rows\":1}", 0.2, false))
        assertEquals(ToolLine.Status.Done, done.lines.last().tools.single().status)
        assertEquals("{\"rows\":1}", done.lines.last().tools.single().preview)
        val failed = running.on(HermesSseEvent.ToolCompleted("budget_add_transaction", "BUDGET_NOT_FOUND", 0.1, true))
        assertEquals(ToolLine.Status.Failed, failed.lines.last().tools.single().status)
    }

    @Test
    fun aCompletionWithoutNameClosesTheLastRunningTool() {
        val state = sent.after(
            HermesSseEvent.ToolStarted("a", null, null),
            HermesSseEvent.ToolStarted("b", null, null),
            HermesSseEvent.ToolCompleted(null, null, null, false),
        )
        assertEquals(listOf(ToolLine.Status.Running, ToolLine.Status.Done), state.lines.last().tools.map { it.status })
    }

    @Test
    fun aQuestionWithQuickRepliesWaitsForTheUser() {
        val state = sent.on(HermesSseEvent.ClarifyRequested(ClarifyPayload("Santé ou Beauté ?", listOf("Santé", "Beauté"))))
        assertEquals(Pending.Question("Santé ou Beauté ?", listOf("Santé", "Beauté")), state.pending)
        assertNull(state.answered().pending)
    }

    @Test
    fun anApprovalRequestWaitsForTheUser() {
        val state = sent.on(HermesSseEvent.ApprovalRequested(ApprovalPayload("ap1", "terminal", "ls", "list")))
        assertEquals(Pending.Approval("ap1", "list"), state.pending)
    }

    @Test
    fun theEndOfTheStreamStopsStreamingAndDropsAnEmptyReply() {
        val ended = sent.on(HermesSseEvent.StreamEnd("s1"))
        assertFalse(ended.streaming)
        assertEquals(listOf(Role.User), ended.lines.map { it.role })
    }

    @Test
    fun tokensAfterDoneAreIgnored() {
        // Seen on a device: after `done`, the WebUI streams the title generator's tokens on the same stream.
        val state = sent.after(
            HermesSseEvent.Token("OK"),
            HermesSseEvent.Done(null),
            HermesSseEvent.Token("French"),
            HermesSseEvent.Token(" OK-Only Response"),
            HermesSseEvent.ToolStarted("title", null, null),
            HermesSseEvent.StreamEnd("s1"),
        )
        assertEquals("OK", state.lines.last().text)
        assertTrue(state.lines.last().tools.isEmpty())
        assertFalse(state.streaming)
    }

    @Test
    fun errorsStopStreamingAndAreShown() {
        val state = sent.after(HermesSseEvent.Token("Je "), HermesSseEvent.Error("HTTP 502"))
        assertFalse(state.streaming)
        assertEquals("HTTP 502", state.error)
        assertEquals("Je ", state.lines.last().text)
        assertNull(state.send("encore").error)
    }

    @Test
    fun historyKeepsUserAndMarioTextOnly() {
        val state = ChatState.fromHistory(listOf(
            ChatMessage(role = "user", content = "Bonjour"),
            ChatMessage(role = "assistant", content = ""),
            ChatMessage(role = "tool", content = "{...}"),
            ChatMessage(role = "assistant", content = "Bonjour Yoann"),
            ChatMessage(role = "system", content = "x"),
        ))
        assertEquals(listOf(Role.User to "Bonjour", Role.Mario to "Bonjour Yoann"), state.lines.map { it.role to it.text })
        assertFalse(state.streaming)
    }

    private val ticket = ChatAttachment("ticket.jpg", "/att/s1/ticket.jpg", "image/jpeg", 3, true)
    private val statement = ChatAttachment("releve.csv", "/att/s1/releve.csv", "text/csv", 10, false)

    @Test
    fun attachmentsWaitInTheComposerThenGoWithTheMessage() {
        val drafted = ChatState().uploadStarted().attached(ticket).uploadStarted().attached(statement)
        assertEquals(listOf(ticket, statement), drafted.attachments)
        assertFalse(drafted.uploading)
        val removed = drafted.detached(statement.path)
        assertEquals(listOf(ticket), removed.attachments)
        val sent = removed.send("Mon ticket")
        assertEquals(listOf("ticket.jpg"), sent.lines[0].files)
        assertTrue(sent.attachments.isEmpty())
    }

    @Test
    fun aFailedUploadSaysWhyAndKeepsTheDraft() {
        val state = ChatState().attached(ticket).uploadStarted().uploadFailed("Fichier trop volumineux (max 20 Mo)")
        assertFalse(state.uploading)
        assertEquals("Fichier trop volumineux (max 20 Mo)", state.error)
        assertEquals(listOf(ticket), state.attachments)
    }

    @Test
    fun historyShowsTheFilesWithoutTheTechnicalSuffix() {
        val state = ChatState.fromHistory(listOf(
            ChatMessage(role = "user", content = "Importe\n\n[Attached files: /att/s1/releve.csv]",
                attachments = listOf(statement)),
            ChatMessage(role = "user", content = "I've uploaded 1 file(s): ticket.jpg", attachments = listOf(ticket)),
        ))
        assertEquals(listOf("Importe" to listOf("releve.csv"), "" to listOf("ticket.jpg")),
            state.lines.map { it.text to it.files })
    }

    // ── Queue: messages typed while Mario answers ────────────────────────────

    @Test
    fun aMessageTypedWhileMarioAnswersWaitsInTheQueueWithItsFiles() {
        val queued = sent.attached(ticket).enqueue("Et le pain aussi")
        assertEquals(listOf(Queued("Et le pain aussi", listOf(ticket))), queued.queued)
        assertTrue(queued.attachments.isEmpty())
        assertEquals(sent.lines, queued.lines)
    }

    @Test
    fun theQueueLeavesAsOneTurnOnceMarioIsDone() {
        val waiting = sent.enqueue("Et le pain").attached(statement).enqueue("Voici le relevé")
            .on(HermesSseEvent.Token("Noté.")).on(HermesSseEvent.Done(null))
        val (next, outgoing) = waiting.flushQueue()!!
        assertEquals(Outgoing("Et le pain\n\nVoici le relevé", listOf(statement)), outgoing)
        assertEquals(listOf("Et le pain", "Voici le relevé", ""), next.lines.takeLast(3).map { it.text })
        assertEquals(listOf(Role.User, Role.User, Role.Mario), next.lines.takeLast(3).map { it.role })
        assertEquals(listOf("releve.csv"), next.lines[next.lines.size - 2].files)
        assertTrue(next.streaming && next.queued.isEmpty())
    }

    @Test
    fun nothingLeavesWhileMarioStillAnswersOrWhenTheQueueIsEmpty() {
        assertNull(sent.enqueue("Et le pain").flushQueue())
        assertNull(sent.on(HermesSseEvent.Done(null)).flushQueue())
    }

    @Test
    fun aQueuedMessageCanBeRemoved() {
        val queued = sent.enqueue("a").enqueue("b").unqueue(0)
        assertEquals(listOf("b"), queued.queued.map { it.text })
    }
}
