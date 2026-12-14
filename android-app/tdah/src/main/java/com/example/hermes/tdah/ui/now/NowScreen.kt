package com.example.hermes.tdah.ui.now

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.hermes.tdah.NowState
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.capture.CaptureDraft
import com.example.hermes.tdah.capture.Dictation
import com.example.hermes.tdah.capture.DictationText
import com.example.hermes.tdah.capture.VoiceRecognizer
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.NextAction
import com.example.hermes.tdah.now.NowText
import com.example.hermes.tdah.now.Postpone
import com.example.hermes.tdah.offline.agentOffReason
import com.example.hermes.tdah.offline.banner
import com.example.hermes.tdah.offline.canTriage
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.ui.OfflineBanner
import com.example.hermes.tdah.ui.OfflineReason
import com.example.hermes.tdah.ui.WaitingChip
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType
import java.time.LocalDate

/** Screen 1 of spec §7: one next action and its reason, and a way to drop anything at any time. */
@Composable
fun NowScreen(
    state: NowState,
    onDone: (Item) -> Unit,
    onPostpone: (Item, Postpone, String?) -> Unit,
    onAbandon: (Item, String?) -> Unit,
    onDelegate: (Item, String, String?) -> Unit,
    onUndo: () -> Unit,
    onDismissToast: () -> Unit,
    onCapture: () -> Unit,
    onAskAgent: (String) -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    waiting: Int = 0,
    onSeeAll: () -> Unit = {},
) {
    val today = remember { LocalDate.now() }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text("Maintenant", style = TdahType.PageTitle)
                Text(NowText.today(today), style = TdahType.Secondary)
            }
            state.banner?.let { OfflineBanner(it.title, it.body, it.syncedAt, onRetry) }
            val home = state.home
            when {
                state.loading -> CircularProgressIndicator(color = TdahColors.Accent)
                state.problem != null -> ProblemCard(state.problem, onRetry, onSettings)
                home != null -> {
                    if (home.toTriage > 0) TriageCard(home.toTriage, state.agentOffReason) {
                        onAskAgent("Trions ensemble ce que j’ai déposé et qui attend.")
                    }
                    val next = home.nextAction
                    val item = next?.item
                    when {
                        next != null && next.kind == "triage" -> TriageAction(next, state.agentOffReason, onSeeAll) {
                            onAskAgent("On trie ensemble ce qui attend ?")
                        }
                        next != null && item != null -> ActionCard(next, item, today, canTriage = state.canTriage,
                            askOff = state.agentOffReason, offline = state.offline,
                            onDone = { onDone(item) }, onPostpone = { sheet = Sheet.Postpone(item) },
                            onAbandon = { sheet = Sheet.Abandon(item) },
                            onDelegate = { sheet = Sheet.Delegate(item) },
                            onGroup = { onAskAgent(NowText.groupRequest(item)) },
                            onOther = { onAskAgent("Propose-moi une autre prochaine action.") })
                        state.stillToDo -> NotChosen(state.agentOffReason) { onAskAgent("Choisis ma prochaine action.") }
                        home.toTriage == 0 -> Empty()
                    }
                }
            }
            Spacer(Modifier.height(88.dp))
        }
        Column(Modifier.align(Alignment.BottomCenter).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            state.toast?.let { ToastBar(it, onUndo, onDismissToast) }
            OfflineText.waitingCount(waiting)?.let { WaitingChip(it) }
            CaptureButton(onCapture)
        }
    }
    when (val open = sheet) {
        is Sheet.Postpone -> PostponeSheet(onDismiss = { sheet = null }) { choice, reason ->
            onPostpone(open.item, choice, reason); sheet = null
        }
        is Sheet.Abandon -> AbandonSheet(onDismiss = { sheet = null }) { reason ->
            onAbandon(open.item, reason); sheet = null
        }
        is Sheet.Delegate -> DelegateSheet(onDismiss = { sheet = null }) { to, reason ->
            onDelegate(open.item, to, reason); sheet = null
        }
        null -> Unit
    }
}

