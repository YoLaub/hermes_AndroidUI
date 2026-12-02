package com.example.hermes.budget.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.FilledIconButton
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.hermes.budget.R
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.example.hermes.budget.agent.ChatState
import com.example.hermes.budget.agent.InlineMarkdown
import com.example.hermes.budget.agent.Line
import com.example.hermes.budget.agent.Pending
import com.example.hermes.budget.agent.Receipt
import com.example.hermes.budget.agent.Receipts
import com.example.hermes.budget.overview.PendingValidation
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextDecoration
import com.example.hermes.budget.agent.Role
import com.example.hermes.budget.agent.ToolLine
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

/** Tab 5 of spec §7: the conversation with Mario, the only place where financial data is written. */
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
    onConfirm: (String) -> Unit,
    onReject: (String) -> Unit,
    onAttach: (Uri) -> Unit,
    onDetach: (String) -> Unit,
    newPhotoUri: () -> Uri,
    onUnqueue: (Int) -> Unit,
) {
    var photo by rememberSaveable { mutableStateOf<Uri?>(null) } // survives the activity being recreated behind the camera
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        photo?.takeIf { taken }?.let(onAttach)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onAttach) }
    var draft by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val lastText = state.lines.lastOrNull()?.let { it.text.length + it.tools.size } ?: 0
    LaunchedEffect(state.lines.size, lastText, state.pending, state.queued.size) {
        // The last item: the queued messages and validations come after the lines.
        if (state.lines.isNotEmpty()) list.animateScrollToItem(state.lines.size + state.queued.size + state.validations.size)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.agent_title), style = BudgetType.PageTitle)
                Text(stringResource(if (state.streaming) R.string.agent_working else R.string.agent_subtitle), style = BudgetType.Small)
            }
            IconButton(onClick = onNewConversation) {
                Icon(Icons.Outlined.AddComment, stringResource(R.string.agent_new_conversation))
            }
            IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, stringResource(R.string.agent_settings)) }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.lines.isEmpty()) item { Text(stringResource(R.string.agent_empty), style = BudgetType.Secondary) }
            itemsIndexed(state.lines) { index, line ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (line.text.isNotEmpty() || line.tools.isNotEmpty() || line.receipts.isEmpty()) {
                        Bubble(line, typing = state.streaming && index == state.lines.lastIndex)
                    }
                    line.receipts.forEach { ReceiptRow(it, onUndo) }
                }
            }
            itemsIndexed(state.queued) { index, queued -> QueuedBubble(queued, onRemove = { onUnqueue(index) }) }
            items(state.validations, key = { it.id }) { ValidationCard(it, onConfirm, onReject) }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (val pending = state.pending) {
                        is Pending.Question -> QuestionCard(pending, onAnswer)
                        is Pending.Approval -> ApprovalCard(pending, onApprove)
                        null -> Unit
                    }
                    state.error?.let { ErrorBanner(it) }
                }
            }
        }
        if (state.attachments.isNotEmpty() || state.uploading) Attachments(state, onDetach)
        Composer(draft, { draft = it }, streaming = state.streaming, canSend = !state.uploading &&
            (draft.isNotBlank() || state.attachments.isNotEmpty()), onSend = {
            onSend(draft)
            draft = ""
        }, onStop = onStop, onPhoto = {
            photo = newPhotoUri().also { camera.launch(it) }
        }, onPick = { picker.launch(PICKABLE) })
    }
}

/** What the file picker offers: receipt images and bank statements (CSV is often typed as Excel or plain text). */
private val PICKABLE = arrayOf("image/*", "application/pdf", "text/csv", "text/comma-separated-values",
    "application/vnd.ms-excel", "text/plain")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Attachments(state: ChatState, onDetach: (String) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().background(BudgetColors.Surface).padding(start = 12.dp, end = 12.dp, top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        state.attachments.forEach { file ->
            Row(
                Modifier.background(BudgetColors.Background, RoundedCornerShape(999.dp)).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(file.filename, style = BudgetType.Small.copy(color = BudgetColors.Text), maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
                IconButton(onClick = { onDetach(file.path) }) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.agent_detach, file.filename), Modifier.size(16.dp))
                }
            }
        }
        if (state.uploading) {
            CircularProgressIndicator(Modifier.padding(12.dp).size(18.dp), strokeWidth = 2.dp, color = BudgetColors.Accent)
        }
    }
}

