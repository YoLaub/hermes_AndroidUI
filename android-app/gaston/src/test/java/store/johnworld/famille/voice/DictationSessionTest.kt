package store.johnworld.famille.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationSessionTest {
    private val t0 = 1_000_000L

    private fun session(base: String = "") = DictationSession(base, startedAtMillis = t0)

    @Test
    fun `the text is what was there, what is already said, and what is being said`() {
        val s = session("Gratin de courgettes.")
        s.onResults("800 g de courgettes", t0)
        s.onPartial("40 minutes")

        assertEquals("Gratin de courgettes. 800 g de courgettes 40 minutes", s.text())
    }

    @Test
    fun `a newer partial replaces the previous one and a final one is kept`() {
        val s = session()
        s.onPartial("bon")
        s.onPartial("bonjour")
        assertEquals("bonjour", s.text())

        s.onResults("bonjour Gaston", t0)
        assertEquals("bonjour Gaston", s.text())
        s.onPartial("on mange")
        assertEquals("bonjour Gaston on mange", s.text())
    }

    @Test
    fun `listening restarts after each result so a pause does not end the dictation`() {
        assertEquals(DictationSession.Next.Restart, session().onResults("première phrase", t0 + 5_000))
    }

    @Test
    fun `silence restarts a couple of times then stops quietly`() {
        val s = session()
        assertEquals(DictationSession.Next.Restart, s.onError(DictationSession.ERROR_NO_MATCH, t0))
        assertEquals(DictationSession.Next.Restart, s.onError(DictationSession.ERROR_SPEECH_TIMEOUT, t0))
        assertEquals(DictationSession.Next.Stop(null), s.onError(DictationSession.ERROR_SPEECH_TIMEOUT, t0))
    }

    @Test
    fun `hearing words resets the silence count`() {
        val s = session()
        s.onError(DictationSession.ERROR_NO_MATCH, t0)
        s.onError(DictationSession.ERROR_NO_MATCH, t0)
        s.onResults("je reprends", t0)

        assertEquals(DictationSession.Next.Restart, s.onError(DictationSession.ERROR_NO_MATCH, t0))
    }

    @Test
    fun `a blank result is a silence, not speech`() {
        val s = session()
        s.onError(DictationSession.ERROR_NO_MATCH, t0)
        s.onError(DictationSession.ERROR_NO_MATCH, t0)

        // The third silence in a row, whether it arrives as an error or as an empty result.
        assertEquals(DictationSession.Next.Stop(null), s.onResults("   ", t0))
        assertEquals("", s.text())
    }

    @Test
    fun `a recognizer that keeps answering with empty results cannot keep the mic open`() {
        // Some recognizers return an empty result instead of a no-match error; it used to restart forever.
        val s = session()

        assertEquals(DictationSession.Next.Restart, s.onResults("", t0))
        assertEquals(DictationSession.Next.Restart, s.onResults(null, t0))
        assertEquals(DictationSession.Next.Stop(null), s.onResults(" ", t0))
    }

    @Test
    fun `a real problem stops the dictation and says why`() {
        val permission = session().onError(DictationSession.ERROR_INSUFFICIENT_PERMISSIONS, t0) as DictationSession.Next.Stop
        assertTrue(permission.message!!.contains("micro"))

        val network = session().onError(DictationSession.ERROR_NETWORK, t0) as DictationSession.Next.Stop
        assertTrue(network.message!!.contains("connexion"))

        assertTrue((session().onError(DictationSession.ERROR_AUDIO, t0) as DictationSession.Next.Stop).message != null)
        assertTrue((session().onError(999, t0) as DictationSession.Next.Stop).message != null)
    }

    @Test
    fun `a dictation left running ends by itself`() {
        val s = session()

        assertEquals(DictationSession.Next.Stop(null), s.onResults("encore", t0 + DictationSession.MAX_SESSION_MILLIS))
        assertEquals(DictationSession.Next.Stop(null), session().onError(DictationSession.ERROR_NO_MATCH, t0 + DictationSession.MAX_SESSION_MILLIS))
    }
}
