package com.example.hermes.tdah.now

import com.example.hermes.tdah.agent.ChatState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #56, decision 1 (2026-12-14): after Faire, Reporter or Abandonner succeed, the app asks the agent for a new
 * next action by itself, so the stored reason stays true. Never twice at once, never while the agent is off.
 */
class NextActionAskTest {
    private val idle = ChatState()

    @Test
    fun theRequestIsTheOneOfTheNotChosenCard() {
        assertEquals("Choisis ma prochaine action.", NextActionAsk.REQUEST)
    }

    @Test
    fun doneDelegatedPostponedAndAbandonedAskForANewNextAction() {
        // Delegating also takes the item off the person's plate, so its reason stops being true.
        for (state in listOf("done", "delegated", "postponed", "abandoned")) {
            assertTrue(state, NextActionAsk.afterGesture(state, agentOff = false, chat = idle))
        }
    }

    @Test
    fun otherGesturesDoNotAsk() {
        assertFalse(NextActionAsk.afterGesture("open", agentOff = false, chat = idle))
    }

    @Test
    fun theAgentOffAsksNothing() {
        assertFalse(NextActionAsk.afterGesture("done", agentOff = true, chat = idle))
    }

    @Test
    fun noSecondRequestWhileOneIsRunning() {
        val running = idle.send(NextActionAsk.REQUEST)
        assertFalse(NextActionAsk.afterGesture("done", agentOff = false, chat = running))
    }

    @Test
    fun noSecondRequestWhileOneIsQueued() {
        val queued = idle.send("Autre chose").enqueue(NextActionAsk.REQUEST)
        assertFalse(NextActionAsk.afterGesture("postponed", agentOff = false, chat = queued))
    }

    @Test
    fun anotherTurnRunningStillAsksTheRequestLeavesAfterIt() {
        assertTrue(NextActionAsk.afterGesture("abandoned", agentOff = false, chat = idle.send("Autre chose")))
    }

    @Test
    fun aFinishedRequestDoesNotBlockTheNextOne() {
        val finished = idle.send(NextActionAsk.REQUEST).copy(streaming = false)
        assertTrue(NextActionAsk.afterGesture("done", agentOff = false, chat = finished))
    }
}