@Composable
private fun Bubble(line: Line, typing: Boolean) {
    val mine = line.role == Role.User
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 320.dp)
                .background(if (mine) BudgetColors.Accent else BudgetColors.Surface, RoundedCornerShape(12.dp))
                .then(if (mine) Modifier else Modifier.border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp)))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            line.tools.forEach { ToolRow(it) }
            line.files.forEach { name ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.AttachFile, null, Modifier.size(16.dp), tint = BudgetColors.Surface)
                    Text(name, style = BudgetType.Small.copy(color = BudgetColors.Surface))
                }
            }
            if (line.text.isNotEmpty()) {
                // Long press selects: "Copier" or "Tout sélectionner" (Android's own text menu).
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(styled(line.text), style = BudgetType.Body.copy(color = if (mine) BudgetColors.Surface else BudgetColors.Text))
                }
            } else if (typing && line.tools.isEmpty()) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = BudgetColors.Accent)
            }
        }
    }
}

/** A message waiting for Mario to finish: the user's side, faded, with its files and a way to take it back. */
@Composable
private fun QueuedBubble(queued: com.example.hermes.budget.agent.Queued, onRemove: () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier.widthIn(max = 320.dp).border(1.dp, BudgetColors.Accent, RoundedCornerShape(12.dp))
                .padding(start = 14.dp, top = 6.dp, bottom = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.agent_queued), style = BudgetType.Small, modifier = Modifier.weight(1f, fill = false))
                IconButton(onClick = onRemove) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.agent_unqueue), Modifier.size(16.dp))
                }
            }
            queued.attachments.forEach { file ->
                Text(file.filename, style = BudgetType.Small.copy(color = BudgetColors.Text), modifier = Modifier.padding(end = 14.dp))
            }
            if (queued.text.isNotEmpty()) {
                Text(queued.text, style = BudgetType.Body, modifier = Modifier.padding(end = 14.dp))
            }
        }
    }
}

@Composable
private fun ReceiptRow(receipt: Receipt, onUndo: (String) -> Unit) {
    Row(
        Modifier.widthIn(max = 340.dp).background(BudgetColors.Surface, RoundedCornerShape(10.dp))
            .border(1.dp, BudgetColors.Rule, RoundedCornerShape(10.dp)).padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp),
            tint = if (receipt.undone) BudgetColors.TextSecondary else BudgetColors.Positive)
        Text(
            Receipts.describe(receipt.group),
            style = BudgetType.Small.copy(color = BudgetColors.Text,
                textDecoration = if (receipt.undone) TextDecoration.LineThrough else null),
            modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp, vertical = 12.dp),
        )
        if (receipt.undone) {
            Text(stringResource(R.string.receipt_undone), style = BudgetType.Small, modifier = Modifier.padding(end = 10.dp))
        } else {
            TextButton(onClick = { onUndo(receipt.changeGroupId) }, modifier = Modifier.heightIn(min = 44.dp)) {
                Text(stringResource(R.string.receipt_undo))
            }
        }
    }
}

@Composable
private fun ValidationCard(validation: PendingValidation, onConfirm: (String) -> Unit, onReject: (String) -> Unit) {
    Card {
        Text(stringResource(R.string.validation_title, ToolNames.label(validation.tool)), style = BudgetType.BodyStrong)
        Text(Receipts.impact(validation.impact), style = BudgetType.Body)
        Text(stringResource(R.string.validation_expires, validation.expiresAt.substring(11, 16)), style = BudgetType.Small)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onConfirm(validation.id) }, shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.validation_confirm)) }
            OutlinedButton(onClick = { onReject(validation.id) }, shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.validation_reject)) }
        }
    }
}

