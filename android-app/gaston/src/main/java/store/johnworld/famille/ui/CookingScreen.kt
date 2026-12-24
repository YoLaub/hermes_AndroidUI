package store.johnworld.famille.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import store.johnworld.famille.cooking.CookingCommand
import store.johnworld.famille.cooking.CookingPhase
import store.johnworld.famille.cooking.CookingSession
import store.johnworld.famille.cooking.CookingState
import store.johnworld.famille.cooking.CookingTimer
import store.johnworld.famille.cooking.CookingUi
import store.johnworld.famille.cooking.DurationText
import store.johnworld.famille.cooking.Mic
import store.johnworld.famille.count

private fun Context.allows(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/**
 * One step at a time in large type, read aloud, driven by voice ("Gaston, suivante") or by the buttons. The screen stays
 * on and the microphone listens only while the page is there. Nothing here calls the relay.
 */
@Composable
fun CookingScreen(first: CookingState, onKeep: (String) -> Unit, onLeave: () -> Unit, onFinish: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val leave by rememberUpdatedState(onLeave)
    var voiceMissing by remember { mutableStateOf<String?>(null) }
    val session = remember { CookingSession(context, first, onVoiceMissing = { voiceMissing = it }) { leave() } }
    val ui by session.controller.ui.collectAsStateWithLifecycle()

    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        session.controller.onMic(Mic.Off)
        if (granted) session.listen() else session.controller.onMic(Mic.Failed("Le micro n’est pas autorisé : utilisez les boutons."))
    }
    var mayRing by remember { mutableStateOf(Build.VERSION.SDK_INT < 33 || context.allows(Manifest.permission.POST_NOTIFICATIONS)) }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { mayRing = it }
    LaunchedEffect(ui.state.timers.isNotEmpty()) {
        if (Build.VERSION.SDK_INT >= 33 && ui.state.timers.isNotEmpty() && !mayRing) notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false; session.close() }
    }
    LaunchedEffect(Unit) {
        session.controller.start()
        if (context.allows(Manifest.permission.RECORD_AUDIO)) session.listen()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { session.hidden() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { session.shown() }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        // Away from the page the alarms ring; here Gaston says it himself.
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                session.controller.tick()
                delay(500)
            }
        }
    }
    LaunchedEffect(ui.state) { onKeep(ui.state.kept(System.currentTimeMillis())) }

    CookingContent(ui, now, voiceMissing, mayRing, onPress = session.controller::press, onLeave = onLeave, onFinish = onFinish) {
        when {
            ui.speaking -> session.controller.press(CookingCommand.Silence)
            ui.mic == Mic.On || ui.mic == Mic.Starting -> session.stopListening()
            context.allows(Manifest.permission.RECORD_AUDIO) -> session.listen()
            else -> microphone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

@Composable
fun CookingContent(
    ui: CookingUi, now: Long, voiceMissing: String?, mayRing: Boolean, onPress: (CookingCommand) -> Unit,
    onLeave: () -> Unit, onFinish: () -> Unit, onMic: () -> Unit,
) {
    val state = ui.state
    val recipe = state.recipe
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val phase = state.phase
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp), Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RoundButton(Icons.Outlined.Close, "Quitter la cuisine", onLeave)
                Text(recipe.title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Row(Modifier.raised(RoundedCornerShape(24.dp)).clickable(onClickLabel = "Changer la voix", role = Role.Button) { onPress(CookingCommand.ChangeVoice) }
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Icon(if (state.muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp, null, Modifier.size(20.dp))
                    Text(state.voiceLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
            MicBar(ui, onMic)
            if (phase is CookingPhase.Step) Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, Arrangement.spacedBy(6.dp)) {
                for (step in 1..recipe.steps.size) {
                    val bar = Modifier.weight(1f).height(8.dp)
                    Box(if (step <= phase.number) bar.background(MaterialTheme.colorScheme.primary, CircleShape) else bar.inset(CircleShape))
                }
            }
        }
        // A new step starts at its top.
        val scroll = remember(state.position) { ScrollState(0) }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(20.dp, 16.dp), Arrangement.spacedBy(12.dp)) {
            when (phase) {
                CookingPhase.Preparation -> {
                    Text("Avant de commencer", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                    if (recipe.ingredients.isNotEmpty()) { SectionLabel("À sortir, pour ${count(recipe.portions, "portion")}"); Chips(recipe.ingredients) }
                    if (recipe.equipment.isNotEmpty()) { SectionLabel("Ustensiles"); Chips(recipe.equipment) }
                }
                is CookingPhase.Step -> {
                    Text(state.counter, color = quiet, style = MaterialTheme.typography.titleLarge)
                    Text(state.currentStep.orEmpty(), Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineMedium)
                    Chips(recipe.ingredientsFor(phase.number))
                    recipe.timerSecondsFor(phase.number)?.takeIf { state.timers.none { it.label == state.stepLabel } }?.let { seconds ->
                        Row(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp)).padding(18.dp, 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Timer, null)
                            Text("Minuteur, ${DurationText.spoken(seconds)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            GastonButton("Lancer", { onPress(CookingCommand.StartTimer(seconds)) }, tone = Tone.Soft)
                        }
                    }
                }
                CookingPhase.Done -> Column(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                    GastonMark(144.dp)
                    Text("C’est terminé", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                    Text(if (recipe.steps.size == 1) "La recette est faite. Bon appétit !" else "Les ${recipe.steps.size} étapes sont faites. Bon appétit !",
                        color = quiet, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                }
            }
            if (ui.awake) Text("Dites par exemple : « étape suivante », « lance le minuteur », « répète ».", color = quiet, style = MaterialTheme.typography.bodyMedium)
            else ui.feedback.takeIf { it.isNotEmpty() && it != state.reading() && phase != CookingPhase.Done }?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = quiet, style = MaterialTheme.typography.bodyMedium)
            }
            voiceMissing?.let { Text(it, color = quiet, style = MaterialTheme.typography.bodyMedium) }
            if (state.timers.isNotEmpty()) {
                SectionLabel(if (state.timers.size == 1) "Minuteur en cours" else "Minuteurs en cours · ${state.timers.size}")
                for (timer in state.timers) TimerCard(timer, now, onPress)
                if (!mayRing) Text("Sans l’autorisation de notifier, un minuteur ne sonne que si cette page reste ouverte.", color = quiet, style = MaterialTheme.typography.bodyMedium)
            }
        }
        Row(Modifier.padding(20.dp, 12.dp), Arrangement.spacedBy(10.dp)) {
            val half = Modifier.weight(1f).heightIn(min = 64.dp)
            when (phase) {
                CookingPhase.Preparation -> GastonButton("Commencer", { onPress(CookingCommand.Next) }, half, icon = Icons.Outlined.PlayArrow)
                is CookingPhase.Step -> {
                    GastonButton("Précédente", { onPress(CookingCommand.Previous) }, half, Tone.Soft, Icons.Outlined.SkipPrevious)
                    val last = phase.number == recipe.steps.size
                    GastonButton(if (last) "Terminer" else "Suivante", { onPress(CookingCommand.Next) }, half, icon = if (last) null else Icons.Outlined.SkipNext)
                }
                CookingPhase.Done -> {
                    GastonButton("Terminer", onFinish, half)
                    GastonButton("Revoir les étapes", { onPress(CookingCommand.Restart) }, half, Tone.Soft)
                }
            }
        }
    }
}

@Composable
private fun MicBar(ui: CookingUi, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(28.dp)
    val mic = ui.mic
    val (words, hint) = when {
        ui.speaking -> "Gaston parle" to "Toucher pour l’arrêter"
        mic is Mic.Failed -> mic.message to null
        mic == Mic.Off -> "Micro coupé" to "Toucher pour activer"
        mic == Mic.Starting -> "Le micro se prépare…" to null
        ui.awake -> "Je vous écoute" to null
        else -> "Dites « Gaston »" to null
    }
    val listening = mic == Mic.On && ui.awake && !ui.speaking
    val back = when {
        listening -> Modifier.background(colors.primary, shape)
        ui.speaking || mic == Mic.On || mic == Mic.Starting -> Modifier.inset(shape)
        else -> Modifier.border(2.dp, colors.outline, shape)
    }
    val ink = if (listening) colors.onPrimary else colors.onSurface
    Row(Modifier.fillMaxWidth().then(back).clickable(role = Role.Button, onClickLabel = hint ?: if (mic == Mic.On) "Couper le micro" else null, onClick = onClick)
        .heightIn(min = 56.dp).padding(18.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(if (ui.speaking) Icons.AutoMirrored.Outlined.VolumeUp else if (mic == Mic.Off || mic is Mic.Failed) Icons.Outlined.MicOff else Icons.Outlined.Mic, null, tint = ink)
        Text(words, Modifier.weight(1f), color = ink, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        if (hint != null) Text(hint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(words: List<String>) {
    if (words.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (word in words) Text(word.replaceFirstChar(Char::uppercase), Modifier.inset(RoundedCornerShape(20.dp)).padding(16.dp, 9.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun TimerCard(timer: CookingTimer, now: Long, onPress: (CookingCommand) -> Unit) {
    val paused = timer.pausedSeconds != null
    Row(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp)).padding(20.dp, 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${timer.label} · ${if (paused) "en pause" else DurationText.spoken(timer.totalSeconds)}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Text(DurationText.clock(timer.remainingSeconds(now)), style = MaterialTheme.typography.headlineMedium)
        }
        if (paused) IconButton({ onPress(CookingCommand.DropTimer(timer.id)) }) { Icon(Icons.Outlined.Close, "Supprimer le minuteur") }
        Box(Modifier.size(56.dp).raised(CircleShape, MaterialTheme.colorScheme.primaryContainer).clickable(role = Role.Button) { onPress(CookingCommand.ToggleTimer(timer.id)) }, Alignment.Center) {
            Icon(if (paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, if (paused) "Reprendre le minuteur" else "Mettre en pause", tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}
