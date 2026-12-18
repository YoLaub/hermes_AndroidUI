package com.example.hermes.tdah.remind

import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** The quiet hours in the settings: whole hours, stepped round the clock, said « 21 h ». */
class ReminderHoursTest {
    @Test
    fun anHourIsSaidAsInFrench() {
        assertEquals("21 h", ReminderHours.label(21))
        assertEquals("9 h", ReminderHours.label(9))
        assertEquals("0 h", ReminderHours.label(0))
    }

    @Test
    fun steppingGoesRoundTheClock() {
        assertEquals(22, ReminderHours.step(21, +1))
        assertEquals(0, ReminderHours.step(23, +1))
        assertEquals(23, ReminderHours.step(0, -1))
    }

    @Test
    fun storedHoursBecomeQuietHoursWithTheDefaults() {
        assertEquals(QuietHours.Default, ReminderHours.quiet(null, null))
        assertEquals(QuietHours(LocalTime.of(22, 0), LocalTime.of(7, 0)), ReminderHours.quiet(22, 7))
        assertEquals(QuietHours.Default, ReminderHours.quiet(25, -1))
    }
}
