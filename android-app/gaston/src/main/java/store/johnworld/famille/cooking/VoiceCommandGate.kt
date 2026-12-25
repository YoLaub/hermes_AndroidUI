package store.johnworld.famille.cooking

sealed interface GateResult {
    /** Not for Gaston: the kitchen talking. Nothing happens. */
    data object Ignored : GateResult

    /** "Gaston" was said alone: the next sentence is a command. */
    data object Listening : GateResult

    /** Gaston was addressed but no single command was understood. */
    data object NotUnderstood : GateResult

    data class Run(val command: CookingCommand) : GateResult
}

/**
 * Decides which recognized sentences are meant for Gaston. A kitchen is full of talk, so nothing
 * runs without the wake word: either in the same sentence ("Gaston, suivante") or just before it
 * ("Gaston." ... "suivante"), within [armedForMillis]. The window closes after one command.
 */
class VoiceCommandGate(private val armedForMillis: Long = 8_000L) {
    private var armedUntil = Long.MIN_VALUE

    /** True while a bare "Gaston" is waiting for its command. */
    fun isArmed(nowMillis: Long): Boolean = nowMillis <= armedUntil

    /**
     * @param wakeHeard the engine heard "Gaston" by itself, whatever the text says: a detector
     *   dedicated to that one word is much more reliable than reading it out of a full transcript.
     */
    fun accept(transcript: String, nowMillis: Long, wakeHeard: Boolean = false): GateResult {
        val utterance = CookingCommandParser.parse(transcript)
        val armed = nowMillis <= armedUntil
        val command = utterance.command
        val wake = utterance.wakeWord || wakeHeard

        if (!wake && !armed) return GateResult.Ignored

        if (command != null) {
            armedUntil = Long.MIN_VALUE
            return GateResult.Run(command)
        }
        if (wake) {
            armedUntil = nowMillis + armedForMillis
            return if (utterance.otherWords) GateResult.NotUnderstood else GateResult.Listening
        }
        // Armed, but this sentence is ordinary talk: keep waiting until the window runs out.
        return GateResult.Ignored
    }
}
