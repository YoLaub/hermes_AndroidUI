package com.example.hermes.tdah.capture

import android.speech.SpeechRecognizer

/** Where dictation stands in the capture sheet. */
sealed interface Dictation {
    data object Idle : Dictation
    /** [heard] is the recogniser's partial text, shown live; it reaches the field only at the end. */
    data class Listening(val heard: String = "") : Dictation
    data class Failed(val message: String) : Dictation
}

/**
 * The capture sheet's draft (spec §7 screen 2). Dictated words land in [text], the same field as typing, so the
 * person reads and corrects them before sending. Only text exists here: no audio is ever part of the draft.
 */
data class CaptureDraft(val text: String = "", val dictation: Dictation = Dictation.Idle) {
    fun edit(text: String) = copy(text = text)

    fun listen() = copy(dictation = Dictation.Listening())

    fun heard(partial: String) = if (dictation is Dictation.Listening) copy(dictation = Dictation.Listening(partial)) else this

    fun finished(result: String) = when {
        dictation !is Dictation.Listening -> this
        result.isBlank() -> copy(dictation = Dictation.Failed(DictationText.NothingHeard))
        else -> CaptureDraft(merge(text, result), Dictation.Idle)
    }

    /** Nothing is lost: what was already heard goes into the field before the error is said. */
    fun failed(code: Int): CaptureDraft {
        val heard = (dictation as? Dictation.Listening)?.heard.orEmpty()
        return CaptureDraft(merge(text, heard), Dictation.Failed(DictationText.error(code)))
    }

    fun refused() = copy(dictation = Dictation.Failed(DictationText.MicRefused))

    fun unavailable() = copy(dictation = Dictation.Failed(DictationText.Unavailable))

    fun cancel() = copy(dictation = Dictation.Idle)

    /**
     * The one note under the field (mock-up « Déposer », one per mode): while dictating, what happens to the voice;
     * otherwise, how a drop is sorted. [onDevice]: the recogniser runs on the phone.
     */
    fun note(onDevice: Boolean): String =
        if (dictation is Dictation.Listening) DictationText.promise(onDevice) else DictationText.Typing

    private fun merge(text: String, words: String): String = when {
        words.isBlank() -> text
        text.isBlank() -> words.trim()
        else -> text.trimEnd() + " " + words.trim()
    }
}

/** What the sheet says about dictation, in French. */
object DictationText {
    /** Mock-up « Déposer », Taper. */
    const val Typing = "Écris sans trier. L’agent décide s’il faut en faire quelque chose, et te le dit."
    const val NothingHeard = "Je n’ai rien entendu. Réessaie, ou écris."
    const val MicRefused = "Pour dicter, l’app a besoin du micro. Le son sert seulement à la transcription, " +
        "l’audio n’est pas gardé. Tu peux toujours écrire, ou autoriser le micro dans les réglages du téléphone."
    const val Unavailable = "Ce téléphone n’a pas de reconnaissance vocale. Tu peux écrire."

    fun error(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> NothingHeard
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> MicRefused
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
            "La dictée a besoin du réseau sur ce téléphone, et il ne répond pas. Tu peux écrire."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Le micro est déjà utilisé. Réessaie dans un instant."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "Le français n’est pas prêt pour la dictée sur ce téléphone. Tu peux écrire."
        else -> "La dictée n’a pas marché. Tu peux écrire."
    }

    /** Says only what is true: on-device recognition stays on the phone; the system service may use the network. */
    fun promise(onDevice: Boolean): String =
        if (onDevice) "La voix est transcrite sur ton téléphone. L’audio n’est pas gardé."
        else "La voix est transcrite par le service vocal du téléphone, qui peut passer par Internet. " +
            "L’app ne garde pas l’audio."
}
