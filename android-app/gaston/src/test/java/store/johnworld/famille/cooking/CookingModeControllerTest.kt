package store.johnworld.famille.cooking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CookingModeControllerTest {
    private class FakeSpeaker : SpeechOutput {
        val spoken = mutableListOf<Pair<String, Float>>()
        var stops = 0
        override fun speak(text: String, rate: Float) { spoken += text to rate }
        override fun stop() { stops++ }
    }

    private class FakeAlarms : TimerAlarms {
        val scheduled = mutableListOf<CookingTimer>()
        val cancelled = mutableListOf<Int>()
        override fun schedule(timer: CookingTimer, recipeTitle: String) { scheduled += timer }
        var rings = 0
        override fun ring() { rings++ }
        override fun cancel(timer: CookingTimer) { cancelled += timer.id }
    }

    private val recipe = CookingRecipe(
        title = "Pâtes",
        portions = 4,
        ingredients = listOf("400 g pâtes"),
        equipment = listOf("casserole"),
        steps = listOf("Faites bouillir l'eau.", "Cuire les pâtes 10 minutes.", "Servez."),
    )

    private var now = 0L
    private val speaker = FakeSpeaker()
    private val alarms = FakeAlarms()
    private var quit = false
    private val controller = CookingModeController(CookingState(recipe), speaker, alarms, onQuit = { quit = true }, clock = { now })

    private val position get() = controller.ui.value.state.position

    /** The speaker finishes what it was saying, and the echo grace passes. */
    private fun speechEnds() {
        controller.onSpeechDone()
        now += CookingModeController.ECHO_GRACE_MILLIS + 1
    }

    @Test
    fun `starting reads the preparation aloud`() {
        controller.start()
        assertTrue(speaker.spoken.single().first.startsWith("Préparation."))
    }

    @Test
    fun `a sentence for Gaston moves the session and reads the step at the current speed`() {
        controller.start(); speechEnds()
        controller.onSentence("Gaston, suivante")
        assertEquals(1, position)
        assertEquals("Étape 1. Faites bouillir l'eau." to 1.0f, speaker.spoken.last())
    }

    @Test
    fun `the engine can report the wake word separately from the command text`() {
        controller.start(); speechEnds()
        controller.onSentence("suivante", wakeHeard = true)
        assertEquals(1, position)
    }

    @Test
    fun `what was heard is kept for the debug line`() {
        controller.start(); speechEnds()
        controller.onSentence("passe moi le sel")
        assertEquals("passe moi le sel", controller.ui.value.heard)
    }

    @Test
    fun `kitchen talk is ignored`() {
        controller.start(); speechEnds()
        controller.onSentence("passe-moi le sel")
        assertEquals(0, position)
        assertEquals(1, speaker.spoken.size)
    }

    @Test
    fun `nothing is heard while Gaston speaks, so it cannot trigger itself`() {
        controller.start()
        // The preparation text itself says "Gaston, suivante": the microphone must not obey it.
        controller.onSentence("dites gaston suivante quand vous êtes prêt")
        assertEquals(0, position)
    }

    @Test
    fun `nothing is heard for a short moment after Gaston stops speaking`() {
        controller.start()
        controller.onSpeechDone()
        controller.onSentence("gaston suivante")
        assertEquals(0, position)
        now += CookingModeController.ECHO_GRACE_MILLIS + 1
        controller.onSentence("gaston suivante")
        assertEquals(1, position)
    }

    @Test
    fun `a speaker that never reports its end does not leave Gaston deaf`() {
        controller.start()
        now += CookingModeController.MAX_SPEECH_MILLIS + 1
        controller.onSentence("gaston suivante")
        assertEquals(1, position)
    }

    @Test
    fun `the wake word alone says it is listening and speaks nothing`() {
        controller.start(); speechEnds()
        val before = speaker.spoken.size
        controller.onSentence("gaston")
        assertTrue(controller.ui.value.awake)
        assertEquals("Je vous écoute…", controller.ui.value.feedback)
        assertEquals(before, speaker.spoken.size)
    }

    @Test
    fun `the listening window closes with time`() {
        controller.start(); speechEnds()
        controller.onSentence("gaston")
        now += 9_000
        controller.tick()
        assertFalse(controller.ui.value.awake)
    }

    @Test
    fun `an unclear request is answered`() {
        controller.start(); speechEnds()
        controller.onSentence("gaston fais sauter les crêpes")
        assertEquals("Je n’ai pas compris.", speaker.spoken.last().first)
    }

    @Test
    fun `the buttons work without the wake word`() {
        controller.start(); speechEnds()
        controller.press(CookingCommand.Next)
        assertEquals(1, position)
    }

    @Test
    fun `a spoken timer is scheduled as an alarm`() {
        controller.start(); speechEnds()
        controller.onSentence("gaston minuteur dix minutes")
        assertEquals(listOf(600), alarms.scheduled.map { it.totalSeconds })
        assertEquals("Minuteur de 10 minutes lancé.", speaker.spoken.last().first)
    }

    @Test
    fun `cancelling timers cancels their alarms`() {
        controller.start(); speechEnds()
        controller.onSentence("gaston minuteur dix minutes"); speechEnds()
        controller.onSentence("gaston annule le minuteur")
        assertEquals(listOf(1), alarms.cancelled)
        assertTrue(controller.ui.value.state.timers.isEmpty())
    }

    @Test
    fun `a timer that ends is announced and its alarm is dropped`() {
        controller.start(); speechEnds()
        controller.onSentence("gaston minuteur une minute"); speechEnds()
        now += 59_000
        controller.tick()
        assertEquals(1, controller.ui.value.state.timers.size)
        now += 1_000
        controller.tick()
        assertEquals("Le minuteur de 1 minute est terminé.", speaker.spoken.last().first)
        assertTrue(controller.ui.value.state.timers.isEmpty())
        assertEquals(listOf(1), alarms.cancelled)
    }

    @Test
    fun `silence stops the voice`() {
        controller.start(); speechEnds()
        controller.onSentence("gaston silence")
        assertEquals(1, speaker.stops)
    }

    @Test
    fun `quitting stops the voice, leaves the screen and keeps timers running`() {
        controller.start(); speechEnds()
        controller.onSentence("gaston minuteur dix minutes"); speechEnds()
        controller.onSentence("gaston quitte")
        assertTrue(quit)
        assertTrue(alarms.cancelled.isEmpty())
    }

    @Test
    fun `closing the screen stops the voice`() {
        controller.start()
        controller.close()
        assertEquals(1, speaker.stops)
    }

    @Test
    fun `an unavailable microphone is explained and the buttons still work`() {
        controller.onMic(Mic.Failed("Le micro n’est pas autorisé."))
        assertEquals(Mic.Failed("Le micro n’est pas autorisé."), controller.ui.value.mic)
        controller.press(CookingCommand.Next)
        assertEquals(1, position)
    }

    @Test
    fun `a finished timer rings, even with the voice off`() {
        controller.start(); speechEnds()
        repeat(3) { controller.press(CookingCommand.ChangeVoice) }; speechEnds()
        val before = speaker.spoken.size
        controller.press(CookingCommand.StartTimer(60))
        now += 60_000
        controller.tick()
        assertEquals(1, alarms.rings)
        assertEquals(before, speaker.spoken.size)
        assertEquals("Le minuteur de 1 minute est terminé.", controller.ui.value.feedback)
    }

    @Test
    fun `with the voice off, only a reading asked for is spoken`() {
        repeat(3) { controller.press(CookingCommand.ChangeVoice) }
        val before = speaker.spoken.size
        controller.press(CookingCommand.Next)
        assertEquals(before, speaker.spoken.size)
        controller.press(CookingCommand.Repeat)
        assertEquals(before + 1, speaker.spoken.size)
    }

    @Test
    fun `the screen knows when Gaston speaks, and can cut it short`() {
        controller.start()
        assertTrue(controller.ui.value.speaking)
        controller.press(CookingCommand.Silence)
        assertFalse(controller.ui.value.speaking)
    }

    @Test
    fun `coming back to a recipe does not read it all again`() {
        val back = CookingModeController(CookingState(recipe, position = 2), speaker, alarms, onQuit = {}, clock = { now })
        back.start()
        assertTrue(speaker.spoken.isEmpty())
    }
}
