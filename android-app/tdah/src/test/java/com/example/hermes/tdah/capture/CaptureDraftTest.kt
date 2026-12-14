package com.example.hermes.tdah.capture

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Test

/** The capture sheet's draft: what was typed, what is being heard, and what to say when dictation fails. */
class CaptureDraftTest {
    private val empty = CaptureDraft()

    @Test
    fun listeningShowsWhatIsHeardWithoutTouchingTheText() {
        val draft = CaptureDraft("Acheter du pain").listen().heard("appeler le")
        assertEquals(Dictation.Listening("appeler le"), draft.dictation)
        assertEquals("Acheter du pain", draft.text)
    }

    @Test
    fun theRecognisedTextGoesIntoTheFieldToBeReadBeforeSending() {
        assertEquals("appeler le garage", empty.listen().finished("appeler le garage").text)
        val draft = CaptureDraft("Acheter du pain").listen().heard("appeler").finished("appeler le garage")
        assertEquals("Acheter du pain appeler le garage", draft.text)
        assertEquals(Dictation.Idle, draft.dictation)
    }

    @Test
    fun aPartialResultAfterTheEndIsIgnored() {
        val draft = empty.listen().finished("le garage").heard("le gar")
        assertEquals(Dictation.Idle, draft.dictation)
        assertEquals("le garage", draft.text)
    }

    @Test
    fun hearingNothingSaysSoAndKeepsTheText() {
        val draft = CaptureDraft("Acheter du pain").listen().finished("  ")
        assertEquals("Acheter du pain", draft.text)
        assertEquals(Dictation.Failed(DictationText.NothingHeard), draft.dictation)
    }

    @Test
    fun anErrorKeepsWhatWasAlreadyHeard() {
        val draft = empty.listen().heard("appeler le garage").failed(SpeechRecognizer.ERROR_NETWORK)
        assertEquals("appeler le garage", draft.text)
        assertEquals(Dictation.Failed(DictationText.error(SpeechRecognizer.ERROR_NETWORK)), draft.dictation)
    }

    @Test
    fun refusedMicrophoneOrNoRecogniserIsSaidPlainly() {
        assertEquals(Dictation.Failed(DictationText.MicRefused), empty.listen().refused().dictation)
        assertEquals(Dictation.Failed(DictationText.Unavailable), empty.unavailable().dictation)
    }

    @Test
    fun cancellingStopsListeningAndKeepsTheText() {
        val draft = CaptureDraft("note").listen().heard("bla").cancel()
        assertEquals(Dictation.Idle, draft.dictation)
        assertEquals("note", draft.text)
    }

    @Test
    fun eachErrorIsSaidInFrench() {
        val nothing = listOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        nothing.forEach { assertEquals(DictationText.NothingHeard, DictationText.error(it)) }
        assertEquals(DictationText.MicRefused, DictationText.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        val network = listOf(SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER, SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
        network.forEach { assertEquals("La dictée a besoin du réseau sur ce téléphone, et il ne répond pas. Tu peux écrire.",
            DictationText.error(it)) }
        assertEquals("Le micro est déjà utilisé. Réessaie dans un instant.",
            DictationText.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
        val language = listOf(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
        language.forEach { assertEquals("Le français n’est pas prêt pour la dictée sur ce téléphone. Tu peux écrire.",
            DictationText.error(it)) }
        assertEquals("La dictée n’a pas marché. Tu peux écrire.", DictationText.error(SpeechRecognizer.ERROR_CLIENT))
    }

    @Test
    fun thePromiseMatchesWhereTheVoiceIsTranscribed() {
        assertEquals("La voix est transcrite sur ton téléphone. L’audio n’est pas gardé.",
            DictationText.promise(onDevice = true))
        assertEquals("La voix est transcrite par le service vocal du téléphone, qui peut passer par Internet. " +
            "L’app ne garde pas l’audio.", DictationText.promise(onDevice = false))
    }

    @Test
    fun theSheetShowsOneNoteForTheWayThePersonIsDropping() {
        // #65 C4, mock-up « Déposer »: typing says how drops are sorted; dictating says what happens to the voice.
        val typing = "Écris sans trier. L’agent décide s’il faut en faire quelque chose, et te le dit."
        assertEquals(typing, empty.note(onDevice = true))
        assertEquals(typing, CaptureDraft("appeler le garage").listen().finished("demain").note(onDevice = true))
        assertEquals(typing, empty.refused().note(onDevice = true))
        assertEquals(DictationText.promise(onDevice = true), empty.listen().note(onDevice = true))
        assertEquals(DictationText.promise(onDevice = false), empty.listen().heard("appeler").note(onDevice = false))
    }
}
