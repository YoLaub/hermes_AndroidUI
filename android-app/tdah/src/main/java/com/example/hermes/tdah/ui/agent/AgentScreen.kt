package com.example.hermes.tdah.ui.agent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hermes.tdah.agent.ChatState
import com.example.hermes.tdah.agent.InlineMarkdown
import com.example.hermes.tdah.agent.Line
import com.example.hermes.tdah.agent.Pending
import com.example.hermes.tdah.agent.Receipt
import com.example.hermes.tdah.agent.Receipts
import com.example.hermes.tdah.agent.Role
import com.example.hermes.tdah.agent.ToolLine
import com.example.hermes.tdah.offline.Banner
import com.example.hermes.tdah.ui.OfflineBanner
import com.example.hermes.tdah.ui.WaitingChip
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType

/** Screen 5 of spec §7: the conversation, questions with quick answers, approvals, receipts with Undo. */
@Composable
fun AgentScreen(
    state: ChatState,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
    onAnswer: (String) -> Unit,
    onApprove: (String, Boolean) -> Unit,
    onNewConversation: () -> Unit,
    onSettings: () -> Unit,
    onUndo: (String) -> Unit,
    onUnqueue: (Int) -> Unit,
    banner: Banner? = null,
    onRetry: () -> Unit = {},
    waiting: List<String> = emptyList(),
    onCapture: () -> Unit = {},
) {
    var draft by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val lastText = state.lines.lastOrNull()?.let { it.text.length + it.tools.size + it.receipts.size } ?: 0
    LaunchedEffect(state.lines.size, lastText, state.pending, state.queued.size) {
        if (state.lines.isNotEmpty()) list.animateScrollToItem(state.lines.size + state.queued.size)
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Agent", style = TdahType.PageTitle)
                Text(if (state.streaming) "L’agent travaille…" else "Il trie ce que tu déposes", style = TdahType.Secondary)
            }
            IconButton(onClick = onNewConversation) { Icon(Icons.Outlined.AddComment, "Nouvelle conversation", tint = TdahColors.Text) }
            IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Connexion", tint = TdahColors.Text) }
        }
        LazyColumn(
            state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.lines.isEmpty()) item {
                Text("Dépose ce que tu as en tête, ou pose une question. Exemple : « appeler le garage avant jeudi ».",
                    style = TdahType.Secondary)
            }
            itemsIndexed(state.lines) { index, line ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.showsBubble(index)) Bubble(line, live = state.showsTools(index))
                    line.receipts.forEach { ReceiptRow(it, onUndo) }
                }
            }
            itemsIndexed(state.queued) { index, text -> Queued(text) { onUnqueue(index) } }
            items(waiting.size) { index -> Waiting(waiting[index]) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (val pending = state.pending) {
                        is Pending.Question -> QuestionCard(pending, onAnswer)
                        is Pending.Approval -> ApprovalCard(pending, onApprove)
                        null -> Unit
                    }
                    state.error?.let {
                        Text("Problème : $it", style = TdahType.Secondary.copy(color = TdahColors.Text),
                            modifier = Modifier.fillMaxWidth().background(TdahColors.CoralTint, RoundedCornerShape(12.dp)).padding(12.dp))
                    }
                }
            }
        }
        banner?.let { Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { OfflineBanner(it.title, it.body, it.syncedAt, onRetry) } }
        Composer(draft, { draft = it }, streaming = state.streaming, canSend = banner == null, onCapture = onCapture,
            onStop = onStop, onSend = { onSend(draft); draft = "" })
    }
}

/** As in the Agent mock-up: Déposer (always reachable, spec §7), the field, then a neutral Envoyer or Arrêter. */
@Composable
private fun Composer(draft: String, onDraft: (String) -> Unit, streaming: Boolean, canSend: Boolean, onCapture: () -> Unit,
                     onStop: () -> Unit, onSend: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(TdahColors.Deep).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilledIconButton(onClick = onCapture, modifier = Modifier.size(48.dp), shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = TdahColors.Text, contentColor = TdahColors.Deep)) {
            Icon(Icons.Filled.Add, "Déposer")
        }
        TextField(
            value = draft, onValueChange = onDraft, maxLines = 5, textStyle = TdahType.Body.copy(fontSize = 16.sp),
            placeholder = { Text("Écrire à l’agent", style = TdahType.Body.copy(fontSize = 16.sp, color = TdahColors.TextSecondary)) },
            shape = RoundedCornerShape(24.dp),
            colors = TextFieldDefaults.colors(focusedContainerColor = TdahColors.Surface, unfocusedContainerColor = TdahColors.Surface,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = TdahColors.Accent),
            modifier = Modifier.weight(1f),
        )
        val colors = IconButtonDefaults.filledIconButtonColors(containerColor = TdahColors.Surface, contentColor = TdahColors.Text,
            disabledContainerColor = TdahColors.Surface, disabledContentColor = TdahColors.TextSecondary.copy(alpha = 0.5f))
        if (streaming && draft.isBlank()) {
            FilledIconButton(onClick = onStop, modifier = Modifier.size(48.dp), shape = CircleShape, colors = colors) {
                Icon(Icons.Filled.Stop, "Arrêter")
            }
        } else {
            FilledIconButton(onClick = onSend, enabled = draft.isNotBlank() && canSend,
                modifier = Modifier.size(48.dp), shape = CircleShape, colors = colors) {
                Icon(Icons.AutoMirrored.Filled.Send, "Envoyer")
            }
        }
    }
}

