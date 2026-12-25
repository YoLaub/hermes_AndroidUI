package store.johnworld.famille.cooking

import java.text.Normalizer

/**
 * Finds the duration a recipe step states in digits ("laissez cuire 8 minutes"), so "Gaston,
 * minuteur" can start it without the parent saying it again. The technical sheet has no per-step
 * durations, only the step text: this reads the text. Durations spelled out in words are left to
 * the parent to say.
 */
object StepDurations {
    // "1 h 30", "1h30", "2 heures": the minutes after the hours may carry no unit.
    private const val HOURS = """(\d+)\s*(?:h|heures?)(?![a-z])(?:\s*(\d{1,2})(?!\d)(?:\s*min(?:utes?)?(?![a-z]))?)?"""

    // "8 minutes", "45 s", "15 à 20 minutes", "10-12 min": a range keeps its first number.
    private const val SHORT = """(\d+)(?:\s*(?:a|ou|-|–|—)\s*\d+)?\s*(min(?:utes?)?|sec(?:ondes?)?)(?![a-z])"""

    private val DURATION = Regex("$HOURS|$SHORT")

    /** The duration in seconds, or null when the step states none or several (ambiguous). */
    fun detect(stepText: String): Int? {
        val folded = Normalizer.normalize(stepText.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        val matches = DURATION.findAll(folded).toList()
        val match = matches.singleOrNull() ?: return null
        val hours = match.groupValues[1].toIntOrNull()
        if (hours != null) {
            val minutes = match.groupValues[2].toIntOrNull() ?: 0
            return hours * 3600 + minutes * 60
        }
        val amount = match.groupValues[3].toInt()
        return if (match.groupValues[4].startsWith("min")) amount * 60 else amount
    }
}
