package com.example.hermes.atelier.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.example.hermes.atelier.VoiceRecognizer

/** Dictation into a text: [text] is what was there plus what is heard; nothing typed before is lost. */
class Dictation(val available: Boolean, val onDevice: Boolean, private val onTap: () -> Unit) {
    var listening by mutableStateOf(false)
    var trouble by mutableStateOf<String?>(null)
    val promise: String get() =
        if (onDevice) "Ta voix est transcrite sur le téléphone. Elle n'est pas envoyée."
        else "Ta voix est envoyée par le réseau pour être transcrite. Il faut une connexion."
    fun toggle() = onTap()
}

@Composable
fun rememberDictation(text: String, onText: (String) -> Unit): Dictation {
    val context = LocalContext.current
    val current by rememberUpdatedState(text)
    val write by rememberUpdatedState(onText)
    val holder = remember { arrayOfNulls<Dictation>(1) }
    val before = remember { arrayOf("") }
    fun heard(words: String) { if (words.isNotBlank()) write(listOf(before[0], words).filter { it.isNotBlank() }.joinToString(" ")) }
    val voice = remember {
        VoiceRecognizer(context,
            onPartial = { heard(it) },
            onResult = { heard(it); holder[0]?.listening = false },
            onError = { holder[0]?.apply { listening = false; trouble = "Je n'ai pas entendu. Réessaie, ou écris." } })
    }
    fun start() { before[0] = current; holder[0]?.apply { trouble = null; listening = true }; voice.start() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start() else holder[0]?.trouble = "Le micro est refusé. Tu peux l'autoriser dans les réglages du téléphone."
    }
    val dictation = remember {
        Dictation(voice.available, voice.onDevice) {
            val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (holder[0]?.listening == true) voice.stop() else if (allowed) start() else ask.launch(Manifest.permission.RECORD_AUDIO)
        }.also { holder[0] = it }
    }
    DisposableEffect(Unit) { onDispose { voice.destroy() } }
    return dictation
}
