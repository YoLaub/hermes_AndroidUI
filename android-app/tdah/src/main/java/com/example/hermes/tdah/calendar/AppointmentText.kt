package com.example.hermes.tdah.calendar

import java.time.Instant
import java.time.ZonedDateTime
import java.util.TimeZone

/** An appointment's moment as the person reads it (mock-up 12a), in the phone's zone; the year only when not this one. */
object AppointmentText {
    private val days = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")
    private val months = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre",
        "octobre", "novembre", "décembre")

    /** The card's line: « Jeudi 17 décembre, de 9 h à 10 h », or both days when it ends on another one. */
    fun slot(startMs: Long, endMs: Long, zone: TimeZone, nowMs: Long): String {
        val start = at(startMs, zone)
        val end = at(endMs, zone)
        val year = at(nowMs, zone).year
        if (start.toLocalDate() == end.toLocalDate()) {
            return "${day(start, year).replaceFirstChar { it.uppercase() }}, de ${hour(start)} à ${hour(end)}"
        }
        return "Du ${day(start, year)}, ${hour(start)} au ${day(end, year)}, ${hour(end)}"
    }

    /** The receipt's moment: « jeudi 17 décembre à 9 h ». */
    fun moment(startMs: Long, zone: TimeZone, nowMs: Long): String {
        val start = at(startMs, zone)
        return "${day(start, at(nowMs, zone).year)} à ${hour(start)}"
    }

    private fun at(ms: Long, zone: TimeZone): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(zone.toZoneId())

    private fun day(t: ZonedDateTime, thisYear: Int): String =
        "${days[t.dayOfWeek.value - 1]} ${t.dayOfMonth} ${months[t.monthValue - 1]}" +
            if (t.year != thisYear) " ${t.year}" else ""

    private fun hour(t: ZonedDateTime): String = if (t.minute == 0) "${t.hour} h" else "${t.hour} h %02d".format(t.minute)
}
