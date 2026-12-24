package store.johnworld.famille.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Listens until the parent taps stop. The recognizer ends at every pause, so it is started again; [DictationSession]
 * holds the rules. Speech is recognized on the phone when it can be; otherwise by the phone's own service, which may use
 * the network. The app never sees the sound, and logs nothing of what is said. Main thread only.
 */
class Dictation(private val context: Context, private val onText: (String) -> Unit, private val onStopped: (problem: String?) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var session: DictationSession? = null
    private var onDevice = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    fun start(before: String) {
        if (session != null) return
        if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(context)) return onStopped("La dictée n’est pas disponible sur ce téléphone.")
        session = DictationSession(before, System.currentTimeMillis())
        connect()
        listen()
    }

    /** What was said, including the words still being heard, is kept. */
    fun stop() {
        session?.let { onText(it.text()) }
        finish(null)
    }

    private fun connect() {
        recognizer?.destroy()
        recognizer = (if (onDevice && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)).also { it.setRecognitionListener(listener) }
    }

    private fun listen() {
        recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
    }

    private fun follow(next: DictationSession.Next) = when (next) {
        // A short gap: some phones answer "busy" when started again at once.
        DictationSession.Next.Restart -> { handler.postDelayed({ if (session != null) listen() }, 250); Unit }
        is DictationSession.Next.Stop -> finish(next.message)
    }

    private fun finish(problem: String?) {
        handler.removeCallbacksAndMessages(null)
        recognizer?.destroy()
        recognizer = null
        if (session != null) {
            session = null
            onStopped(problem)
        }
    }

    private fun Bundle?.words(): String? = this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    private val listener = object : RecognitionListener {
        override fun onPartialResults(partialResults: Bundle?) {
            val now = session ?: return
            now.onPartial(partialResults.words())
            onText(now.text())
        }

        override fun onResults(results: Bundle?) {
            val now = session ?: return
            val next = now.onResults(results.words(), System.currentTimeMillis())
            onText(now.text())
            follow(next)
        }

        override fun onError(error: Int) {
            val now = session ?: return
            if (onDevice && (error == DictationSession.ERROR_LANGUAGE_NOT_SUPPORTED || error == DictationSession.ERROR_LANGUAGE_UNAVAILABLE) &&
                SpeechRecognizer.isRecognitionAvailable(context)) {
                // No French on the phone itself: the phone's own service has it.
                onDevice = false
                connect()
                return listen()
            }
            val next = now.onError(error, System.currentTimeMillis())
            onText(now.text())
            follow(next)
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}
