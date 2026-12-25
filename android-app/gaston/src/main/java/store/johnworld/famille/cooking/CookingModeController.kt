package store.johnworld.famille.cooking

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Reads text aloud. Implemented by the phone's text-to-speech; faked in tests. */
interface SpeechOutput {
    fun speak(text: String, rate: Float)
    fun stop()
}

/** Rings a timer even when the screen is gone. Implemented with the alarm manager; faked in tests. */
interface TimerAlarms {
    fun schedule(timer: CookingTimer, recipeTitle: String)

    /** The sound of a timer that ends while the page is open. */
    fun ring()

    /** Takes the timer, not its number: numbers restart at 1 with each recipe, end times do not. */
    fun cancel(timer: CookingTimer)
}

/** The microphone, as the page tells it. */
sealed interface Mic {
    data object Off : Mic
    data object Starting : Mic
    data object On : Mic
    data class Failed(val message: String) : Mic
}

/** What the cooking screen shows. */
data class CookingUi(
    val state: CookingState,
    val feedback: String,
    /** "Gaston" was heard alone and a command is awaited. */
    val awake: Boolean,
    val mic: Mic = Mic.Off,
    /** Gaston is reading aloud; the microphone does not listen meanwhile. */
    val speaking: Boolean = false,
    /** The last sentence the microphone heard, shown on the debug line. */
    val heard: String = "",
)

/**
 * Ties one cooking session together: recognized sentences go through the wake-word gate into the
 * [CookingState]; what the state says is read aloud; timers are handed to the alarms.
 *
 * The microphone is deaf while Gaston speaks and for a moment after. Without that, the phone hears
 * its own "dites Gaston, suivante" and obeys itself. The cost: a command cannot cut Gaston off
 * (the screen button can). Not Android-specific: the engines are behind interfaces.
 */
class CookingModeController(
    first: CookingState,
    private val speaker: SpeechOutput,
    private val alarms: TimerAlarms,
    private val onQuit: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val gate: VoiceCommandGate = VoiceCommandGate(),
) {
    private val title = first.recipe.title
    private val fresh = first.position == 0
    private val _ui = MutableStateFlow(CookingUi(first, "", awake = false))
    val ui: StateFlow<CookingUi> = _ui.asStateFlow()

    private var speakingSince: Long? = null
    private var deafUntil = Long.MIN_VALUE

    /** Reads the preparation aloud, unless the recipe is being taken up again. */
    fun start() { if (fresh && !_ui.value.state.muted) run(CookingCommand.Repeat) }

    /** A button on the screen: no wake word needed, and never ignored. */
    fun press(command: CookingCommand) = run(command)

    /**
     * One sentence recognized by the microphone. [wakeHeard] is the wake-word detector's verdict,
     * separate from the transcript.
     */
    fun onSentence(text: String, wakeHeard: Boolean = false) {
        val now = clock()
        if (isDeaf(now)) return
        update(heard = if (wakeHeard) "[Gaston] $text".trim() else text)
        when (val result = gate.accept(text, now, wakeHeard)) {
            GateResult.Ignored -> Unit
            GateResult.Listening -> update(feedback = "Je vous écoute…")
            GateResult.NotUnderstood -> say("Je n’ai pas compris.")
            is GateResult.Run -> run(result.command)
        }
    }

    /** The speaker has finished what it was saying. */
    fun onSpeechDone() {
        speakingSince = null
        deafUntil = clock() + ECHO_GRACE_MILLIS
        update()
    }

    /** Called about once a second by the screen: rings finished timers, closes a stale listening window. */
    fun tick() {
        val now = clock()
        var state = _ui.value.state
        state.dueTimers(now).forEach { timer ->
            state = state.acknowledge(timer.id)
            alarms.cancel(timer)
            alarms.ring()
            val news = "Le minuteur de ${DurationText.spoken(timer.totalSeconds)} est terminé."
            say(news, state)
        }
        update(state = state)
    }

    fun onMic(mic: Mic) = update(mic = mic)

    fun close() = speaker.stop()

    private fun run(command: CookingCommand) {
        val now = clock()
        val outcome = _ui.value.state.handle(command, now)
        outcome.startedTimer?.let { alarms.schedule(it, title) }
        outcome.cancelledTimers.forEach(alarms::cancel)
        update(state = outcome.state)
        when {
            outcome.speech != null -> say(outcome.speech, outcome.state, asked = command == CookingCommand.Repeat)
            outcome.silence -> {
                speaker.stop()
                speakingSince = null
                update(feedback = "")
            }
        }
        if (outcome.quit) {
            speaker.stop()
            onQuit()
        }
    }

    /** With the voice off everything is only written, except a reading asked for. */
    private fun say(text: String, state: CookingState = _ui.value.state, asked: Boolean = false) {
        if (state.muted && !asked) return update(state = state, feedback = text)
        speaker.speak(text, state.speechRate)
        speakingSince = clock()
        update(state = state, feedback = text)
    }

    private fun isDeaf(now: Long): Boolean {
        val since = speakingSince
        if (since != null) {
            // A speaker that never reports its end must not leave the kitchen unheard for good.
            if (now - since <= MAX_SPEECH_MILLIS) return true
            speakingSince = null
        }
        return now < deafUntil
    }

    private fun update(
        state: CookingState = _ui.value.state,
        feedback: String = _ui.value.feedback,
        mic: Mic = _ui.value.mic,
        heard: String = _ui.value.heard,
    ) {
        _ui.value = CookingUi(state, feedback, awake = gate.isArmed(clock()), mic = mic, speaking = speakingSince != null, heard = heard)
    }

    companion object {
        /** Silence kept after the voice stops: the end of its own sentence still rings in the room. */
        const val ECHO_GRACE_MILLIS = 700L

        /** The longest a single reading is believed to last before the microphone listens again. */
        const val MAX_SPEECH_MILLIS = 90_000L
    }
}