private sealed interface Sheet {
    data class Postpone(val item: Item) : Sheet
    data class Abandon(val item: Item) : Sheet
    data class Delegate(val item: Item) : Sheet
}

@Composable
private fun ActionCard(
    next: NextAction, item: Item, today: LocalDate, canTriage: Boolean, askOff: String?, offline: Boolean,
    onDone: () -> Unit, onPostpone: () -> Unit, onAbandon: () -> Unit, onGroup: () -> Unit, onOther: () -> Unit,
    onDelegate: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(24.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Prochaine action", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
            Chip(NowText.due(item, today), if (item.dueUncertain) TdahColors.Lavender else TdahColors.Accent,
                if (item.dueUncertain) TdahColors.LavenderTint else TdahColors.AccentTint, Icons.Outlined.Schedule)
            Text(item.title, style = TdahType.Action)
            if (item.dueUncertain && !item.dueHint.isNullOrBlank()) {
                Column(Modifier.fillMaxWidth().background(TdahColors.Deep, RoundedCornerShape(14.dp)).padding(12.dp)) {
                    Text("Tes mots", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
                    Text("« ${item.dueHint} »", style = TdahType.Body)
                    Text("Je n’ai pas choisi de jour à ta place.", style = TdahType.Secondary)
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(TdahColors.Rule))
            Text(next.reason, style = TdahType.Body.copy(color = TdahColors.TextSecondary))
            Button(
                onClick = onDone, enabled = canTriage, shape = RoundedCornerShape(20.dp),
                colors = accentColors(),
                modifier = Modifier.fillMaxWidth().height(60.dp),
            ) {
                Icon(Icons.Outlined.Check, null)
                Text("  Faire", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Gesture("Déléguer", Icons.Outlined.Send, canTriage, onDelegate, Modifier.weight(1f))
            Gesture("Reporter", Icons.Outlined.Schedule, canTriage, onPostpone, Modifier.weight(1f))
        }
        // Four gestures in a 2×2 grid, in the mock-up's order, so every label fits on one line.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Regrouper asks the agent: off with it, like "En choisir une autre".
            Gesture("Regrouper", Icons.Outlined.Workspaces, askOff == null, onGroup, Modifier.weight(1f))
            Gesture("Abandonner", Icons.Outlined.RemoveCircleOutline, canTriage, onAbandon, Modifier.weight(1f))
        }
        if (offline) OfflineReason()
        OutlinedButton(
            onClick = onOther, enabled = askOff == null, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, TdahColors.Outline),
            modifier = Modifier.fillMaxWidth().height(52.dp).alpha(if (askOff == null) 1f else 0.5f),
        ) {
            Icon(Icons.Outlined.SwapHoriz, null, tint = TdahColors.Text)
            Text("  En choisir une autre", style = TdahType.Label.copy(fontSize = TdahType.Body.fontSize))
        }
        if (askOff != null && !offline) OfflineReason(askOff)
    }
}

/** The accent button; turned off (busy, offline) it stays legible, dimmed rather than grey. */
@Composable
private fun accentColors() = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent,
    disabledContainerColor = TdahColors.Accent.copy(alpha = 0.4f), disabledContentColor = TdahColors.OnAccent)

@Composable
private fun Gesture(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean,
                    onClick: () -> Unit, modifier: Modifier) {
    Column(
        modifier.height(76.dp).alpha(if (enabled) 1f else 0.5f).background(TdahColors.Surface, RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = TdahColors.Text)
        Spacer(Modifier.height(6.dp))
        Text(label, style = TdahType.Label)
    }
}

