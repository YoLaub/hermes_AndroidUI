package com.example.hermes.tdah.ui.now

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.hermes.tdah.NowState
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.capture.CaptureDraft
import com.example.hermes.tdah.capture.Dictation
import com.example.hermes.tdah.capture.DictationText
import com.example.hermes.tdah.capture.PhotoDrop
import com.example.hermes.tdah.capture.VoiceRecognizer
import com.example.hermes.tdah.data.Alternative
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.NextAction
import com.example.hermes.tdah.now.DayOption
import com.example.hermes.tdah.now.DueDays
import com.example.hermes.tdah.now.NextActionAsk
import com.example.hermes.tdah.now.OtherChoice
import com.example.hermes.tdah.now.Overload
import com.example.hermes.tdah.now.NowText
import com.example.hermes.tdah.now.Postpone
import com.example.hermes.tdah.offline.agentOffReason
import com.example.hermes.tdah.offline.banner
import com.example.hermes.tdah.offline.canTriage
import com.example.hermes.tdah.offline.canKeep
import com.example.hermes.tdah.now.NowToasts
import com.example.hermes.tdah.offline.GestureSend
import com.example.hermes.tdah.offline.QueuedGesture
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.ui.BottomOverlay
import com.example.hermes.tdah.ui.OfflineBanner
import com.example.hermes.tdah.ui.OfflineReason
import com.example.hermes.tdah.ui.WaitingChip
import com.example.hermes.tdah.ui.rememberOverlayTail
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
    onGroup: (Item) -> Unit,
    onUndo: () -> Unit,
    onDismissToast: () -> Unit,
    onCapture: () -> Unit,
    onAskAgent: (String) -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    waiting: Int = 0,
    onSeeAll: () -> Unit = {},
    onSetDue: (Item, LocalDate) -> Unit = { _, _ -> },
    onChoose: (Item) -> Unit = {},
    onTriageHold: (refused: Boolean) -> Unit = {},
    onTriageResume: () -> Unit = {},
    queued: List<QueuedGesture> = emptyList(),
    onDismissChanged: () -> Unit = {},
) {
    val today = remember { LocalDate.now() }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val tail = rememberOverlayTail()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Mock-up "Maintenant-vide": the empty state is centred in what the header and the overlay leave free.
        val emptyHeight = (maxHeight - HeaderHeight - tail.tail).coerceAtLeast(0.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Mock-up "Maintenant": the app's mark and the date only; the tab bar already says where you are.
            Row(Modifier.heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Mark()
                Text(NowText.today(today), style = TdahType.Secondary)
            }
            state.banner?.let { OfflineBanner(it.title, it.body, it.syncedAt, onRetry) }
            if (state.changed.isNotEmpty()) ChangedCard(state.changed, onDismissChanged)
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
                        next != null && next.kind == "triage" -> state.triageHeld?.let { held ->
                            HeldTriage(held, onTriageResume, onSeeAll)
                        } ?: TriageAction(next, state.agentOffReason, onSeeAll, onPostpone = { onTriageHold(false) },
                            onRefuse = { onTriageHold(true) }) {
                            onAskAgent("On trie ensemble ce qui attend ?")
                        }
                        next != null && item != null -> ActionCard(next, item, today,
                            canTriage = state.canTriage && queued.none { it.itemId == item.id },
                            canKeep = state.canKeep(item, queued.any { it.itemId == item.id }),
                            waiting = queued.firstOrNull { it.itemId == item.id },
                            askOff = state.agentOffReason, offline = state.offline,
                            onDone = { onDone(item) }, onPostpone = { sheet = Sheet.Postpone(item) },
                            onAbandon = { sheet = Sheet.Abandon(item) },
                            onDelegate = { sheet = Sheet.Delegate(item) },
                            onGroup = { onGroup(item) }, onPrecise = { sheet = Sheet.Precise(item) },
                            onOther = {
                                when (val other = OtherChoice.of(next)) {
                                    is OtherChoice.Sheet -> sheet = Sheet.Other(other.alternatives)
                                    OtherChoice.AskAgent -> onAskAgent(OtherChoice.ASK)
                                }
                            })
                        state.stillToDo -> NotChosen(state.agentOffReason) { onAskAgent(NextActionAsk.REQUEST) }
                        home.toTriage == 0 -> Empty(emptyHeight)
                    }
                }
            }
            Spacer(Modifier.height(tail.tail))
        }
        BottomOverlay(NowToasts.shown(state.toast, state.offline), waiting, tail, onUndo, onDismissToast, onCapture)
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
        is Sheet.Other -> OtherSheet(open.alternatives, onDismiss = { sheet = null }) { item ->
            onChoose(item); sheet = null
        }
        is Sheet.Precise -> PreciseSheet(DueDays.options(open.item.dueHint, today), today, onDismiss = { sheet = null }) { day ->
            onSetDue(open.item, day); sheet = null
        }
        null -> Unit
    }
}

