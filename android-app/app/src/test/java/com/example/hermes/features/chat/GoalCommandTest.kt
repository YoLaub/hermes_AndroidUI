package com.example.hermes.features.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoalCommandTest {
    @Test
    fun `a goal command gives its arguments`() {
        assertEquals("list the fast food places", goalCommandArgs("/goal list the fast food places"))
        assertEquals("status", goalCommandArgs("  /GOAL   status "))
        assertEquals("", goalCommandArgs("/goal"))
    }

    @Test
    fun `a line break after the goal keeps the contract fields`() {
        assertEquals("list them\nverify: every town done", goalCommandArgs("/goal list them\nverify: every town done"))
        assertEquals("verify: x", goalCommandArgs("/goal\nverify: x"))
    }

    @Test
    fun `other text is not a goal command`() {
        assertNull(goalCommandArgs("/goals"))
        assertNull(goalCommandArgs("/goalkeeper"))
        assertNull(goalCommandArgs("set a /goal please"))
        assertNull(goalCommandArgs("/ goal list"))
        assertNull(goalCommandArgs("/restart"))
    }

    @Test
    fun `a refused goal shows the server's message`() {
        assertEquals(
            "Agent is running. Stop it first.",
            goalFailureText("HTTP 409: {\"ok\": false, \"error\": \"agent_running\", \"message\": \"Agent is running. Stop it first.\"}")
        )
    }

    @Test
    fun `a refusal without a readable message is shown as it came`() {
        assertEquals("HTTP 502: Bad gateway", goalFailureText("HTTP 502: Bad gateway"))
        assertEquals("Échec de la commande /goal", goalFailureText(null))
    }

    @Test
    fun `a goal continuation is queued after the user's own messages`() {
        val queue = listOf(QueuedMessage("mine", emptyList()))
        assertEquals(listOf("mine", "keep going"), queue.withGoalContinuation("keep going").map { it.text })
        assertEquals(queue, queue.withGoalContinuation("  "))
    }
}