@Composable
private fun Chip(text: String, color: Color, tint: Color, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(
        Modifier.background(tint, RoundedCornerShape(999.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = color)
        Text(text, style = TdahType.Label.copy(color = TdahColors.Text))
    }
}

@Composable
private fun TriageCard(count: Int, off: String?, onTriage: () -> Unit) {
    val enabled = off == null
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).background(TdahColors.TealTint, RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, onClick = onTriage)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.Inbox, null, tint = TdahColors.Teal)
        Column(Modifier.weight(1f)) {
            Text(if (count > 1) "$count dépôts en attente" else "1 dépôt en attente", style = TdahType.BodyStrong)
            Text(off ?: "Trier avec l’agent", style = TdahType.Secondary)
        }
    }
}

@Composable
private fun TriageAction(next: NextAction, off: String?, onSeeAll: () -> Unit, onTriage: () -> Unit) {
    val enabled = off == null
    Column(
        Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(24.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Prochaine action", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
        Text("Trier avec l’agent", style = TdahType.Action)
        Text(next.reason, style = TdahType.Body.copy(color = TdahColors.TextSecondary))
        Text("Rien n’est perdu : tu peux annuler, et refuser laisse tout comme avant.", style = TdahType.Secondary)
        Button(onClick = onTriage, enabled = enabled, shape = RoundedCornerShape(20.dp),
            colors = accentColors(),
            modifier = Modifier.fillMaxWidth().height(60.dp)) {
            Text("Trier ensemble", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent))
        }
        off?.let { OfflineReason(it) }
        // Mock-up « Voir les N éléments »: the relay gives no count of what weighs, so no number (T-03 decides it).
        TextButton(onClick = onSeeAll, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) {
            Text("Voir tous les éléments", style = TdahType.BodyStrong.copy(color = TdahColors.Accent))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.padding(start = 6.dp).size(20.dp),
                tint = TdahColors.Accent)
        }
    }
}

/** No next action, but open items remain: say the agent has not chosen yet, never "nothing to do". */
@Composable
private fun NotChosen(off: String?, onAsk: () -> Unit) {
    val enabled = off == null
    Column(
        Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(24.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Prochaine action", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
        Text("L’agent n’a pas encore choisi la suite.", style = TdahType.Heading)
        Text("Tu as encore des choses ouvertes. Il t’en propose une seule.", style = TdahType.Secondary)
        Button(onClick = onAsk, enabled = enabled, shape = RoundedCornerShape(20.dp),
            colors = accentColors(),
            modifier = Modifier.fillMaxWidth().height(60.dp)) {
            Text("Demander à l’agent", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent))
        }
        off?.let { OfflineReason(it) }
    }
}

@Composable
private fun Empty() {
    Column(Modifier.fillMaxWidth().padding(top = 48.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(140.dp).border(1.5.dp, TdahColors.Rule, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(90.dp, 80.dp).background(TdahColors.Surface, CircleShape))
            Box(Modifier.align(Alignment.BottomEnd).padding(28.dp).size(18.dp).background(TdahColors.Accent, CircleShape))
        }
        Text("Rien à faire pour l’instant.", style = TdahType.Heading)
        Text("Quand tu déposes quelque chose, l’agent le trie et te propose une seule suite.",
            style = TdahType.Secondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun ProblemCard(problem: Problem, onRetry: () -> Unit, onSettings: () -> Unit) {
    val text = when (problem) {
        Problem.NoToken -> "Il manque le jeton du relais pour afficher tes actions. Le chat avec l’agent marche déjà."
        Problem.TokenRejected -> "Le relais refuse le jeton. Vérifie-le dans Connexion."
        Problem.Network -> "Le relais ne répond pas. Rien n’est perdu."
    }
    Column(Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = TdahType.Body)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (problem == Problem.Network) TextButton(onClick = onRetry) { Text("Réessayer") }
            TextButton(onClick = onSettings) { Text("Connexion") }
        }
    }
}

@Composable
private fun ToastBar(toast: Toast, onUndo: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(TdahColors.Text, RoundedCornerShape(16.dp)).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(toast.text, style = TdahType.Body.copy(color = TdahColors.Deep), modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        if (toast.changeGroupId != null) TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Annuler", style = TdahType.Label.copy(color = TdahColors.Deep, fontSize = TdahType.Body.fontSize))
        } else TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("OK", style = TdahType.Label.copy(color = TdahColors.Deep, fontSize = TdahType.Body.fontSize))
        }
    }
}

