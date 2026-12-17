package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Item
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Spec §12.4: Faire, Reporter and Abandonner made while the relay cannot be reached are kept on the phone with the
 * item as read, shown as waiting, and sent when it is back. One leaves at a time; it goes only once the relay answered.
 */
class GestureOutboxTest {
    @get:Rule val folder = TemporaryFolder()

    private var clock = 100L
    private var ids = 0
    private fun outbox(dir: File = folder.root) = GestureOutbox(GestureStore(dir), now = { clock++ }, newId = { "g${++ids}" })

    private fun item(id: String = "i1", updatedAt: String? = "2026-12-17T08:00:00+00:00") =
        Item(id, "task", "Mutuelle", updatedAt = updatedAt)

    @Test
    fun aKeptGestureCarriesTheItemAsRead() {
        val outbox = outbox()
        val kept = outbox.add(item(), "postponed", reason = "Pas le moment", postponedUntil = "2026-12-18",
            message = "Reportée : demain")
        assertEquals(QueuedGesture("g1", "i1", "Mutuelle", "postponed", "Pas le moment", "2026-12-18",
            "2026-12-17T08:00:00+00:00", "Reportée : demain", 100), kept)
        assertEquals(listOf(kept), outbox.waiting.value)
    }

    @Test
    fun anItemWithoutItsUpdateTimeIsNotKept() {
        assertNull("without it, a newer change could be overwritten", outbox().add(item(updatedAt = null), "done", null, null, "m"))
    }

    @Test
    fun oneGesturePerItem() {
        val outbox = outbox()
        outbox.add(item(), "done", null, null, "m")
        assertNull(outbox.add(item(), "abandoned", null, null, "m"))
        assertEquals(1, outbox.waiting.value.size)
    }

    @Test
    fun gesturesLeaveOldestFirstOneAtATimeAndStayShownUntilAnswered() {
        val outbox = outbox()
        val first = outbox.add(item("i1"), "done", null, null, "m")!!
        val second = outbox.add(item("i2"), "done", null, null, "m")!!
        assertEquals(first, outbox.claim())
        assertNull("one in flight", outbox.claim())
        assertEquals("still not done: still shown", listOf(first, second), outbox.waiting.value)
        outbox.answered(first.id)
        assertEquals(listOf(second), outbox.waiting.value)
        assertEquals(second, outbox.claim())
    }

    @Test
    fun aGestureThatDidNotReachTheRelayWaitsForTheNextTry() {
        val outbox = outbox()
        val kept = outbox.add(item(), "done", null, null, "m")!!
        outbox.claim()
        outbox.failed(kept.id)
        assertEquals(listOf(kept), outbox.waiting.value)
        assertEquals(kept, outbox.claim())
    }

    @Test
    fun aRestartKeepsWhatWasNotAnswered() {
        val outbox = outbox()
        val sent = outbox.add(item("i1"), "done", null, null, "m")!!
        val kept = outbox.add(item("i2"), "abandoned", "Plus utile", null, "m")!!
        outbox.claim()
        outbox.answered(sent.id)
        outbox.claim()
        assertEquals(listOf(kept), outbox().waiting.value)
    }

    @Test
    fun anUnreadableFileIsAnEmptyQueueNotACrash() {
        File(folder.root, "tdah_gestures.json").writeText("{not json")
        assertTrue(outbox().waiting.value.isEmpty())
    }

    @Test
    fun aPostponeKeepsThePersonsChoiceNotADay() {
        val kept = outbox().add(item(), "postponed", null, null, "Reportée : demain",
            postpone = com.example.hermes.tdah.now.Postpone.Tomorrow)!!
        assertEquals("Tomorrow", kept.postpone)
        assertNull(kept.postponedUntil)
        assertEquals(listOf(kept), outbox().waiting.value)
    }
}
