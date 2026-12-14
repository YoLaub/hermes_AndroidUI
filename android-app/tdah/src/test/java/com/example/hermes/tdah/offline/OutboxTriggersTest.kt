package com.example.hermes.tdah.offline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §9, issue #91: when the waiting captures leave. Triggers: app start, Réessayer, a new capture and the network
 * coming back all try a flush; the end of a turn the agent accepted sends the queued messages first, then a capture.
 */
class OutboxTriggersTest {
    @Test
    fun aCaptureLeavesOnlyWithAClientAndNoTurnRunning() {
        assertTrue(OutboxTriggers.canFlush(connected = true, streaming = false, startedUp = true))
        assertFalse("one turn at a time: it leaves after this one",
            OutboxTriggers.canFlush(connected = true, streaming = true, startedUp = true))
        assertFalse("not set up yet", OutboxTriggers.canFlush(connected = false, streaming = false, startedUp = true))
    }

    @Test
    fun aCaptureWaitsUntilTheStartUpReadsAreDone() {
        // PR #96 review: a drop sent before the launch set aside the earlier changes got its own change set aside
        // (toast « rien changé »), and the history loaded afterwards replaced its line. App start flushes it next.
        assertFalse(OutboxTriggers.canFlush(connected = true, streaming = false, startedUp = false))
    }

    @Test
    fun anAcceptedTurnSendsTheQueuedMessagesBeforeTheNextCapture() {
        assertEquals(AfterTurn.Queued, OutboxTriggers.afterTurn(accepted = true, failed = false, queued = true))
        assertEquals(AfterTurn.Capture, OutboxTriggers.afterTurn(accepted = true, failed = false, queued = false))
    }

    @Test
    fun anAcceptedTurnThatEndedInErrorKeepsTheQueueButStillSendsACapture() {
        assertEquals(AfterTurn.Capture, OutboxTriggers.afterTurn(accepted = true, failed = true, queued = true))
    }

    @Test
    fun aTurnTheAgentNeverTookSendsNothingMore() {
        assertEquals(AfterTurn.Nothing, OutboxTriggers.afterTurn(accepted = false, failed = true, queued = true))
        assertEquals(AfterTurn.Nothing, OutboxTriggers.afterTurn(accepted = false, failed = false, queued = false))
    }

    @Test
    fun theNetworkComingBackRetriesWhenSomethingWaitsOrWasDown() {
        assertTrue(OutboxTriggers.onNetworkBack(ready = true, waiting = 1, relayDown = false, agentDown = false))
        assertTrue(OutboxTriggers.onNetworkBack(ready = true, waiting = 0, relayDown = true, agentDown = false))
        assertTrue(OutboxTriggers.onNetworkBack(ready = true, waiting = 0, relayDown = false, agentDown = true))
    }

    @Test
    fun theNetworkComingBackDoesNothingWhenAllIsFineOrTheAppIsNotSetUp() {
        assertFalse("a flapping network costs no call once all is sent",
            OutboxTriggers.onNetworkBack(ready = true, waiting = 0, relayDown = false, agentDown = false))
        assertFalse(OutboxTriggers.onNetworkBack(ready = false, waiting = 2, relayDown = true, agentDown = true))
    }
}