/** Bubbles of the Agent mock-up: the agent's under an « Agent » label, corners pointing to who speaks. */
@Composable
private fun Bubble(line: Line, live: Boolean) {
    if (line.role == Role.User) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.fillMaxWidth(0.88f), horizontalAlignment = Alignment.End) {
                Column(Modifier.background(TdahColors.AccentTint, RoundedCornerShape(18.dp, 18.dp, 6.dp, 18.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)) { Words(line.text) }
            }
        }
        return
    }
    AgentBubble {
        if (live) line.tools.forEach { ToolRow(it) }
        if (line.text.isNotEmpty()) Words(line.text)
        else if (live && line.tools.isEmpty()) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = TdahColors.Accent)
    }
}

@Composable
private fun AgentBubble(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(0.88f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Agent", style = TdahType.Secondary.copy(fontSize = 14.sp, lineHeight = 20.sp), modifier = Modifier.padding(start = 4.dp))
        Column(Modifier.background(TdahColors.Background, RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
private fun Words(text: String) {
    androidx.compose.foundation.text.selection.SelectionContainer { Text(styled(text), style = TdahType.Body) }
}

@Composable
private fun ToolRow(tool: ToolLine) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        when (tool.status) {
            ToolLine.Status.Running -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = TdahColors.Accent)
            ToolLine.Status.Done -> Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp), tint = TdahColors.Green)
            ToolLine.Status.Failed -> Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(16.dp), tint = TdahColors.Coral)
        }
        Text(ToolNames.label(tool.name), style = TdahType.Secondary)
    }
}

/** A receipt as in the Agent mock-up: the outcome in bold, the items below, and Annuler. */
@Composable
private fun ReceiptRow(receipt: Receipt, onUndo: (String) -> Unit) {
    val text = Receipts.describe(receipt.change)
    val struck = if (receipt.undone) TextDecoration.LineThrough else null
    Row(
        Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(18.dp)).padding(start = 16.dp, end = 6.dp)
            .heightIn(min = 60.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(24.dp), tint = if (receipt.undone) TdahColors.TextSecondary else TdahColors.Green)
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(text.title, style = TdahType.BodyStrong.copy(fontSize = 16.sp, lineHeight = 22.sp, textDecoration = struck))
            text.detail?.let { Text(it, style = TdahType.Secondary.copy(fontSize = 14.sp, lineHeight = 20.sp, textDecoration = struck)) }
        }
        if (receipt.undone) Text("Annulé", style = TdahType.Secondary, modifier = Modifier.padding(end = 10.dp))
        else TextButton(onClick = { onUndo(receipt.change.changeGroupId) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(18.dp), tint = TdahColors.Accent)
            Text("Annuler", color = TdahColors.Accent, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

/** A capture kept on the phone until the agent takes it (spec §9): it cannot be lost, so it has no Remove. */
@Composable
private fun Waiting(text: String) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text, style = TdahType.Body, modifier = Modifier.widthIn(max = 320.dp)
            .border(1.dp, TdahColors.Outline, RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp))
        WaitingChip()
    }
}

@Composable
private fun Queued(text: String, onRemove: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Row(Modifier.widthIn(max = 320.dp).border(1.dp, TdahColors.Outline, RoundedCornerShape(16.dp)).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("En attente : $text", style = TdahType.Secondary, modifier = Modifier.weight(1f, fill = false))
            IconButton(onClick = onRemove) { Icon(Icons.Outlined.Close, "Retirer", tint = TdahColors.TextSecondary) }
        }
    }
}

/** The agent's question as its own bubble, the quick replies as amber-outlined chips under it (Agent mock-up). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(question: Pending.Question, onAnswer: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AgentBubble { Words(question.question) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            question.options.forEach { option ->
                OutlinedButton(onClick = { onAnswer(option) }, shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.5.dp, TdahColors.Accent), modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(option, color = TdahColors.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun ApprovalCard(approval: Pending.Approval, onApprove: (String, Boolean) -> Unit) {
    Card {
        Text(Pending.Approval.TITLE, style = TdahType.BodyStrong)
        Text(approval.description, style = TdahType.Secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pending.Approval.choices.forEach { (label, approves) ->
                if (approves) Button(onClick = { onApprove(approval.id, approves) }, modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent)) { Text(label) }
                else OutlinedButton(onClick = { onApprove(approval.id, approves) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(label, color = TdahColors.Text)
                }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(TdahColors.Surface, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}

private fun styled(text: String): AnnotatedString = buildAnnotatedString {
    InlineMarkdown.parse(text).forEach { span ->
        when (span.style) {
            InlineMarkdown.Style.Plain -> append(span.text)
            InlineMarkdown.Style.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
            InlineMarkdown.Style.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(span.text) }
        }
    }
}
