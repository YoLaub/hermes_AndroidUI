package store.johnworld.famille.cooking

/** A duration as the voice says it and as a timer shows it. */
object DurationText {
    /** "10 minutes", "1 heure 30", "1 minute 30": the smaller part is said without its unit. */
    fun spoken(totalSeconds: Int): String {
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return when {
            hours > 0 -> buildString {
                append(unit(hours, "heure"))
                if (minutes > 0) append(" $minutes")
                if (seconds > 0) append(" et ${unit(seconds, "seconde")}")
            }
            minutes > 0 -> unit(minutes, "minute") + if (seconds > 0) " $seconds" else ""
            else -> unit(seconds, "seconde")
        }
    }

    /** "10:00", "00:45", "1:30:00". */
    fun clock(totalSeconds: Int): String {
        val hours = totalSeconds / 3600
        val minutes = totalSeconds % 3600 / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
    }

    private fun unit(count: Int, name: String) = "$count $name" + if (count > 1) "s" else ""
}
