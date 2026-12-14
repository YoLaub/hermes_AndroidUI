package com.example.hermes.tdah.offline

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Spec §9: a capture made without the agent stays on the phone, shown as waiting, and is sent when the agent answers
 * again. It leaves the outbox only once the agent accepted the turn, and a capture is never sent twice at once.
 */
class CaptureOutboxTest {
    @get:Rule val folder = TemporaryFolder()

    private var clock = 100L
    private var ids = 0
    private fun outbox(dir: File = folder.root) = CaptureOutbox(OutboxStore(dir), now = { clock++ }, newId = { "c${++ids}" })

    @Test
    fun anAddedCaptureWaitsWithAnIdAndItsTime() {
        val outbox = outbox()
        val capture = outbox.add("Appeler le garage")
        assertEquals(PendingCapture("c1", "Appeler le garage", 100), capture)
        assertEquals(listOf(capture), outbox.waiting.value)
    }

    @Test
    fun capturesLeaveOldestFirstOneAtATime() {
        val outbox = outbox()
        val first = outbox.add("un")
        val second = outbox.add("deux")
        assertEquals(first, outbox.claim())
        assertNull("one in flight: no other is handed out", outbox.claim())
        outbox.accepted(first.id)
        assertEquals(second, outbox.claim())
    }

    @Test
    fun aCaptureInFlightIsNotShownAsWaitingAndComesBackIfTheSendFails() {
        val outbox = outbox()
        val capture = outbox.add("un")
        outbox.claim()
        assertEquals(emptyList<PendingCapture>(), outbox.waiting.value)
        outbox.failed(capture.id)
        assertEquals(listOf(capture), outbox.waiting.value)
        assertEquals("a failed send is tried again later", capture, outbox.claim())
    }

    @Test
    fun anAcceptedCaptureIsGoneForGoodEvenAfterARestart() {
        val outbox = outbox()
        val sent = outbox.add("un")
        val kept = outbox.add("deux")
        outbox.claim()
        outbox.accepted(sent.id)
        assertEquals(listOf(kept), outbox.waiting.value)
        assertEquals(listOf(kept), outbox().waiting.value)
    }

    @Test
    fun anAppKilledBeforeTheAgentAcceptedKeepsTheCapture() {
        val outbox = outbox()
        val capture = outbox.add("un")
        outbox.claim()
        // Killed here: nothing accepted it. A new process reads the same folder.
        val restarted = outbox()
        assertEquals(listOf(capture), restarted.waiting.value)
        assertEquals(capture, restarted.claim())
    }

    @Test
    fun aFailureOrAnAcceptanceForAnotherIdChangesNothing() {
        val outbox = outbox()
        val capture = outbox.add("un")
        outbox.claim()
        outbox.failed("other")
        outbox.accepted("other")
        assertNull(outbox.claim())
        assertEquals(emptyList<PendingCapture>(), outbox.waiting.value)
        outbox.accepted(capture.id)
        assertNull(outbox.claim())
    }

    @Test
    fun idsAreUniqueByDefault() {
        val outbox = CaptureOutbox(OutboxStore(folder.root))
        assertNotEquals(outbox.add("un").id, outbox.add("deux").id)
    }

    @Test
    fun anUnreadableFileIsAnEmptyOutboxNotACrash() {
        File(folder.root, "tdah_outbox.json").writeText("{not json")
        assertTrue(outbox().waiting.value.isEmpty())
    }

    @Test
    fun theStoreRoundTripsTheCapturesInOrder() {
        val captures = listOf(PendingCapture("a", "un", 1), PendingCapture("b", "deux\nlignes « é »", 2))
        OutboxStore(folder.root).save(captures)
        assertEquals(captures, OutboxStore(folder.root).load())
        assertEquals(emptyList<PendingCapture>(), OutboxStore(folder.newFolder()).load())
    }

    @Test
    fun aFailedWriteAfterAcceptanceNeverHandsTheSameCaptureOutAgain() {
        val dir = File(folder.root, "sub")
        val outbox = outbox(dir)
        val sent = outbox.add("un")
        outbox.claim()
        dir.deleteRecursively()
        dir.writeText("not a folder: the next write fails")
        val failure = runCatching { outbox.accepted(sent.id) }
        assertTrue(failure.isFailure)
        assertTrue(outbox.waiting.value.isEmpty())
        // Not stuck in flight either: once the disk works again, the next capture leaves.
        dir.delete()
        val next = outbox.add("deux")
        assertEquals(next, outbox.claim())
    }
}
