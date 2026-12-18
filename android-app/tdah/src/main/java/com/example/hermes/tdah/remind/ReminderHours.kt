package com.example.hermes.tdah.remind

import java.time.LocalTime

/** The reminder settings as the settings screen edits them: the switch and the quiet hours in whole hours. */
data class ReminderChoice(val enabled: Boolean = true, val quietStart: Int = ReminderHours.DEFAULT_START,
                          val quietEnd: Int = ReminderHours.DEFAULT_END)

/** The quiet hours as the settings show and keep them: whole hours, 0 to 23. */
object ReminderHours {
    const val DEFAULT_START = 21
    const val DEFAULT_END = 9

    fun label(hour: Int): String = "$hour h"

    fun step(hour: Int, delta: Int): Int = Math.floorMod(hour + delta, 24)

    /** Absent or out of range: the default (21 h → 9 h). */
    fun quiet(start: Int?, end: Int?): QuietHours = QuietHours(
        LocalTime.of(start?.takeIf { it in 0..23 } ?: DEFAULT_START, 0),
        LocalTime.of(end?.takeIf { it in 0..23 } ?: DEFAULT_END, 0),
    )
}
