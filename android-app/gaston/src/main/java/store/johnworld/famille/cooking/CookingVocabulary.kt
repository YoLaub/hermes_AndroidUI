package store.johnworld.famille.cooking

/**
 * Every sentence the speech engine is asked to recognize, each with the command it means.
 *
 * The engine is given whole phrases, not a bag of words. Measured with the real model on synthetic
 * French voices, a word list made the wake word come out as "quinze" or "quatre" (numbers are in the
 * list, and the engine must pick the closest word); phrases, where a number can only follow
 * "minuteur", kept "Gaston" as "Gaston". Anything outside the phrases comes out as "[unk]".
 *
 * Written the way the French model spells things. A test checks that [CookingCommandParser]
 * understands every phrase, so the microphone cannot hear a sentence the app cannot run.
 */
object CookingVocabulary {
    data class Phrase(val text: String, val command: CookingCommand)

    const val WAKE_WORD = "gaston"

    /** The phrases as said after "Gaston" (or alone, inside the listening window that follows a bare "Gaston"). */
    val phrases: List<Phrase> by lazy {
        buildList {
            fun add(command: CookingCommand, vararg texts: String) = texts.forEach { add(Phrase(it, command)) }

            add(CookingCommand.Next, "suivante", "suivant", "étape suivante", "prochaine étape", "passe", "passe à la suite", "continue")
            add(CookingCommand.Previous, "précédente", "précédent", "étape précédente", "retour", "reviens", "recule")
            add(CookingCommand.Repeat, "répète", "répéter", "encore", "redis")
            add(CookingCommand.Slower, "moins vite", "plus lent", "ralentis", "doucement")
            add(CookingCommand.Faster, "plus vite", "accélère")
            add(CookingCommand.Silence, "silence", "chut", "tais toi")
            add(CookingCommand.Quit, "quitte")
            add(CookingCommand.StartTimer(null), "minuteur", "un minuteur", "lance le minuteur")
            add(CookingCommand.CancelTimers, "annule le minuteur", "arrête le minuteur")

            for ((spoken, seconds) in durations()) {
                add(CookingCommand.StartTimer(seconds), "minuteur $spoken", "un minuteur de $spoken")
            }
        }
    }

    /** The grammar handed to the engine: the wake word alone, each phrase bare and after the wake word, and "[unk]". */
    fun grammarJson(): String {
        val all = listOf(WAKE_WORD) + phrases.flatMap { listOf(it.text, "$WAKE_WORD ${it.text}") } + "[unk]"
        return all.distinct().joinToString(prefix = "[", postfix = "]", separator = ",") { "\"$it\"" }
    }

    private fun durations(): List<Pair<String, Int>> = buildList {
        for (minutes in 1..60) {
            add("${frenchNumber(minutes, feminine = true)} ${if (minutes == 1) "minute" else "minutes"}" to minutes * 60)
        }
        for (seconds in listOf(10, 15, 20, 30, 45)) add("${frenchNumber(seconds)} secondes" to seconds)
        add("une heure" to 3600)
        add("deux heures" to 7200)
        add("trois heures" to 10800)
        add("une heure et demie" to 5400)
    }

    private val UNITS = listOf(
        "zéro", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix",
        "onze", "douze", "treize", "quatorze", "quinze", "seize",
    )
    private val TENS = mapOf(2 to "vingt", 3 to "trente", 4 to "quarante", 5 to "cinquante", 6 to "soixante")

    /** 1 to 60 in words, "dix sept" and "vingt et un" the way the model writes them; [feminine] gives "une". */
    internal fun frenchNumber(n: Int, feminine: Boolean = false): String {
        require(n in 1..60) { "only 1..60 is needed for timers" }
        val one = if (feminine) "une" else "un"
        return when {
            n == 1 -> one
            n <= 16 -> UNITS[n]
            n < 20 -> "dix ${UNITS[n - 10]}"
            else -> {
                val tens = TENS.getValue(n / 10)
                when (val unit = n % 10) {
                    0 -> tens
                    1 -> "$tens et $one"
                    else -> "$tens ${UNITS[unit]}"
                }
            }
        }
    }
}
