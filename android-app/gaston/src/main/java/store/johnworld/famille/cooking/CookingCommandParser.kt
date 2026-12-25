package store.johnworld.famille.cooking

import java.text.Normalizer

/** What a parent can ask the cooking mode to do by voice. */
sealed interface CookingCommand {
    data object Next : CookingCommand
    data object Previous : CookingCommand
    data object Repeat : CookingCommand
    data object Slower : CookingCommand
    data object Faster : CookingCommand

    /** Stop reading the current step aloud. */
    data object Silence : CookingCommand
    data object Quit : CookingCommand
    data object CancelTimers : CookingCommand

    /** [seconds] is null when no duration was said: the step's own written duration is used. */
    data class StartTimer(val seconds: Int?) : CookingCommand

    // From the screen only.

    /** Pauses a timer, or lets it run again. */
    data class ToggleTimer(val id: Int) : CookingCommand
    data class DropTimer(val id: Int) : CookingCommand

    /** The next speed of the voice, then off. */
    data object ChangeVoice : CookingCommand

    /** Back to the first step. */
    data object Restart : CookingCommand
}

/**
 * One recognized sentence, read for the cooking mode.
 *
 * @property wakeWord "Gaston" was heard.
 * @property command the single command understood, null when there is none or when the sentence
 *   holds several (running the wrong one is worse than asking again when hands are busy).
 * @property otherWords something besides the wake word was said, understood or not.
 */
data class Utterance(val wakeWord: Boolean, val command: CookingCommand?, val otherWords: Boolean)

/**
 * Turns the text of a recognized French sentence into a [CookingCommand]. Pure text in, pure value
 * out: the recognizer is elsewhere. Whole words only, so "passeport" is not "passe".
 */
object CookingCommandParser {
    /** A timer longer than this is taken for a misheard number, not a request. */
    const val MAX_TIMER_SECONDS = 24 * 3600

    fun parse(transcript: String): Utterance {
        val all = tokenize(transcript)
        val wakeAt = all.indexOfFirst { it == "gaston" }
        val splitWake = all.zipWithNext().indexOfFirst { (a, b) -> a == "gas" && b == "ton" }
        val rest = when {
            wakeAt >= 0 -> all.filterIndexed { i, _ -> i != wakeAt }
            splitWake >= 0 -> all.filterIndexed { i, _ -> i != splitWake && i != splitWake + 1 }
            else -> all
        }
        val wake = wakeAt >= 0 || splitWake >= 0
        return Utterance(wake, commandIn(rest), otherWords = rest.isNotEmpty())
    }

    private fun commandIn(tokens: List<String>): CookingCommand? {
        val found = mutableListOf<CookingCommand?>()
        fun has(vararg words: String) = tokens.any { it in words }
        fun hasPair(a: String, b: String) = tokens.zipWithNext().any { it == a to b }

        if (has("suivant", "suivante", "passe", "continue", "prochaine", "avance", "suite")) found += CookingCommand.Next
        if (has("precedent", "precedente", "retour", "reviens", "recule")) found += CookingCommand.Previous
        if (has("repete", "repeter", "encore", "redis")) found += CookingCommand.Repeat
        if (has("lent", "lente", "ralentis", "doucement") || hasPair("moins", "vite")) found += CookingCommand.Slower
        if (has("accelere") || hasPair("plus", "vite")) found += CookingCommand.Faster
        if (has("silence", "chut") || hasPair("tais", "toi")) found += CookingCommand.Silence
        if (has("quitte", "quitter")) found += CookingCommand.Quit
        if (has("minuteur", "minuteurs", "minuterie", "chrono", "timer")) {
            found += if (has("annule", "annuler", "arrete", "arreter", "stop", "supprime", "coupe")) {
                CookingCommand.CancelTimers
            } else {
                timerFrom(tokens)
            }
        }
        // A null in the list is a timer whose duration is absurd: it makes the sentence unusable.
        return found.singleOrNull()
    }

    private fun timerFrom(tokens: List<String>): CookingCommand? {
        val seconds = spokenSeconds(tokens) ?: return CookingCommand.StartTimer(null)
        return if (seconds in 1..MAX_TIMER_SECONDS) CookingCommand.StartTimer(seconds) else null
    }