private sealed interface Sheet {
    data class Postpone(val item: Item) : Sheet
    data class Abandon(val item: Item) : Sheet
    data class Delegate(val item: Item) : Sheet
    data class Precise(val item: Item) : Sheet
    data class Other(val alternatives: List<Alternative>) : Sheet
}

@Composable
private fun ActionCard(
    next: NextAction, item: Item, today: LocalDate, canTriage: Boolean, canKeep: Boolean, waiting: QueuedGesture?,
    askOff: String?, offline: Boolean,
    onDone: () -> Unit, onPostpone: () -> Unit, onAbandon: () -> Unit, onGroup: () -> Unit, onOther: () -> Unit,
    onDelegate: () -> Unit, onPrecise: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NextLabel()
        Column(
            Modifier.fillMaxWidth().background(TdahColors.Card, CardShape).padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // A date is not a state: plain icon and words, no pill (board rule, mock-up "Maintenant").
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(if (item.dueUncertain) Icons.AutoMirrored.Outlined.HelpOutline else Icons.Outlined.CalendarToday, null,
                    Modifier.size(18.dp), tint = TdahColors.TextSecondary)
                Text(NowText.due(item, today), style = TdahType.Secondary)
                NowText.duration(item)?.let { minutes ->
                    Spacer(Modifier.size(8.dp))
                    Icon(Icons.Outlined.Timer, null, Modifier.size(18.dp), tint = TdahColors.TextSecondary)
                    Text(minutes, style = TdahType.Secondary)
                }
            }
            Text(item.title, style = TdahType.Action)
            Box(Modifier.fillMaxWidth().height(1.dp).background(TdahColors.Rule))
            Text(next.reason, style = TdahType.Body.copy(color = TdahColors.TextSecondary))
            if (item.dueUncertain && !item.dueHint.isNullOrBlank()) YourWords(item.dueHint)
            // Spec §12.4: a gesture kept on the phone is said as waiting, never as done.
            waiting?.let {
                WaitingChip()
                Text(GestureSend.waiting(it.state), style = TdahType.Secondary)
            }
            Button(
                onClick = onDone, enabled = canKeep, shape = RoundedCornerShape(20.dp),
                colors = accentColors(),
                modifier = Modifier.fillMaxWidth().height(60.dp),
            ) {
                Icon(Icons.Outlined.Check, null)
                Text("  Faire", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent))
            }
            // Screen 8: an uncertain date can be made firm by the person, never by the app on its own.
            if (item.dueUncertain) OutlinedButton(
                onClick = onPrecise, enabled = canTriage, shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.5.dp, TdahColors.Outline),
                modifier = Modifier.fillMaxWidth().height(52.dp).alpha(if (canTriage) 1f else 0.5f),
            ) {
                Icon(Icons.Outlined.EditCalendar, null, tint = TdahColors.Text)
                Text("  Préciser la date", style = TdahType.BodyStrong)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Gesture("Déléguer", Icons.Outlined.Send, canTriage, onDelegate, Modifier.weight(1f))
            Gesture("Reporter", Icons.Outlined.Schedule, canKeep, onPostpone, Modifier.weight(1f))
        }
        // Four gestures in a 2×2 grid, in the mock-up's order, so every label fits on one line.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Regrouper asks the agent: off with it, like "En choisir une autre".
            Gesture("Regrouper", Icons.Outlined.Workspaces, askOff == null, onGroup, Modifier.weight(1f))
            Gesture("Abandonner", Icons.Outlined.RemoveCircleOutline, canKeep, onAbandon, Modifier.weight(1f))
        }
        if (offline) OfflineReason(GestureSend.OFFLINE)
        // Stored alternatives only need the relay; without them the agent is asked (spec §12.4).
        val otherOn = if (next.alternatives.isNotEmpty()) canTriage else askOff == null
        OutlinedButton(
            onClick = onOther, enabled = otherOn, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, TdahColors.Outline),
            modifier = Modifier.fillMaxWidth().height(52.dp).alpha(if (otherOn) 1f else 0.5f),
        ) {
            Icon(Icons.Outlined.SwapHoriz, null, tint = TdahColors.Text)
            Text("  En choisir une autre", style = TdahType.Label.copy(fontSize = TdahType.Body.fontSize))
        }
        if (askOff != null && !offline && !otherOn) OfflineReason(askOff)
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