@Composable
private fun ToolRow(tool: ToolLine) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        when (tool.status) {
            ToolLine.Status.Running -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = BudgetColors.Accent)
            ToolLine.Status.Done -> Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp), tint = BudgetColors.Positive)
            ToolLine.Status.Failed, ToolLine.Status.Refused -> Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(16.dp), tint = BudgetColors.Negative)
            ToolLine.Status.Waiting -> Icon(Icons.Outlined.HourglassEmpty, null, Modifier.size(16.dp), tint = BudgetColors.Warning)
        }
        Text(ToolNames.label(tool.name), style = BudgetType.Small)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(question: Pending.Question, onAnswer: (String) -> Unit) {
    Card {
        Text(question.question, style = BudgetType.BodyStrong)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            question.options.forEach { option ->
                OutlinedButton(onClick = { onAnswer(option) }, shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.heightIn(min = 44.dp)) { Text(option) }
            }
        }
    }
}

@Composable
private fun ApprovalCard(approval: Pending.Approval, onApprove: (String, Boolean) -> Unit) {
    Card {
        Text(stringResource(R.string.agent_approval), style = BudgetType.BodyStrong)
        Text(approval.description, style = BudgetType.Secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onApprove(approval.id, true) }, shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.agent_allow)) }
            OutlinedButton(onClick = { onApprove(approval.id, false) }, shape = RoundedCornerShape(10.dp),
                modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.agent_deny)) }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(BudgetColors.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun ErrorBanner(message: String) {
    Text(
        stringResource(R.string.agent_error, message),
        style = BudgetType.Secondary.copy(color = BudgetColors.WarningText),
        modifier = Modifier.fillMaxWidth().background(BudgetColors.WarningBackground, RoundedCornerShape(10.dp))
            .padding(12.dp),
    )
}

@Composable
private fun Composer(
    draft: String, onDraft: (String) -> Unit, streaming: Boolean, canSend: Boolean,
    onSend: () -> Unit, onStop: () -> Unit, onPhoto: () -> Unit, onPick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(BudgetColors.Surface).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconButton(onClick = onPhoto) {
            Icon(Icons.Outlined.PhotoCamera, stringResource(R.string.agent_photo))
        }
        IconButton(onClick = onPick) {
            Icon(Icons.Outlined.AttachFile, stringResource(R.string.agent_attach))
        }
        TextField(
            value = draft,
            onValueChange = onDraft,
            placeholder = { Text(stringResource(R.string.agent_placeholder), style = BudgetType.Body.copy(color = BudgetColors.TextSecondary)) },
            textStyle = BudgetType.Body,
            maxLines = 5,
            shape = RoundedCornerShape(10.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = BudgetColors.Background, unfocusedContainerColor = BudgetColors.Background,
                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
            ),
            modifier = Modifier.weight(1f),
        )
        if (streaming && !canSend) {
            FilledIconButton(onClick = onStop, modifier = Modifier.size(48.dp), shape = CircleShape) {
                Icon(Icons.Filled.Stop, stringResource(R.string.agent_stop))
            }
        } else {
            FilledIconButton(onClick = onSend, enabled = canSend, modifier = Modifier.padding(start = 6.dp).size(48.dp), shape = CircleShape) {
                Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.agent_send))
            }
        }
    }
    Spacer(Modifier.size(0.dp))
}

/** Mario's inline Markdown as styled text: bold, and code in a monospace face. */
private fun styled(text: String): AnnotatedString = buildAnnotatedString {
    InlineMarkdown.parse(text).forEach { span ->
        when (span.style) {
            InlineMarkdown.Style.Plain -> append(span.text)
            InlineMarkdown.Style.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(span.text) }
            InlineMarkdown.Style.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(span.text) }
        }
    }
}
