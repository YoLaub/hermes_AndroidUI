package store.johnworld.famille.cooking

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import kotlin.math.max

/**
 * Listens to the microphone on the phone, with no network, and hands over each sentence heard.
 *
 * Two decoders read the same audio: one that only listens for "Gaston" (far more reliable than
 * reading the word out of a full transcript, measured on the real model) and one that understands
 * the commands of [CookingVocabulary]. Each sentence is reported once, with both verdicts. Audio is
 * never stored or sent anywhere. All callbacks arrive on the main thread.
 */
class VoskCommandSource(
    private val context: Context,
    private val onReady: () -> Unit,
    private val onHeard: (text: String, wakeHeard: Boolean) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())

    /** One listening: stopping it for good even when another starts at once. */
    private class Listening { @Volatile var on = true }

    private var current: Listening? = null

    fun start() {
        if (current != null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onError("Le micro n’est pas autorisé : utilisez les boutons.")
            return
        }
        val listening = Listening().also { current = it }
        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS) // loads the engine, which a phone may lack
        } catch (_: LinkageError) {
            return fail(listening, "La commande vocale ne marche pas sur ce téléphone : utilisez les boutons.")
        }
        val ready = model
        if (ready != null) {
            listen(ready, listening)
        } else {
            StorageService.unpack(
                context, MODEL_ASSET, MODEL_TARGET,
                { loaded ->
                    model = loaded
                    if (listening.on) listen(loaded, listening)
                },
                { fail(listening, "La voix n’a pas pu être préparée : utilisez les boutons.") },
            )
        }
    }

    fun stop() {
        current?.on = false
        current = null
    }

    private fun listen(model: Model, listening: Listening) {
        Thread({ run(model, listening) }, "gaston-cooking-voice").start()
    }

    private fun run(model: Model, listening: Listening) {
        var wakeDetector: Recognizer? = null
        var commands: Recognizer? = null
        var record: AudioRecord? = null
        try {
            wakeDetector = Recognizer(model, SAMPLE_RATE, WAKE_GRAMMAR)
            commands = Recognizer(model, SAMPLE_RATE, CookingVocabulary.grammarJson())
            val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE.toInt(), AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE.toInt(),
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuffer, BUFFER_SAMPLES * 4),
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                fail(listening, "Le micro n’est pas utilisable pour le moment : utilisez les boutons.")
                return
            }
            record.startRecording()
            main.post { if (listening.on) onReady() }

            val buffer = ShortArray(BUFFER_SAMPLES)
            var commandText: String? = null
            while (listening.on) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    fail(listening, "Le micro s’est arrêté : utilisez les boutons.")
                    return
                }
                // The command decoder may close its sentence first; keep what it understood until the wake detector closes its own.
                if (commands.acceptWaveForm(buffer, read)) commandText = textOf(commands.result)
                if (wakeDetector.acceptWaveForm(buffer, read)) {
                    val wakeHeard = textOf(wakeDetector.result).split(' ').contains(CookingVocabulary.WAKE_WORD)
                    val text = (commandText ?: textOf(commands.finalResult)).replace("[unk]", "").trim()
                    commandText = null
                    if (wakeHeard || text.isNotEmpty()) main.post { if (listening.on) onHeard(text, wakeHeard) }
                }
            }
        } catch (e: Exception) {
            fail(listening, "La reconnaissance vocale a échoué : utilisez les boutons.")
        } finally {
            runCatching { record?.stop() }
            record?.release()
            wakeDetector?.close()
            commands?.close()
        }
    }

    private fun fail(listening: Listening, message: String) {
        main.post { if (listening.on) { stop(); onError(message) } }
    }

    private fun textOf(json: String): String = JSONObject(json).optString("text", "")

    companion object {
        private const val MODEL_ASSET = "model-fr"
        private const val MODEL_TARGET = "model"
        private const val SAMPLE_RATE = 16_000f
        private const val BUFFER_SAMPLES = 2_000
        private val WAKE_GRAMMAR = "[\"${CookingVocabulary.WAKE_WORD}\", \"[unk]\"]"

        /** The model is large to load: keep it for the life of the process instead of per session. */
        @Volatile private var model: Model? = null
    }
}