@Composable
fun CaptureButton(onCapture: () -> Unit) {
    Button(
        onClick = onCapture, shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Surface, contentColor = TdahColors.Text),
        border = BorderStroke(1.dp, TdahColors.Outline), modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        Icon(Icons.Outlined.Add, null, tint = TdahColors.Accent)
        Text("  Déposer", style = TdahType.BodyStrong)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PostponeSheet(onDismiss: () -> Unit, onPick: (Postpone, String?) -> Unit) {
    var reason by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = TdahColors.Background) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Reporter", style = TdahType.Heading)
            Text("Elle reste dans la vue d’ensemble, rien ne disparaît.", style = TdahType.Secondary)
            Text("Une raison ? (facultatif)", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
            Reasons(NowText.SnoozeReasons, reason) { reason = it }
            Text("Pour quand ?", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Postpone.entries.forEach { choice ->
                    Box(
                        Modifier.weight(1f).heightIn(min = 56.dp).background(TdahColors.Surface, RoundedCornerShape(16.dp))
                            .clickable { onPick(choice, reason) }.padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text(choice.label, style = TdahType.Label.copy(fontSize = TdahType.Body.fontSize)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AbandonSheet(onDismiss: () -> Unit, onConfirm: (String?) -> Unit) {
    var reason by remember { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = TdahColors.Background) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Abandonner cette action ?", style = TdahType.Heading)
            Text("Elle reste visible dans l’historique : Vue d’ensemble, Abandonnés.", style = TdahType.Secondary)
            Text("Une raison ? (facultatif)", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
            Reasons(NowText.DropReasons, reason) { reason = it }
            Button(onClick = { onConfirm(reason) }, shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Coral, contentColor = TdahColors.Deep),
                modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Abandonner", style = TdahType.BodyStrong.copy(color = TdahColors.Deep)) }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Finalement non") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DelegateSheet(onDismiss: () -> Unit, onConfirm: (String, String?) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    var reason by remember { mutableStateOf<String?>(null) }
    val to = NowText.delegatee(typed)
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = TdahColors.Background) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("À qui ?", style = TdahType.Heading)
            Text("Elle reste visible dans la vue d’ensemble, sous Délégué.", style = TdahType.Secondary)
            TextField(
                value = typed, onValueChange = { typed = it }, singleLine = true, textStyle = TdahType.Body,
                placeholder = { Text("Un nom", style = TdahType.Body.copy(color = TdahColors.TextSecondary)) },
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(focusedContainerColor = TdahColors.Surface,
                    unfocusedContainerColor = TdahColors.Surface, focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent, cursorColor = TdahColors.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Une raison ? (facultatif)", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
            Reasons(NowText.DelegateReasons, reason) { reason = it }
            Button(onClick = { to?.let { onConfirm(it, reason) } }, enabled = to != null, shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent),
                modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Déléguer", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent)) }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Finalement non") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reasons(options: List<String>, selected: String?, onSelect: (String?) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val on = option == selected
            Row(
                Modifier.heightIn(min = 48.dp)
                    .background(if (on) TdahColors.AccentTint else Color.Transparent, RoundedCornerShape(24.dp))
                    .border(1.5.dp, if (on) TdahColors.Accent else TdahColors.Outline, RoundedCornerShape(24.dp))
                    .clickable { onSelect(if (on) null else option) }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (on) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = TdahColors.Accent)
                Text(option, style = TdahType.Body.copy(fontSize = TdahType.Secondary.fontSize.times(16f / 15f)))
            }
        }
    }
}

/**
 * Screen 2 of spec §7: drop anything, without sorting. Typed or dictated: dictation fills the same field, so the
 * words are read and corrected before sending. Only the text is sent; no audio is kept (spec §4).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CaptureSheet(onDismiss: () -> Unit, onSend: (String) -> Unit, note: String? = null) {
    val context = LocalContext.current
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(CaptureDraft()) }
    val voice = remember {
        VoiceRecognizer(context, onPartial = { draft = draft.heard(it) }, onResult = { draft = draft.finished(it) },
            onError = { draft = draft.failed(it) })
    }
    DisposableEffect(voice) { onDispose { voice.destroy() } }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) voice.start() else draft = draft.refused()
    }
    val dictate = {
        when {
            !voice.available -> draft = draft.unavailable()
            else -> {
                draft = draft.listen()
                val allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (allowed) voice.start() else askMic.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
    val listening = draft.dictation as? Dictation.Listening
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = TdahColors.Background) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Déposer", style = TdahType.Heading, modifier = Modifier.weight(1f))
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.Close, contentDescription = "Fermer", tint = TdahColors.Text)
                }
            }
            // Mock-up: a label that stays visible while typing, above a dark outlined field.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ce que tu as en tête", style = TdahType.Secondary.copy(fontWeight = FontWeight.Bold))
                OutlinedTextField(
                    value = draft.text, onValueChange = { draft = draft.edit(it) }, minLines = 4, textStyle = TdahType.Body,
                    shape = RoundedCornerShape(18.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = TdahColors.Deep,
                        unfocusedContainerColor = TdahColors.Deep, focusedBorderColor = TdahColors.Accent,
                        unfocusedBorderColor = TdahColors.Outline, cursorColor = TdahColors.Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (listening != null) Listening(listening.heard, onStop = voice::stop)
            else OutlinedButton(
                onClick = dictate, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.5.dp, TdahColors.Outline),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) {
                Icon(Icons.Outlined.Mic, null, tint = TdahColors.Text)
                Text("  Dicter", style = TdahType.BodyStrong)
            }
            (draft.dictation as? Dictation.Failed)?.let { failed ->
                Column(Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(14.dp)).padding(12.dp)) {
                    Text(failed.message, style = TdahType.Body)
                    if (failed.message == DictationText.MicRefused) TextButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    }) { Text("Ouvrir les réglages") }
                }
            }
            Text("Écris sans trier. L’agent décide s’il faut en faire quelque chose, et te le dit.", style = TdahType.Secondary)
            note?.let { Row(verticalAlignment = Alignment.CenterVertically) { WaitingChip() }; Text(it, style = TdahType.Body) }
            Text(DictationText.promise(voice.onDevice), style = TdahType.Secondary)
            Button(onClick = { onSend(draft.text) }, enabled = draft.text.isNotBlank() && listening == null,
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent),
                modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Envoyer", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent)) }
        }
    }
}

private val DraftSaver = Saver<CaptureDraft, String>(save = { it.text }, restore = { CaptureDraft(it) })

/** Mock-up "Déposer", Dicter: what is heard shows live; it reaches the field when dictation ends. */
@Composable
private fun Listening(heard: String, onStop: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(16.dp))
            .border(1.5.dp, TdahColors.Accent, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Mic, null, Modifier.size(20.dp), tint = TdahColors.Accent)
            Text("Écoute en cours", style = TdahType.BodyStrong)
        }
        if (heard.isNotBlank()) Text(heard, style = TdahType.Body)
        OutlinedButton(
            onClick = onStop, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.5.dp, TdahColors.Outline),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Icon(Icons.Outlined.Stop, null, tint = TdahColors.Text)
            Text("  Terminer la dictée", style = TdahType.BodyStrong)
        }
    }
}
