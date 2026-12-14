package com.example.hermes.tdah.offline

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Spec §9: how a capture from the outbox leaves with its turn. Once [send]'s `start` returned (the WebUI accepted the
 * turn and gave a stream id), the capture is marked sent even if the turn is cancelled at that moment (a new
 * conversation): otherwise it would stay in flight until a restart, then be sent again. If `start` fails or is
 * cancelled before returning, the capture waits for the next try; a WebUI that took the turn without the id coming
 * back then gets it a second time (at-least-once, issue #91 point 4).
 * [notSaved]: the write after acceptance failed; the capture is still never handed out again in this process.
 */
class CaptureTurn(
    private val outbox: CaptureOutbox,
    private val io: CoroutineContext = Dispatchers.IO,
    private val notSaved: (Throwable) -> Unit = {},
) {
    suspend fun <T> send(capture: PendingCapture, start: suspend () -> T): T {
        val accepted = try {
            start()
        } catch (e: Throwable) {
            outbox.failed(capture.id)
            throw e
        }
        withContext(NonCancellable + io) { runCatching { outbox.accepted(capture.id) }.onFailure(notSaved) }
        return accepted
    }
}