/** Mock-up "Maintenant", above the card. */
@Composable
private fun NextLabel() {
    Text("Prochaine action", style = TdahType.Secondary.copy(fontWeight = FontWeight.Bold), modifier = Modifier.padding(horizontal = 4.dp))
}

private val CardShape = RoundedCornerShape(28.dp)

/** The header row (36) and the screen's top and bottom padding (16 each) plus one gap (16). */
private val HeaderHeight = 84.dp

/** Mock-up "Maintenant-date-floue": the person's own words for an uncertain date, in a dashed frame. */
@Composable
private fun YourWords(hint: String) {
    val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 9f))
    Column(
        Modifier.fillMaxWidth().drawBehind {
            val stroke = 1.5.dp.toPx()
            drawRoundRect(TdahColors.TextSecondary, topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke), cornerRadius = CornerRadius(18.dp.toPx()),
                style = Stroke(width = stroke, pathEffect = dash))
        }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("Tes mots", style = TdahType.Secondary.copy(fontSize = 14.sp, lineHeight = 20.sp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.AutoMirrored.Outlined.HelpOutline, null, Modifier.size(22.dp), tint = TdahColors.TextSecondary)
            Text("« $hint »", style = TdahType.BodyStrong.copy(fontSize = 19.sp))
        }
        Text("Je n’ai pas choisi de jour à ta place.", style = TdahType.Secondary)
    }
}

/** The app's mark of the mock-up header: a dark disc and the amber dot. */
@Composable
private fun Mark() {
    Canvas(Modifier.size(28.dp)) {
        val u = size.width / 28f
        drawCircle(TdahColors.Surface, radius = 11 * u, center = Offset(13 * u, 14 * u))
        drawCircle(TdahColors.Accent, radius = 4 * u, center = Offset(19.5f * u, 19.5f * u))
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
private fun TriageAction(next: NextAction, off: String?, onSeeAll: () -> Unit, onPostpone: () -> Unit,
                         onRefuse: () -> Unit, onTriage: () -> Unit) {
    val enabled = off == null
    NextLabel()
    Column(
        Modifier.fillMaxWidth().background(TdahColors.Card, CardShape).padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Trier avec l’agent", style = TdahType.Action)
        Text(next.reason, style = TdahType.Body.copy(color = TdahColors.TextSecondary))
        Text("Rien n’est perdu : tu peux annuler, et refuser laisse tout comme avant.", style = TdahType.Secondary)
        Button(onClick = onTriage, enabled = enabled, shape = RoundedCornerShape(20.dp),
            colors = accentColors(),
            modifier = Modifier.fillMaxWidth().height(60.dp)) {
            Text("Trier ensemble", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent))
        }
        off?.let { OfflineReason(it) }
        // Screen 9: kept on the phone only, no item changes, so both work offline too.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onPostpone, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.5.dp, TdahColors.Outline),
                modifier = Modifier.weight(1f).height(52.dp)) {
                Icon(Icons.Outlined.Schedule, null, tint = TdahColors.Text)
                Text("  Reporter", style = TdahType.BodyStrong)
            }
            OutlinedButton(onClick = onRefuse, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.5.dp, TdahColors.Outline),
                modifier = Modifier.weight(1f).height(52.dp)) {
                Icon(Icons.Outlined.Close, null, tint = TdahColors.Text)
                Text("  Refuser", style = TdahType.BodyStrong)
            }
        }
        // Mock-up « Voir les N éléments »: the relay gives no count of what weighs, so no number (T-03 decides it).
        TextButton(onClick = onSeeAll, modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp)) {
            Text("Voir tous les éléments", style = TdahType.BodyStrong.copy(color = TdahColors.Accent))
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.padding(start = 6.dp).size(20.dp),
                tint = TdahColors.Accent)
        }
    }
}

