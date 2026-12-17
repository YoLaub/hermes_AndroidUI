package com.example.hermes.tdah.remind

import com.example.hermes.tdah.data.TdahApi
import java.io.IOException
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The three actions of a reminder (spec §8.1). */
class ReminderActionsTest {
    private val today = LocalDate.of(2026, 12, 17)

    @Test
    fun faireMarksTheItemDone() {
        assertEquals(ReminderActions.StateChange("done", null), ReminderActions.change(ReminderAction.Done, today))
    }

    @Test
    fun reporterPostponesUntilTomorrowAsNowDoes() {
        assertEquals(ReminderActions.StateChange("postponed", "2026-12-18"),
            ReminderActions.change(ReminderAction.Postpone, today))
    }

    @Test
    fun pasAujourdhuiWritesNothingOnTheRelay() {
        assertNull(ReminderActions.change(ReminderAction.Pause, today))
    }

    @Test
    fun aSavedChangeOnlyDismissesTheReminder() {
        assertEquals(ReminderActions.After.Dismiss, ReminderActions.after(Result.success(Unit)))
    }

    @Test
    fun aChangeThatCouldNotBeSavedOpensTheAppInstead() {
        assertEquals(ReminderActions.After.OpenApp, ReminderActions.after(Result.failure<Unit>(IOException("offline"))))
        assertEquals(ReminderActions.After.OpenApp,
            ReminderActions.after(Result.failure<Unit>(TdahApi.Refused("TDAH_NOT_FOUND", "x"))))
    }

    @Test
    fun noNetworkOpensTheAppWithoutTrying() {
        assertEquals(ReminderActions.After.OpenApp, ReminderActions.before(online = false, hasToken = true))
        assertEquals(ReminderActions.After.OpenApp, ReminderActions.before(online = true, hasToken = false))
        assertNull(ReminderActions.before(online = true, hasToken = true))
    }
}