    /** Lowercase, no accents, no punctuation; "1h30" becomes "1 h 30". */
    internal fun tokenize(text: String): List<String> =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("(?<=\\d)(?=\\p{L})|(?<=\\p{L})(?=\\d)"), " ")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .split(' ')
            .filter { it.isNotEmpty() }

    private val UNITS = mapOf(
        "seconde" to 1, "secondes" to 1, "sec" to 1,
        "minute" to 60, "minutes" to 60, "min" to 60,
        "heure" to 3600, "heures" to 3600, "h" to 3600,
    )

    private val NUMBER_WORDS = mapOf(
        "zero" to 0, "un" to 1, "une" to 1, "deux" to 2, "trois" to 3, "quatre" to 4, "cinq" to 5,
        "six" to 6, "sept" to 7, "huit" to 8, "neuf" to 9, "dix" to 10, "onze" to 11, "douze" to 12,
        "treize" to 13, "quatorze" to 14, "quinze" to 15, "seize" to 16, "vingt" to 20, "vingts" to 20,
        "trente" to 30, "quarante" to 40, "cinquante" to 50, "soixante" to 60,
    )

    /** A run of number words or digits starting at [from]: its value and how many tokens it spans. */
    private fun numberAt(tokens: List<String>, from: Int): Pair<Int, Int>? {
        var i = from
        var total = 0
        var any = false
        while (i < tokens.size) {
            val t = tokens[i]
            val digits = t.toIntOrNull()
            when {
                digits != null && !any -> { total = digits; i++; any = true; break }
                t == "quatre" && tokens.getOrNull(i + 1) in setOf("vingt", "vingts") -> { total += 80; i += 2; any = true }
                t in NUMBER_WORDS -> { total += NUMBER_WORDS.getValue(t); i++; any = true }
                // "vingt et un", "soixante et onze"
                t == "et" && any && tokens.getOrNull(i + 1) in NUMBER_WORDS -> i++
                else -> break
            }
        }
        return if (any) total to (i - from) else null
    }

    /** The total of every duration spoken ("une heure et demie"), or null when none was. */
    private fun spokenSeconds(tokens: List<String>): Int? {
        var total = 0
        var found = false
        var i = 0
        while (i < tokens.size) {
            if (tokens[i] == "demi" && tokens.getOrNull(i + 1) == "heure") {
                total += 1800; found = true; i += 2; continue
            }
            val number = numberAt(tokens, i)
            if (number == null) { i++; continue }
            val (n, length) = number
            var next = i + length
            val word = tokens.getOrNull(next)
            when {
                word == "demi" && tokens.getOrNull(next + 1) == "heure" -> {
                    total += n * 1800; found = true; i = next + 2
                }
                (word == "quart" || word == "quarts") -> {
                    next++
                    if (tokens.getOrNull(next) == "d") next++
                    if (tokens.getOrNull(next) == "heure") {
                        total += n * 900; found = true; i = next + 1
                    } else {
                        i = next
                    }
                }
                word in UNITS -> {
                    val unit = UNITS.getValue(word!!)
                    total += n * unit; found = true; next++
                    if (unit == 3600) next = hoursTail(tokens, next).also { total += it.first }.second
                    i = next
                }
                else -> i = next
            }
        }
        return if (found) total else null
    }

    /**
     * What may follow "une heure": "et demie", "et quart", or minutes said with no unit ("trente").
     * Returns the extra seconds and the index to continue from.
     */
    private fun hoursTail(tokens: List<String>, from: Int): Pair<Int, Int> {
        val first = tokens.getOrNull(from)
        val second = tokens.getOrNull(from + 1)
        if (first == "et" && (second == "demie" || second == "demi")) return 1800 to from + 2
        if (first == "et" && second == "quart") return 900 to from + 2
        val bare = numberAt(tokens, from)
        if (bare != null && tokens.getOrNull(from + bare.second) !in UNITS) return bare.first * 60 to from + bare.second
        return 0 to from
    }
}
