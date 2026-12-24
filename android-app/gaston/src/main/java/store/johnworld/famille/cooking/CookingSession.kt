package store.johnworld.famille.cooking

import android.content.Context

/**
 * One open cooking page: the controller wired to the phone's voice, microphone and alarms.
 * Android glue only; every rule it applies is in [CookingModeController] and tested there.
 */
class CookingSession(context: Context, first: CookingState, onVoiceMissing: (String) -> Unit, onQuit: () -> Unit) {
    private val app = context.applicationContext
    private val speaker = TtsSpeechOutput(app, onDone = { controller.onSpeechDone() }, onUnavailable = onVoiceMissing)
    val controller: CookingModeController = CookingModeController(first, speaker, TimerAlarmScheduler(app), onQuit)
    private val source = VoskCommandSource(app, onReady = { controller.onMic(Mic.On) }, onHeard = controller::onSentence,
        onError = { wanted = false; controller.onMic(Mic.Failed(it)) })

    /** The parent wants to be heard; the microphone is still let go whenever the page is not on screen. */
    private var wanted = false

    /** Needs the microphone permission; says why if it cannot. */
    fun listen() {
        wanted = true
        controller.onMic(Mic.Starting)
        source.start()
    }

    fun stopListening() {
        wanted = false
        source.stop()
        controller.onMic(Mic.Off)
    }

    fun hidden() {
        source.stop()
        if (wanted) controller.onMic(Mic.Off)
        controller.press(CookingCommand.Silence)
    }

    fun shown() { if (wanted) listen() }

    fun close() {
        source.stop()
        controller.close()
        speaker.shutdown()
    }
}
