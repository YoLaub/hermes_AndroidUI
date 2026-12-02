package com.example.hermes.budget.agent

import com.example.hermes.budget.overview.ChangeGroup
import com.example.hermes.budget.overview.Impact
import com.example.hermes.budget.overview.PendingValidation
import com.example.hermes.core.model.HermesSseEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatReceiptsTest {
    private fun group(id: String, actor: String = "hermes", undone: Boolean = false) =
        ChangeGroup(id, actor, "2026-12-02T10:00:00+00:00", undone, mapOf("transactions" to mapOf("insert" to 1)), -100)

    private val turn = ChatState().send("Ajoute 1 €").on(HermesSseEvent.Token("Fait.")).on(HermesSseEvent.StreamEnd(null))

    @Test
    fun marioGroupsOfTheTurnAttachToHisReply() {
        val state = turn.withReceipts(listOf(group("g1"), group("g2", actor = "user")))
        assertEquals(listOf("g1"), state.lines.last().receipts.map { it.changeGroupId })
    }

    @Test
    fun aGroupAlreadyShownIsNotAddedTwice() {
        val state = turn.withReceipts(listOf(group("g1"))).send("encore").on(HermesSseEvent.Token("ok"))
            .on(HermesSseEvent.StreamEnd(null)).withReceipts(listOf(group("g1"), group("g3")))
        assertEquals(listOf("g1"), state.lines[1].receipts.map { it.changeGroupId })
        assertEquals(listOf("g3"), state.lines.last().receipts.map { it.changeGroupId })
    }

    @Test
    fun undoingMarksTheReceipt() {
        val state = turn.withReceipts(listOf(group("g1"))).undone("g1")
        assertTrue(state.lines.last().receipts.single().undone)
    }

    @Test
    fun validationsAreReplacedByTheRelayList() {
        val pending = PendingValidation("p1", "budget_reclassify", "hermes", Impact(12, "2026-11-01", "2026-11-30", -1200),
            "Reclassify 12 transactions?", "2026-12-02T10:00:00+00:00", "2026-12-02T10:30:00+00:00")
        val state = turn.withValidations(listOf(pending))
        assertEquals(listOf("p1"), state.validations.map { it.id })
        assertEquals(emptyList<PendingValidation>(), state.withValidations(emptyList()).validations)
    }

    @Test
    fun aConfirmationAddsItsReceiptAndDropsTheValidation() {
        val pending = PendingValidation("p1", "budget_reclassify", "hermes", Impact(12, null, null, 0), "", "", "")
        val state = turn.withValidations(listOf(pending)).confirmed("p1", group("g9"))
        assertEquals(emptyList<PendingValidation>(), state.validations)
        assertEquals("g9", state.lines.last().receipts.last().changeGroupId)
    }

    private fun validation(id: String, tool: String = "budget_delete_category") =
        PendingValidation(id, tool, "hermes", Impact(0), "", "2026-12-02T10:00:00+00:00", "2026-12-02T10:30:00+00:00")

    private val asked = ChatState().send("Supprime Test")
        .on(HermesSseEvent.ToolStarted("mcp_budget_budget_delete_category", null, null))
        // The stream gives no preview: a frozen write only shows as a failed tool.
        .on(HermesSseEvent.ToolCompleted("mcp_budget_budget_delete_category", null, 0.1, true))
        .on(HermesSseEvent.Token("À valider dans l'app.")).on(HermesSseEvent.StreamEnd(null))

    @Test
    fun aToolTheRelayFrozeShowsAsWaitingNotFailed() {
        val state = asked.withValidations(listOf(validation("p1")))
        assertEquals(ToolLine.Status.Waiting, state.lines.last().tools.single().status)
    }

    @Test
    fun otherFailedToolsStayFailed() {
        val state = asked.withValidations(listOf(validation("p1", tool = "budget_merge_categories")))
        assertEquals(ToolLine.Status.Failed, state.lines.last().tools.single().status)
    }

    @Test
    fun validatingMarksItDoneAndRejectingMarksItRefused() {
        val waiting = asked.withValidations(listOf(validation("p1")))
        assertEquals(ToolLine.Status.Done, waiting.confirmed("p1", group("g1")).lines.last().tools.single().status)
        assertEquals(ToolLine.Status.Refused, waiting.rejected("p1").lines.last().tools.single().status)
        assertEquals(emptyList<PendingValidation>(), waiting.rejected("p1").validations)
    }

    @Test
    fun theLatestToolIsLinkedToTheLatestValidation() {
        val older = validation("old").copy(createdAt = "2026-12-02T09:00:00+00:00")
        val newer = validation("new").copy(createdAt = "2026-12-02T10:00:00+00:00")
        val state = asked.withValidations(listOf(older, newer))
        assertEquals("new", state.lines.last().tools.single().pendingId)
    }
}
