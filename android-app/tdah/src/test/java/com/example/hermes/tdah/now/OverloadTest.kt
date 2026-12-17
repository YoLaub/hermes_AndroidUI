package com.example.hermes.tdah.now

import com.example.hermes.tdah.data.Capture
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Spec §12.4, overload card (screen 9): « Reporter » hides it until tomorrow, « Refuser » until a new capture arrives
 * to triage. Kept on the phone only, no item changes.
 */
class OverloadTest {
    private val thursday = LocalDate.of(2026, 12, 17)

    private fun capture(id: String, at: String, status: String = "new") = Capture(id, status, at)

    @Test
    fun postponedItIsHeldForTheRestOfTheDayOnly() {
        val hold = Overload.postpone(thursday)
        assertEquals(Overload.Held.Postponed, Overload.held(hold, thursday, newestCapture = null))
        assertNull(Overload.held(hold, thursday.plusDays(1), newestCapture = null))
    }

    @Test
    fun refusedItIsHeldUntilANewerCaptureWaits() {
        val hold = Overload.refuse(newestCapture = "2026-12-17T08:00:00+00:00")
        assertEquals(Overload.Held.Refused, Overload.held(hold, thursday, "2026-12-17T08:00:00+00:00"))
        assertEquals("days pass, it stays refused", Overload.Held.Refused,
            Overload.held(hold, thursday.plusDays(3), "2026-12-17T08:00:00+00:00"))
        assertNull(Overload.held(hold, thursday, "2026-12-17T09:30:00+00:00"))
    }

    @Test
    fun refusedWhenTheCapturesWereReadAndNoneWaitedAnyCaptureBringsItBack() {
        val hold = Overload.refuse(newestCapture = null)
        assertEquals(Overload.Held.Refused, Overload.held(hold, thursday, null))
        assertNull(Overload.held(hold, thursday, "2026-12-17T09:30:00+00:00"))
    }

    @Test
    fun refusedWithoutReadingTheCapturesItStaysHeldWhateverWaits() {
        val hold = Overload.refuseUnread()
        assertEquals(Overload.Held.Refused, Overload.held(hold, thursday, null))
        assertEquals("captures already there do not bring it back", Overload.Held.Refused,
            Overload.held(hold, thursday, "2026-12-17T09:30:00+00:00"))
    }

    @Test
    fun theFirstReadAfterAnUnreadRefusalSetsTheMarkWithoutBringingItBack() {
        val settled = Overload.settle(Overload.refuseUnread(), newestCapture = "2026-12-17T09:30:00+00:00")
        assertEquals(Overload.refuse("2026-12-17T09:30:00+00:00"), settled)
        assertEquals(Overload.Held.Refused, Overload.held(settled, thursday, "2026-12-17T09:30:00+00:00"))
        assertNull("only a newer capture brings it back", Overload.held(settled, thursday, "2026-12-17T10:00:00+00:00"))
    }

    @Test
    fun theFirstReadWithNothingWaitingMarksNoneWaited() {
        assertEquals(Overload.refuse(null), Overload.settle(Overload.refuseUnread(), newestCapture = null))
    }

    @Test
    fun aKnownRefusalOrAPostponeIsLeftAsItIs() {
        val known = Overload.refuse("2026-12-17T08:00:00+00:00")
        assertEquals(known, Overload.settle(known, "2026-12-17T10:00:00+00:00"))
        assertEquals(Overload.postpone(thursday), Overload.settle(Overload.postpone(thursday), "x"))
    }

    @Test
    fun anUnreadRefusalIsKeptAsText() {
        assertEquals(Overload.refuseUnread(), Overload.decode(Overload.encode(Overload.refuseUnread())))
    }

    @Test
    fun noHoldHidesNothing() {
        assertNull(Overload.held(null, thursday, null))
    }

    @Test
    fun theNewestCaptureIsTheLatestStillToTriage() {
        val captures = listOf(capture("a", "2026-12-17T08:00:00+00:00"), capture("b", "2026-12-17T10:00:00+00:00", "processed"),
            capture("c", "2026-12-17T09:00:00+00:00"))
        assertEquals("2026-12-17T09:00:00+00:00", Overload.newest(captures))
        assertNull(Overload.newest(emptyList()))
    }

    @Test
    fun aHoldIsKeptAsTextAndAnUnreadableOneIsNone() {
        val hold = Overload.refuse("2026-12-17T08:00:00+00:00")
        assertEquals(hold, Overload.decode(Overload.encode(hold)))
        assertEquals(Overload.postpone(thursday), Overload.decode(Overload.encode(Overload.postpone(thursday))))
        assertNull(Overload.decode("not json"))
        assertNull(Overload.decode(null))
    }

    @Test
    fun theWordsOfEachHold() {
        assertEquals("Tri reporté à demain.", Overload.toast(Overload.Held.Postponed))
        assertEquals("Tri refusé : tout reste en place.", Overload.toast(Overload.Held.Refused))
        assertEquals("Tri reporté à demain. Rien n’a bougé.", Overload.line(Overload.Held.Postponed))
        assertEquals("Tri refusé. Il revient quand tu déposes quelque chose de nouveau.", Overload.line(Overload.Held.Refused))
    }
}
