package store.johnworld.famille.voice

/**
 * The state of one dictation that keeps listening across pauses.
 *
 * The system recognizer ends at the first silence; this session says what to do each time it
 * does: keep what was heard, restart, or stop (and why). It owns no Android object, so the rules
 * are testable. The recognizer glue is [Dictation].
 */
class DictationSession(private val base: String, private val startedAtMillis: Long) {
    sealed interface Next {
        /** Listen again. */
        data object Restart : Next

        /** Stop; [message] explains a real problem and is null when the dictation simply ended. */
        data class Stop(val message: String?) : Next
    }

    private var committed = ""
    private var partial = ""
    private var silentRestarts = 0

    /** The field's content: what was there before, plus what was said, plus the words being said. */
    fun text(): String = appendDictation(appendDictation(base, committed), partial)

    fun onPartial(text: String?) {
        partial = text?.trim().orEmpty()
    }

    fun onResults(text: String?, nowMillis: Long): Next {
        partial = ""
        if (isExpired(nowMillis)) return Next.Stop(null)
        if (text.isNullOrBlank()) {
            // Some recognizers answer a silence with an empty result instead of a no-match error.
            return if (++silentRestarts >= MAX_SILENT_RESTARTS) Next.Stop(null) else Next.Restart
        }
        committed = appendDictation(committed, text)
        silentRestarts = 0
        return Next.Restart
    }

    fun onError(code: Int, nowMillis: Long): Next {
        partial = ""
        if (isExpired(nowMillis)) return Next.Stop(null)
        return when (code) {
            ERROR_NO_MATCH, ERROR_SPEECH_TIMEOUT ->
                if (++silentRestarts >= MAX_SILENT_RESTARTS) Next.Stop(null) else Next.Restart
            else -> Next.Stop(messageFor(code))
        }
    }

    private fun isExpired(nowMillis: Long) = nowMillis - startedAtMillis >= MAX_SESSION_MILLIS

    companion object {
        // android.speech.SpeechRecognizer.ERROR_* values, spelled out so the rules run in plain JVM tests.
        const val ERROR_NETWORK_TIMEOUT = 1
        const val ERROR_NETWORK = 2
        const val ERROR_AUDIO = 3
        const val ERROR_SERVER = 4
        const val ERROR_SPEECH_TIMEOUT = 6
        const val ERROR_NO_MATCH = 7
        const val ERROR_RECOGNIZER_BUSY = 8
        const val ERROR_INSUFFICIENT_PERMISSIONS = 9
        const val ERROR_TOO_MANY_REQUESTS = 10
        const val ERROR_SERVER_DISCONNECTED = 11
        const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        const val ERROR_LANGUAGE_UNAVAILABLE = 13

        /** Consecutive restarts with nothing heard before the dictation ends on its own. */
        const val MAX_SILENT_RESTARTS = 3

        /** A dictation left running ends by itself (the micro must not stay open indefinitely). */
        const val MAX_SESSION_MILLIS = 5 * 60 * 1000L

        fun messageFor(code: Int): String = when (code) {
            ERROR_INSUFFICIENT_PERMISSIONS -> "Le micro n’est pas autorisé. Autorisez-le dans les réglages de l’app."
            ERROR_NETWORK_TIMEOUT, ERROR_NETWORK, ERROR_SERVER, ERROR_TOO_MANY_REQUESTS, ERROR_SERVER_DISCONNECTED ->
                "La dictée a besoin de la connexion. Vérifiez-la puis réessayez."
            ERROR_AUDIO -> "Le micro n’est pas utilisable pour le moment."
            ERROR_RECOGNIZER_BUSY -> "Le service de dictée est occupé. Réessayez dans un instant."
            ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> "La dictée en français n’est pas disponible sur cet appareil."
            else -> "La dictée s’est arrêtée. Le texte déjà dicté est conservé."
        }
    }
}

/** A dictation is added after what is already written: a pause in the middle of a sentence loses nothing. */
private fun appendDictation(existing: String, heard: String?): String {
    val added = heard?.trim().orEmpty()
    return when {
        added.isEmpty() -> existing
        existing.isBlank() -> added
        existing.endsWith("\n") -> existing + added
        else -> existing.trimEnd() + " " + added
    }
}
