package com.example.hermes.tdah.capture

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Thin glue over Android's [SpeechRecognizer] for the capture sheet (spec §4: the voice is transcribed on the
 * phone, only the text is sent, the audio is kept nowhere).
 *
 * Unlike `:app`'s `SpeechRecognitionManager`, this records nothing itself: no MediaRecorder, no file, no
 * audio-output extra in the intent, and [RecognitionListener.onBufferReceived] is ignored. Only text leaves it.
 *
 * On Android 12+ with an on-device model ([onDevice]), recognition runs on the phone. Otherwise it falls back to
 * the phone's default recognition service with [RecognizerIntent.EXTRA_PREFER_OFFLINE]: that service may still
 * send the voice over the network, which the sheet says plainly (see [DictationText.promise]).
 * Must be used from the main thread.
 */
class VoiceRecognizer(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onResult: (String) -> Unit,
    private val onError: (Int) -> Unit,
) {
    val onDevice: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    val available: Boolean = onDevice || SpeechRecognizer.isRecognitionAvailable(context)

    private var recognizer: SpeechRecognizer? = null

    fun start() {
        val engine = recognizer ?: create().also { recognizer = it }
        engine.setRecognitionListener(listener)
        engine.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, LANGUAGE)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
    }

    /** Stops listening; the final text still arrives through onResult. */
    fun stop() {
        recognizer?.stopListening()
    }

    fun destroy() {
        recognizer?.destroy()
        recognizer = null
    }

    private fun create(): SpeechRecognizer =
        if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)

    private val listener = object : RecognitionListener {
        override fun onPartialResults(partialResults: Bundle?) = onPartial(best(partialResults))
        override fun onResults(results: Bundle?) = onResult(best(results))
        override fun onError(error: Int) = onError.invoke(error)
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit // audio is never kept
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun best(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private companion object {
        const val LANGUAGE = "fr-FR"
    }
}
