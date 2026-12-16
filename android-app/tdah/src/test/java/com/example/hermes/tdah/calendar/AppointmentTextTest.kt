package com.example.hermes.tdah.calendar

import java.time.ZonedDateTime
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

/** Mock-up 12a: an appointment's moment in natural French, in the phone's zone, never an ISO string. */
class AppointmentTextTest {
    private val paris = TimeZone.getTimeZone("Europe/Paris")
    private val now = ms("2026-12-16T10:00", paris)

    private fun ms(local: String, zone: TimeZone): Long =
        ZonedDateTime.of(java.time.LocalDateTime.parse(local), zone.toZoneId()).toInstant().toEpochMilli()

    @Test
    fun theCardSaysTheDayAndTheHoursAsTheMockUp() {
        assertEquals("Jeudi 17 décembre, de 9 h à 10 h",
            AppointmentText.slot(ms("2026-12-17T09:00", paris), ms("2026-12-17T10:00", paris), paris, now))
    }

    @Test
    fun minutesAreSaidOnlyWhenThereAreSome() {
        assertEquals("Vendredi 18 décembre, de 14 h 30 à 15 h 05",
            AppointmentText.slot(ms("2026-12-18T14:30", paris), ms("2026-12-18T15:05", paris), paris, now))
    }

    @Test
    fun anAppointmentOverMidnightNamesBothDays() {
        assertEquals("Du jeudi 17 décembre, 22 h au vendredi 18 décembre, 1 h",
            AppointmentText.slot(ms("2026-12-17T22:00", paris), ms("2026-12-18T01:00", paris), paris, now))
    }

    @Test
    fun anotherYearIsNamed() {
        assertEquals("Jeudi 7 janvier 2027, de 9 h à 10 h",
            AppointmentText.slot(ms("2027-01-07T09:00", paris), ms("2027-01-07T10:00", paris), paris, now))
    }

    @Test
    fun theReceiptSaysWhenItStarts() {
        assertEquals("jeudi 17 décembre à 9 h", AppointmentText.moment(ms("2026-12-17T09:00", paris), paris, now))
        assertEquals("jeudi 7 janvier 2027 à 0 h 15", AppointmentText.moment(ms("2027-01-07T00:15", paris), paris, now))
    }

    @Test
    fun theMomentIsReadInThePhonesZone() {
        val instant = ms("2026-12-17T08:00", TimeZone.getTimeZone("UTC"))
        val newYork = TimeZone.getTimeZone("America/New_York")
        assertEquals("jeudi 17 décembre à 9 h", AppointmentText.moment(instant, paris, now))
        assertEquals("jeudi 17 décembre à 3 h", AppointmentText.moment(instant, newYork, now))
    }
}
