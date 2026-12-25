package store.johnworld.famille.cooking

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Reads text aloud with the phone's own text-to-speech, in French. [onDone] is called on the main
 * thread when the latest reading ends (or cannot happen), so the microphone knows when to listen
 * again. A reading cut short by a newer one does not count as the end.
 */
class TtsSpeechOutput(
    context: Context,
    private val onDone: () -> Unit,
    private val onUnavailable: (String) -> Unit,
) : SpeechOutput {
    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var usable = false
    private var pending: Pair<String, Float>? = null
    private var latestId = 0

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status -> main.post { onInit(status) } }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) = finished(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finished(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
        })
    }

    override fun speak(text: String, rate: Float) {
        when {
            !ready -> pending = text to rate
            !usable -> main.post { onDone() }
            else -> play(text, rate)
        }
    }

    override fun stop() {
        pending = null
        tts.stop()
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }

    private fun play(text: String, rate: Float) {
        val id = ++latestId
        tts.setSpeechRate(rate)
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id.toString()) == TextToSpeech.ERROR) {
            main.post { if (id == latestId) onDone() }
        }
    }

    private fun finished(utteranceId: String?) {
        val id = utteranceId?.toIntOrNull() ?: return
        main.post { if (id == latestId) onDone() }
    }

    private fun onInit(status: Int) {
        ready = true
        usable = status == TextToSpeech.SUCCESS &&
            tts.setLanguage(Locale.FRANCE).let { it != TextToSpeech.LANG_MISSING_DATA && it != TextToSpeech.LANG_NOT_SUPPORTED }
        if (!usable) onUnavailable("La voix française du téléphone n’est pas disponible : lisez les étapes à l’écran.")
        pending?.let { (text, rate) -> pending = null; speak(text, rate) }
    }
}
