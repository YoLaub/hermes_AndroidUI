package store.johnworld.famille.ui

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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import store.johnworld.famille.voice.Dictation

/** Dictation into a field: the words are written there, and wait for the parent. */
class VoiceField(val listening: Boolean, val toggle: (before: String) -> Unit)

@Composable
fun rememberVoiceField(onText: (String) -> Unit, onTrouble: (String) -> Unit): VoiceField {
    val context = LocalContext.current
    val write by rememberUpdatedState(onText)
    val tell by rememberUpdatedState(onTrouble)
    var listening by remember { mutableStateOf(false) }
    val dictation = remember {
        Dictation(context.applicationContext, onText = { if (it.isNotBlank()) write(it) }, onStopped = { trouble -> listening = false; trouble?.let { tell(it) } })
    }
    var before by remember { mutableStateOf("") }
    fun listen() { listening = true; dictation.start(before) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else tell("Pour dicter, autorisez le micro dans les réglages du téléphone.")
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { dictation.stop() }
    DisposableEffect(Unit) { onDispose { dictation.stop() } }
    return VoiceField(listening) { now ->
        before = now
        when {
            listening -> dictation.stop()
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> listen()
            else -> permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
