package store.johnworld.famille.ui

import android.Manifest
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.time.LocalDate
import store.johnworld.famille.Exchange
import store.johnworld.famille.GastonState
import store.johnworld.famille.MealSlot
import store.johnworld.famille.ask
import store.johnworld.famille.askAgain
import store.johnworld.famille.dayText
import store.johnworld.famille.freeChoice
import store.johnworld.famille.voice.Dictation
import store.johnworld.famille.write

/** What the parent dictates, before it is sent. */
sealed interface Voice {
    data object Off : Voice
    data class Hearing(val words: String) : Voice
    /** Sent by itself after a few seconds, unless the parent takes it back. */
    data class Leaving(val words: String) : Voice
}

private const val SECONDS_BEFORE_SENDING = 5

@Composable
fun ChatScreen(state: GastonState, onSettings: () -> Unit, act: Act, onOpen: (String) -> Unit, onReview: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val chat = state.chat
    var voice by remember { mutableStateOf<Voice>(Voice.Off) }
    var problem by remember { mutableStateOf<String?>(null) }
    val perform by rememberUpdatedState(act)
    fun keep(words: String) { voice = Voice.Off; perform { write(words) } }

    val dictation = remember {
        Dictation(context.applicationContext, onText = { voice = Voice.Hearing(it) }, onStopped = { trouble ->
            val words = (voice as? Voice.Hearing)?.words?.trim().orEmpty()
            // With a screen reader five seconds are not enough to hear the text and stop it: it waits in the field.
            val reader = context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled
            problem = trouble
            if (words.isEmpty() || trouble != null || reader) keep(words) else voice = Voice.Leaving(words)
        })
    }
    /** Nothing leaves while the parent is not looking. */
    fun takeBack() {
        dictation.stop()
        (voice as? Voice.Leaving)?.let { keep(it.words) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { takeBack() }
    DisposableEffect(Unit) { onDispose { takeBack() } }

    fun listen() { problem = null; voice = Voice.Hearing(chat.draft); dictation.start(chat.draft) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else problem = "Pour dicter, Gaston a besoin du micro. Vous pouvez l’autoriser dans les réglages du téléphone, ou écrire."
    }

    val list = rememberLazyListState()
    LaunchedEffect(chat.exchanges.lastOrNull()?.id, chat.waiting) {
        if (chat.exchanges.isNotEmpty()) list.animateScrollToItem(chat.exchanges.size) // the greeting comes first
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(20.dp, 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            GastonMark(44.dp, mood = when { voice is Voice.Hearing -> Mood.Listening; chat.waiting -> Mood.Thinking; else -> Mood.Resting })
            Box(Modifier.weight(1f)) { PageTitle("Gaston", onSettings) }
        }
        LazyColumn(Modifier.weight(1f), list, contentPadding = pagePadding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text("Bonjour. Que puis-je préparer pour vous ?", style = MaterialTheme.typography.bodyLarge)
                if (chat.exchanges.isEmpty()) Text(
                    "Un repas, une question de cuisine, ce qui manque à la maison… Dites tout en une fois : Gaston lit chaque message séparément.",
                    Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            items(chat.exchanges, key = { it.id }) { Said(it, state, act, onOpen, onReview) }
        }
        when (val now = voice) {
            Voice.Off -> {
                problem?.let { Text(it, Modifier.padding(20.dp, 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium) }
                Composer(chat.draft, chat.waiting, onChange = { problem = null; act { write(it) } }, onSend = { act { ask(chat.draft) } }) {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen()
                    else permission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
            is Voice.Hearing -> Spoken(now.words.ifBlank { "Je vous écoute…" }) {
                Icon(Icons.Outlined.Mic, null, tint = MaterialTheme.colorScheme.primary)
                Text("J’écoute", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                GastonButton("Terminer", { dictation.stop() }, icon = Icons.Outlined.Stop)
            }
            is Voice.Leaving -> Leaving(now.words, onCancel = { keep("") }, onEdit = { keep(now.words) }) { voice = Voice.Off; act { ask(now.words) } }
        }
    }
}

@Composable
private fun Composer(text: String, waiting: Boolean, onChange: (String) -> Unit, onSend: () -> Unit, onSpeak: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val writing = text.isNotBlank()
    Row(Modifier.padding(20.dp, 12.dp).fillMaxWidth().inset(RoundedCornerShape(32.dp)).padding(start = 20.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        BasicTextField(
            text, { onChange(it.take(4000)) }, Modifier.weight(1f).semantics { contentDescription = "Écrire à Gaston" }, maxLines = 4,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
            decorationBox = { field ->
                Box(Modifier.heightIn(min = 40.dp), Alignment.CenterStart) {
                    if (text.isEmpty()) Text("Écrire à Gaston", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    field()
                }
            },
        )
        Box(Modifier.size(52.dp).clip(CircleShape).background(if (waiting) colors.surfaceVariant else colors.primary)
            .clickable(!waiting, role = Role.Button, onClick = if (writing) onSend else onSpeak), Alignment.Center) {
            val tint = if (waiting) colors.onSurfaceVariant else colors.onPrimary
            if (writing) Icon(Icons.AutoMirrored.Outlined.Send, "Envoyer", tint = tint) else Icon(Icons.Outlined.Mic, "Dicter", tint = tint)
        }
    }
}

/** Words being dictated, in a dashed frame: they are not sent yet. */
@Composable
private fun Spoken(words: String, below: @Composable () -> Unit) = Column(Modifier.padding(20.dp, 12.dp), Arrangement.spacedBy(12.dp)) {
    ProposalFrame { Text(words, Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState(), reverseScrolling = true), style = MaterialTheme.typography.bodyLarge) }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { below() }
}

@Composable
private fun Leaving(words: String, onCancel: () -> Unit, onEdit: () -> Unit, onSend: () -> Unit) {
    val left = remember { Animatable(1f) }
    // Timed by the clock, not by the animation: "remove animations" must not send at once.
    LaunchedEffect(Unit) {
        val start = System.nanoTime()
        while (left.value > 0f) {
            kotlinx.coroutines.delay(100)
            left.snapTo((1f - (System.nanoTime() - start) / (SECONDS_BEFORE_SENDING * 1e9f)).coerceAtLeast(0f))
        }
        onSend()
    }
    Column {
        Spoken(words) {
            Icon(Icons.Outlined.Mic, null)
            Text("Envoi dans ${kotlin.math.ceil(left.value * SECONDS_BEFORE_SENDING).toInt()} s", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            GastonButton("Annuler", onCancel, tone = Tone.Quiet)
            GastonButton("Modifier", onEdit, tone = Tone.Soft, icon = Icons.Outlined.Edit)
        }
        LinearProgressIndicator({ left.value }, Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Said(exchange: Exchange, state: GastonState, act: Act, onOpen: (String) -> Unit, onReview: (LocalDate) -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    val body = MaterialTheme.typography.bodyLarge
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().padding(start = 48.dp), Alignment.CenterEnd) {
            Text(exchange.question, Modifier.widthIn(max = 480.dp).raised(RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp)).padding(18.dp, 14.dp), style = body)
        }
        val reply = exchange.reply
        when {
            exchange.failed -> {
                Text("Gaston n’a pas répondu. Rien n’a été changé.", color = quiet, style = MaterialTheme.typography.bodyMedium)
                GastonButton("Redemander", { act { askAgain(exchange) } }, tone = Tone.Soft, icon = Icons.Outlined.Refresh, enabled = !state.chat.waiting)
            }
            reply == null -> Text("Gaston réfléchit…", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = quiet, style = body)
            else -> {
                if (reply.understood.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Compris, c’est noté", color = quiet, style = MaterialTheme.typography.bodyMedium)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (word in reply.understood) Text(word, Modifier.inset(RoundedCornerShape(18.dp)).padding(14.dp, 7.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(reply.message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = body)
                reply.proposal?.let { made ->
                    val waiting = state.proposals.firstOrNull { it.proposalId == made.proposalId }
                    if (waiting != null) ProposalCard(waiting, state, act, onOpen, onReview)
                    else Text(when (exchange.accepted) { true -> "Vous avez validé."; false -> "Vous avez écarté cette proposition."; null -> "Cette proposition n’attend plus de réponse." },
                        color = quiet, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** Where to put a recipe that came without a day. What it would replace is said. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaySheet(dish: String, state: GastonState, onDismiss: () -> Unit, onPick: (MealSlot) -> Unit) =
    ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        LazyColumn(Modifier.padding(horizontal = 20.dp).navigationBarsPadding()) {
            item { Text("$dish : pour quel repas ?", Modifier.padding(bottom = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge) }
            items(freeChoice(state, LocalDate.now())) { (slot, planned) ->
                HorizontalDivider()
                Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { onPick(slot) }.heightIn(min = 56.dp).padding(vertical = 8.dp), Arrangement.Center) {
                    Text("${dayText(LocalDate.parse(slot.date))}, ${slot.mealType}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(planned?.let { "À la place de : ${it.recipeName}" } ?: "Rien de prévu", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
