package com.example.hermes.tdah.offline

import com.example.hermes.tdah.NowState
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.TdahApi
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §12.4: what a kept gesture's send means, and when Faire, Reporter and Abandonner are on. */
class GestureSendTest {
    @Test
    fun theRelaysAnswerDecidesWhatBecomesOfAKeptGesture() {
        assertEquals(GestureSend.Outcome.Sent, GestureSend.outcome(null))
        assertEquals(GestureSend.Outcome.Changed, GestureSend.outcome(TdahApi.Changed("INVALID_ARGUMENTS", "changed")))
        assertEquals(GestureSend.Outcome.Refused, GestureSend.outcome(TdahApi.Refused("TDAH_NOT_FOUND", "gone")))
        assertEquals(GestureSend.Outcome.Keep, GestureSend.outcome(IOException("HTTP 502")))
        assertEquals(GestureSend.Outcome.Keep, GestureSend.outcome(java.net.UnknownHostException()))
        assertEquals("fixed in Connexion, then sent", GestureSend.Outcome.Keep, GestureSend.outcome(TdahApi.TokenRejected()))
    }

    @Test
    fun onlyAnUnreachableRelayKeepsADirectGesture() {
        assertTrue(GestureSend.keepOnFailure("done", java.net.SocketTimeoutException()))
        assertFalse("a refusal is said, not kept", GestureSend.keepOnFailure("done", TdahApi.Refused("TDAH_NOT_FOUND", "x")))
        assertFalse(GestureSend.keepOnFailure("done", TdahApi.TokenRejected()))
        assertFalse("Déléguer stays off offline", GestureSend.keepOnFailure("delegated", java.net.SocketTimeoutException()))
        assertTrue(GestureSend.keepOnFailure("postponed", IOException("HTTP 503")))
        assertTrue(GestureSend.keepOnFailure("abandoned", IOException("HTTP 503")))
    }

    private val read = Item("i1", "task", "Mutuelle", updatedAt = "2026-12-17T08:00:00+00:00")

    @Test
    fun offlineTheGesturesThatCanBeKeptStayOn() {
        val offline = NowState(loading = false, offline = true)
        assertTrue(offline.canKeep(read, queued = false))
        assertFalse("already waiting", offline.canKeep(read, queued = true))
        assertFalse("not read with its update time", offline.canKeep(read.copy(updatedAt = null), queued = false))
        assertFalse("Déléguer still needs the relay", offline.canTriage)
    }

    @Test
    fun onlineTheyAreOnUnlessBusyOrWaiting() {
        val online = NowState(loading = false)
        assertTrue(online.canKeep(read.copy(updatedAt = null), queued = false))
        assertFalse(online.copy(busy = true).canKeep(read, queued = false))
        assertFalse(online.canKeep(read, queued = true))
    }

    @Test
    fun theWordsOfAKeptGesture() {
        assertEquals("Faire : gardé sur ce téléphone, part dès que le réseau revient.", GestureSend.waiting("done"))
        assertEquals("Reporter : gardé sur ce téléphone, part dès que le réseau revient.", GestureSend.waiting("postponed"))
        assertEquals("Abandonner : gardé sur ce téléphone, part dès que le réseau revient.", GestureSend.waiting("abandoned"))
        assertEquals("Pas fait : cette action a changé entre-temps.", GestureSend.CHANGED)
        assertEquals("Hors ligne, Faire, Reporter et Abandonner sont gardés sur ce téléphone. Le reste revient avec le réseau.",
            GestureSend.OFFLINE)
    }

    private fun gesture(state: String) =
        QueuedGesture("g1", "i1", "Mutuelle", state, null, null, "2026-12-17T08:00:00+00:00", "m", 1)

    @Test
    fun aChangedItemAlreadyInTheGesturesStateWasDoneByThisGestureWhoseReplyWasLost() {
        val done = listOf(Item("i1", "task", "Mutuelle", state = "done"))
        assertTrue(GestureSend.alreadyApplied(gesture("done"), done))
        assertFalse("another item", GestureSend.alreadyApplied(gesture("done"), listOf(Item("i2", "task", "x", state = "done"))))
        assertFalse("another state", GestureSend.alreadyApplied(gesture("abandoned"), done))
        assertFalse("not read", GestureSend.alreadyApplied(gesture("done"), emptyList()))
        assertTrue(GestureSend.alreadyApplied(gesture("postponed"), listOf(Item("i1", "task", "m", state = "postponed"))))
    }

    private val friday = java.time.LocalDate.of(2026, 12, 18)

    @Test
    fun aKeptPostponeChoiceIsDatedOnTheDayItIsSent() {
        val tomorrow = gesture("postponed").copy(postpone = "Tomorrow")
        assertEquals(GestureSend.Until.On("2026-12-19"), GestureSend.until(tomorrow, friday))
        assertEquals(GestureSend.Until.On("2026-12-21"), GestureSend.until(tomorrow.copy(postpone = "NextWeek"), friday))
        assertEquals(GestureSend.Until.On("2026-12-18"), GestureSend.until(tomorrow.copy(postpone = "Tonight"), friday))
    }

    @Test
    fun aFixedDayAlreadyPastWhenSentIsNotSent() {
        val fixed = gesture("postponed").copy(postponedUntil = "2026-12-17")
        assertEquals(GestureSend.Until.Passed, GestureSend.until(fixed, friday))
        assertEquals(GestureSend.Until.On("2026-12-18"), GestureSend.until(fixed.copy(postponedUntil = "2026-12-18"), friday))
        assertEquals("Pas reporté : le jour choisi est passé. Choisis-en un autre.", GestureSend.PASSED)
    }

    @Test
    fun aGestureWithoutADayHasNone() {
        assertEquals(GestureSend.Until.On(null), GestureSend.until(gesture("done"), friday))
    }
}
