package com.example.hermes.tdah.offline

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Spec §9, issue #91: a capture leaves the outbox once the WebUI accepted its turn (a stream id came back), even if
 * the turn is cancelled right after (a new conversation); a turn that never reached acceptance keeps it waiting.
 */
class CaptureTurnTest {
    @get:Rule val folder = TemporaryFolder()

    private var ids = 0
    private fun outbox() = CaptureOutbox(OutboxStore(folder.root), newId = { "c${++ids}" })

    @Test
    fun anAcceptedTurnMarksTheCaptureSent() = runTest {
        val outbox = outbox()
        val capture = outbox.add("un")
        outbox.claim()
        val stream = CaptureTurn(outbox, io = StandardTestDispatcher(testScheduler)).send(capture) { "stream-1" }
        assertEquals("stream-1", stream)
        assertTrue(outbox.waiting.value.isEmpty())
        assertNull("sent, never handed out again", outbox.claim())
    }

    @Test
    fun aCancelRightAfterTheWebUiAcceptedStillMarksTheCaptureSent() = runTest {
        val outbox = outbox()
        val capture = outbox.add("un")
        outbox.claim()
        val turn = async {
            CaptureTurn(outbox, io = StandardTestDispatcher(testScheduler)).send(capture) {
                // The stream id is back, and a new conversation cancels the turn at that very moment.
                currentCoroutineContext().job.cancel()
                "stream-1"
            }
        }
        runCatching { turn.await() }
        assertTrue(turn.isCancelled)
        assertTrue(outbox.waiting.value.isEmpty())
        assertNull("not stuck in flight, not sent again", outbox.claim())
        assertTrue("gone after a restart too", outbox().waiting.value.isEmpty())
    }

    @Test
    fun aCancelBeforeTheWebUiAcceptedKeepsTheCaptureWaiting() = runTest {
        val outbox = outbox()
        val capture = outbox.add("un")
        outbox.claim()
        val never = CompletableDeferred<String>()
        val turn = async(start = CoroutineStart.UNDISPATCHED) {
            CaptureTurn(outbox, io = StandardTestDispatcher(testScheduler)).send(capture) { never.await() }
        }
        turn.cancel()
        runCatching { turn.await() }
        assertEquals(listOf(capture), outbox.waiting.value)
        assertEquals("tried again on the next trigger", capture, outbox.claim())
    }

    @Test
    fun aFailedStartKeepsTheCaptureWaitingAndReportsTheError() = runTest {
        val outbox = outbox()
        val capture = outbox.add("un")
        outbox.claim()
        val failure = runCatching {
            CaptureTurn(outbox, io = StandardTestDispatcher(testScheduler)).send(capture) { throw IOException("down") }
        }
        assertTrue(failure.exceptionOrNull() is IOException)
        assertEquals(capture, outbox.claim())
    }

    @Test
    fun aFailedWriteAfterAcceptanceIsReportedNotThrown() = runTest {
        val dir = java.io.File(folder.root, "sub")
        val outbox = CaptureOutbox(OutboxStore(dir), newId = { "c${++ids}" })
        val capture = outbox.add("un")
        outbox.claim()
        dir.deleteRecursively()
        dir.writeText("not a folder: the next write fails")
        var reported: Throwable? = null
        val stream = CaptureTurn(outbox, io = StandardTestDispatcher(testScheduler), notSaved = { reported = it })
            .send(capture) { "stream-1" }
        assertEquals("stream-1", stream)
        assertTrue(reported != null)
        assertNull(outbox.claim())
    }
}