/** Spec §12.4: a kept gesture the relay did not apply, because its item changed since it was read. */
@Composable
private fun ChangedCard(titles: List<String>, onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Info, null, Modifier.size(20.dp), tint = TdahColors.TextSecondary)
            Text(GestureSend.CHANGED, style = TdahType.BodyStrong, modifier = Modifier.weight(1f))
        }
        titles.forEach { Text(it, style = TdahType.Secondary) }
        TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("OK") }
    }
}

/** The overload card held by the person: what stands in its place, and a way back. */
@Composable
private fun HeldTriage(held: Overload.Held, onResume: () -> Unit, onSeeAll: () -> Unit) {
    NextLabel()
    Column(
        Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (held == Overload.Held.Postponed) Icons.Outlined.Schedule else Icons.Outlined.Close, null,
                Modifier.size(20.dp), tint = TdahColors.TextSecondary)
            Text(Overload.line(held), style = TdahType.Body, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onResume, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Reprendre le tri", style = TdahType.BodyStrong.copy(color = TdahColors.Accent))
            }
            TextButton(onClick = onSeeAll, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Voir tous les éléments", style = TdahType.BodyStrong.copy(color = TdahColors.Accent))
            }
        }
    }
}

/** No next action, but open items remain: say the agent has not chosen yet, never "nothing to do". */
@Composable
private fun NotChosen(off: String?, onAsk: () -> Unit) {
    val enabled = off == null
    NextLabel()
    Column(
        Modifier.fillMaxWidth().background(TdahColors.Card, CardShape).padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
private fun Empty(height: Dp) {
    Column(Modifier.fillMaxWidth().heightIn(min = height).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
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
    Column(Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text, style = TdahType.Body)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (problem == Problem.Network) TextButton(onClick = onRetry) { Text("Réessayer") }
            TextButton(onClick = onSettings) { Text("Connexion") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PostponeSheet(onDismiss: () -> Unit, onPick: (Postpone, String?) -> Unit) {
    var reason by remember { mutableStateOf<String?>(null) }
    TdahSheet(onDismiss) {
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
    TdahSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Abandonner cette action ?", style = TdahType.Heading)
            Text("Elle reste visible dans l’historique : Vue d’ensemble, Abandonnés.", style = TdahType.Secondary)
            Text("Une raison ? (facultatif)", style = TdahType.Label.copy(color = TdahColors.TextSecondary))
            Reasons(NowText.DropReasons, reason) { reason = it }
            // Neutral, not coral: the board keeps coral for blocked or failed, and abandoning is neither.
            Button(onClick = { onConfirm(reason) }, shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Surface, contentColor = TdahColors.Text),
                modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Icon(Icons.Outlined.RemoveCircleOutline, null, Modifier.size(22.dp), tint = TdahColors.Text)
                Text("  Abandonner", style = TdahType.BodyStrong)
            }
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
    TdahSheet(onDismiss) {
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
                colors = accentColors(),
                modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Déléguer", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent)) }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Finalement non") }
        }
    }
}

/** Mock-up « Maintenant », « En choisir une autre »: the alternatives the agent keeps, each with its reason. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OtherSheet(alternatives: List<Alternative>, onDismiss: () -> Unit, onPick: (Item) -> Unit) {
    TdahSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("En choisir une autre", style = TdahType.Heading)
            Text("L’agent les garde au chaud, rien ne se perd.", style = TdahType.Secondary)
            alternatives.forEach { alternative ->
                Column(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).background(TdahColors.Surface, RoundedCornerShape(16.dp))
                        .clickable { onPick(alternative.item) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(alternative.item.title, style = TdahType.BodyStrong)
                    Text(alternative.reason, style = TdahType.Secondary)
                }
            }
        }
    }
}

/**
 * Screen 8, « Préciser la date »: today, tomorrow, the days of the person's own words, any other day from a picker, or
 * leave the date open (nothing written).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PreciseSheet(options: List<DayOption>, today: LocalDate, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    TdahSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Préciser la date", style = TdahType.Heading)
            Text("Choisis un jour. Rien n’est fixé sans toi.", style = TdahType.Secondary)
            options.forEach { option ->
                DayRow(option.label, option.sub) { onPick(option.day) }
            }
            DayRow("Un autre jour", null) { picking = true }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Laisser la date ouverte")
            }
        }
    }
    if (picking) {
        val picker = rememberDatePickerState(selectableDates = remember(today) {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = DueDays.pickable(utcTimeMillis, today)
            }
        })
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = { picker.selectedDateMillis?.let { onPick(DueDays.picked(it)) }; picking = false },
                    enabled = picker.selectedDateMillis != null, modifier = Modifier.heightIn(min = 48.dp)) { Text("Choisir") }
            },
            dismissButton = {
                TextButton(onClick = { picking = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Finalement non") }
            },
        ) { DatePicker(picker) }
    }
}

@Composable
private fun DayRow(label: String, sub: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(TdahColors.Surface, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.CalendarToday, null, Modifier.size(20.dp), tint = TdahColors.TextSecondary)
        Column(Modifier.weight(1f)) {
            Text(label, style = TdahType.BodyStrong)
            sub?.let { Text(it, style = TdahType.Secondary) }
        }
    }
}

/**
 * Every sheet opens fully expanded. Half-open is the default: a sheet taller than half the screen (Déléguer, with its
 * field and two rows of reasons) then rests at mid-height with its last row, « Finalement non », pushed under the
 * gesture bar (#65 X6, `deleg1.png`: the sheet's top sits exactly at half the screen height).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TdahSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = TdahColors.Card, content = content)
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
fun CaptureSheet(
    onDismiss: () -> Unit,
    onSend: (String) -> Unit,
    note: String? = null,
    onPhoto: (Uri, String) -> Unit = { _, _ -> },
    newPhotoUri: (() -> Uri)? = null,
) {
    val context = LocalContext.current
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(CaptureDraft()) }
    // Issue #61: one photo per drop, sent with the words of the field. Only when the agent and the relay are reachable.
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) }
    var shooting by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        if (taken) photo = shooting
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picked ->
        if (picked != null) photo = picked
    }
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
    TdahSheet(onDismiss) {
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
            if (newPhotoUri != null) PhotoRow(
                photo = photo, enabled = note == null && listening == null,
                onCamera = { shooting = newPhotoUri().also { camera.launch(it) } },
                onGallery = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onRemove = { photo = null },
            )
            Text(draft.note(voice.onDevice), style = TdahType.Secondary)
            note?.let { Row(verticalAlignment = Alignment.CenterVertically) { WaitingChip() }; Text(it, style = TdahType.Body) }
            val chosen = photo?.takeIf { note == null }
            Button(onClick = { if (chosen != null) onPhoto(chosen, draft.text) else onSend(draft.text) },
                enabled = (draft.text.isNotBlank() || chosen != null) && listening == null,
                shape = RoundedCornerShape(18.dp),
                colors = accentColors(),
                modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Envoyer", style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent)) }
        }
    }
}

/** Issue #61: take a photo or pick one; once chosen it is named, with Retirer. Out of reach, it says why not. */
@Composable
private fun PhotoRow(photo: Uri?, enabled: Boolean, onCamera: () -> Unit, onGallery: () -> Unit, onRemove: () -> Unit) {
    when {
        photo != null && enabled -> Row(
            Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(14.dp)).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Image, null, Modifier.size(20.dp), tint = TdahColors.Accent)
            Text("  Photo prête, envoyée avec tes mots", style = TdahType.Body, modifier = Modifier.weight(1f))
            TextButton(onClick = onRemove, modifier = Modifier.heightIn(min = 48.dp)) { Text("Retirer") }
        }
        enabled -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onCamera, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.5.dp, TdahColors.Outline),
                modifier = Modifier.weight(1f).height(56.dp)) {
                Icon(Icons.Outlined.PhotoCamera, null, tint = TdahColors.Text)
                Text("  Photo", style = TdahType.BodyStrong)
            }
            OutlinedButton(onClick = onGallery, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.5.dp, TdahColors.Outline),
                modifier = Modifier.weight(1f).height(56.dp)) {
                Icon(Icons.Outlined.Image, null, tint = TdahColors.Text)
                Text("  Galerie", style = TdahType.BodyStrong)
            }
        }
        else -> Text(PhotoDrop.NEEDS_NETWORK, style = TdahType.Secondary)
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
