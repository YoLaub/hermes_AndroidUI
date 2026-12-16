package com.example.hermes.tdah.ui.mission

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.agent.InlineMarkdown
import com.example.hermes.tdah.mission.AppointmentCopy
import com.example.hermes.tdah.mission.AppointmentRow
import com.example.hermes.tdah.mission.AuthorisationRow
import com.example.hermes.tdah.mission.CreatedRow
import com.example.hermes.tdah.mission.DetailState
import com.example.hermes.tdah.mission.DocumentMarkdown
import com.example.hermes.tdah.mission.MissionDetail
import com.example.hermes.tdah.mission.MissionView
import com.example.hermes.tdah.mission.Opened
import com.example.hermes.tdah.mission.PendingRow
import com.example.hermes.tdah.mission.PhoneSide
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.overview.Projects
import com.example.hermes.tdah.ui.OfflineBanner
import com.example.hermes.tdah.ui.OfflineReason
import com.example.hermes.tdah.ui.ToastBar
import com.example.hermes.tdah.ui.inlineText
import com.example.hermes.tdah.ui.overview.missionLooks
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType

/** The person's gestures on the detail screen; each goes to the relay, never faked. */
class DetailActions(
    val onBack: () -> Unit, val onRetry: () -> Unit, val onOpenMission: (String) -> Unit,
    val onGrant: (String) -> Unit, val onRevoke: (AuthorisationRow) -> Unit, val onVerify: (Boolean) -> Unit,
    val onConfirm: (String) -> Unit, val onReject: (String) -> Unit, val onUndo: () -> Unit, val onDismissToast: () -> Unit,
    val onValidateAppointment: (String) -> Unit = {}, val onCancelAppointment: (String) -> Unit = {},
    val onCalendarPermission: (Boolean) -> Unit = {},
)

/** Screen 4 of spec §7 (mock-up `Projet`): a digital project with its missions, or one mission. */
@Composable
fun DetailScreen(state: DetailState, actions: DetailActions) {
    // « Valider » or « Annuler » on an appointment waits on Android's calendar permission (spec §7 note: both needed).
    val askCalendar = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        actions.onCalendarPermission(result.isNotEmpty() && result.values.all { it })
    }
    LaunchedEffect(state.calendarAsk) {
        if (state.calendarAsk != null) {
            askCalendar.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
        }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = actions.onBack, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Retour", tint = TdahColors.Text)
                    }
                    Text("Vue d’ensemble", style = TdahType.Secondary)
                }
            }
            if (state.offline) item {
                OfflineBanner(OfflineText.OVERVIEW_TITLE, OfflineText.OVERVIEW_BODY, state.syncedAt, actions.onRetry)
            }
            val mission = state.mission
            val project = state.project
            when {
                state.loading -> item { CircularProgressIndicator(color = TdahColors.Accent) }
                state.refusal != null -> item { Text(state.refusal, style = TdahType.Body) }
                state.problem != null -> item {
                    Column {
                        Text(if (state.problem == Problem.Network) "Le relais ne répond pas. Rien n’est perdu."
                            else "Il manque un jeton valide pour lire ce projet.", style = TdahType.Body)
                        if (state.problem == Problem.Network) TextButton(onClick = actions.onRetry) { Text("Réessayer") }
                    }
                }
                state.opened is Opened.Mission && mission != null ->
                    missionItems(MissionDetail.of(mission, state.open, state.offline,
                        PhoneSide(calendarName = state.calendarName, local = state.appointments)),
                        project?.title, state.canWrite, actions)
                state.opened is Opened.Project && project != null -> projectItems(state, actions)
            }
        }
        state.toast?.let { toast ->
            Box(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                ToastBar(toast, actions.onUndo, actions.onDismissToast)
            }
        }
    }
}

private fun LazyListScope.projectItems(state: DetailState, actions: DetailActions) {
    val project = state.project ?: return
    val row = Projects.of(listOf(project), state.offline).single()
    item { Text(project.title, style = TdahType.Heading) }
    item { Text(row.detail, style = TdahType.Secondary) }
    if (project.outcome.isNotBlank()) item { Block("Résultat attendu", project.outcome) }
    if (project.limits.isNotBlank()) item { Block("Limites", project.limits) }
    item { SectionTitle("Missions") }
    if (row.missions.isEmpty()) item { Text("Aucune mission pour l’instant.", style = TdahType.Secondary) }
    items(row.missions, key = { "m-${it.id}" }) { mission ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).background(TdahColors.Card, RoundedCornerShape(16.dp))
                .clickable(role = Role.Button) { actions.onOpenMission(mission.id) }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(mission.goal, style = TdahType.Body)
                StatusChip(mission.status, mission.chip)
                mission.detail?.let { Text(it, style = TdahType.Secondary) }
            }
            Icon(Icons.Outlined.ChevronRight, null, tint = TdahColors.TextSecondary)
        }
    }
}

private fun LazyListScope.missionItems(view: MissionView, projectTitle: String?, canWrite: Boolean,
                                       actions: DetailActions) {
    item { Text("Mission confiée à l’agent", style = TdahType.Label.copy(color = TdahColors.TextSecondary)) }
    item { Text(projectTitle ?: view.goal, style = TdahType.Heading) }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusChip(view.status, view.chip)
            view.reason?.let { Text(it, style = TdahType.Body) }
        }
    }
    if (view.calendarBlocked) item { CalendarAccess(canWrite, view.offReason, actions) }
    if (view.pending.isNotEmpty() || view.appointments.isNotEmpty()) {
        item { SectionTitle("L’agent te demande") }
        items(view.appointments, key = { "r-${it.id}" }) { Appointment(it, canWrite, view.offReason, actions) }
        items(view.pending, key = { "c-${it.id}" }) { Proposal(it, canWrite, view.offReason, actions) }
    }
    items(view.created, key = { "k-${it.id}" }) { Created(it, canWrite, actions) }
    item { Block("But", view.goal) }
    if (view.limits.isNotBlank()) item { Block("Limites", view.limits) }
    item { SectionTitle("Autorisations") }
    items(view.authorisations, key = { "a-${it.key}" }) { Grant(it, canWrite, actions) }
    view.offReason?.let { item { OfflineReason(it) } }
    view.result?.let { item { Block("Résultat", it) } }
    if (view.showVerify) item { Verify(view.verified, view.canVerify && canWrite, actions.onVerify) }
    view.document?.let { text ->
        item { SectionTitle("Document") }
        item { Document(text) }
    }
}

/** The mission document, its basic Markdown rendered with the type scale (#118); all of it stays selectable. */
@Composable
private fun Document(text: String) {
    val blocks = remember(text) { DocumentMarkdown.parse(text) }
    SelectionContainer {
        Column(
            Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(16.dp)).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            blocks.forEach { block ->
                when (block) {
                    is DocumentMarkdown.Block.Heading -> Text(inlineText(block.spans), style = documentHeadingStyle(block.level))
                    is DocumentMarkdown.Block.Paragraph -> Text(inlineText(block.spans), style = TdahType.Body)
                    is DocumentMarkdown.Block.Code -> Text(block.text, style = TdahType.Body)
                    is DocumentMarkdown.Block.Bullets -> block.items.forEach { ListItem("•", it) }
                    is DocumentMarkdown.Block.Numbered -> block.items.forEach { ListItem(it.number, it.spans) }
                }
            }
        }
    }
}

/** A document heading level (1 to 3) on the type scale: the sheet heading, the page title, then bold body. */
internal fun documentHeadingStyle(level: Int) = when (level) {
    1 -> TdahType.Heading
    2 -> TdahType.PageTitle
    else -> TdahType.BodyStrong
}

@Composable
private fun ListItem(marker: String, spans: List<InlineMarkdown.Span>) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(marker, style = TdahType.Body.copy(color = TdahColors.TextSecondary))
        Text(inlineText(spans), style = TdahType.Body, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(top = 14.dp), style = TdahType.PageTitle.copy(fontSize = 20.sp, lineHeight = 28.sp))
}

@Composable
private fun Block(title: String, body: String) {
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = TdahType.Label.copy(color = TdahColors.TextSecondary))
        Text(body, style = TdahType.Body)
    }
}

/** The mission status chip of the concept board: icon + word + tint. */
@Composable
private fun StatusChip(status: String, chip: String) {
    val look = missionLooks[status] ?: missionLooks.getValue(Projects.UNKNOWN)
    Row(
        Modifier.heightIn(min = 36.dp).background(look.tint, RoundedCornerShape(18.dp)).padding(start = 10.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(look.icon, null, Modifier.size(20.dp), tint = look.color)
        Text(chip, style = TdahType.Secondary.copy(color = look.color, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/** Mock-up `Projet`: « Accordée » with Retirer, or « Retirée » with Accorder; one tap each. */
@Composable
private fun Grant(row: AuthorisationRow, canWrite: Boolean, actions: DetailActions) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).background(TdahColors.Card, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.title, style = TdahType.Body)
            Text(row.detail, style = TdahType.Secondary)
            Text(if (row.granted) "Accordée" else "Non accordée",
                style = TdahType.Label.copy(color = if (row.granted) TdahColors.Green else TdahColors.TextSecondary))
        }
        if (row.granted) OutlinedButton(onClick = { actions.onRevoke(row) }, enabled = canWrite,
            modifier = Modifier.heightIn(min = 48.dp)) { Text("Retirer", color = TdahColors.Text) }
        else Button(onClick = { actions.onGrant(row.key) }, enabled = canWrite, modifier = Modifier.heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent)) {
            Text("Accorder")
        }
    }
}

/** What the agent proposes beyond the limits, with the person's two answers. */
@Composable
private fun Proposal(row: PendingRow, canWrite: Boolean, offReason: String?, actions: DetailActions) {
    Column(
        Modifier.fillMaxWidth().background(TdahColors.AccentTint, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(row.action, style = TdahType.BodyStrong)
        row.itemTitle?.let { Text("« $it »", style = TdahType.Body) }
        Text(row.reason, style = TdahType.Secondary.copy(color = TdahColors.Text))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { actions.onConfirm(row.id) }, enabled = canWrite, modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent)) {
                Text("Confirmer")
            }
            OutlinedButton(onClick = { actions.onReject(row.id) }, enabled = canWrite, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Refuser", color = TdahColors.Text)
            }
        }
        offReason?.let { Text(it, style = TdahType.Secondary) }
    }
}

/** Mock-up `Projet`: the one check that belongs to the person. */
@Composable
private fun Verify(verified: Boolean, enabled: Boolean, onVerify: (Boolean) -> Unit) {
    val toggle = remember(verified, enabled) { { if (enabled) onVerify(!verified) } }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(TdahColors.Card, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Checkbox, onClick = toggle).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = verified, onCheckedChange = null, enabled = enabled,
            colors = CheckboxDefaults.colors(checkedColor = TdahColors.Green, checkmarkColor = TdahColors.Deep))
        Column(Modifier.weight(1f)) {
            Text("J’ai vérifié", style = TdahType.BodyStrong)
            Text("Seule cette case t’appartient : l’agent ne peut pas la cocher.", style = TdahType.Secondary)
        }
    }
}

/** Mock-up 12a, on the mission: the appointment the agent asks to create, with « Refuser » and « Valider ». */
@Composable
private fun Appointment(row: AppointmentRow, canWrite: Boolean, offReason: String?, actions: DetailActions) {
    Column(
        Modifier.fillMaxWidth().background(TdahColors.AccentTint, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(AppointmentCopy.HEADING, style = TdahType.Label.copy(color = TdahColors.TextSecondary))
        Text(AppointmentCopy.ASK, style = TdahType.BodyStrong)
        Text(row.question, style = TdahType.Secondary.copy(color = TdahColors.Text))
        Column(
            Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(12.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(row.title, style = TdahType.BodyStrong)
            Text(row.slot, style = TdahType.Body)
            row.location?.let { Text(it, style = TdahType.Secondary) }
            Text(row.calendar, style = TdahType.Secondary)
        }
        Text(AppointmentCopy.IMPACT, style = TdahType.Secondary)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { actions.onReject(row.id) }, enabled = canWrite, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Refuser", color = TdahColors.Text)
            }
            Button(onClick = { actions.onValidateAppointment(row.id) }, enabled = canWrite,
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent)) {
                Text("Valider")
            }
        }
        offReason?.let { Text(it, style = TdahType.Secondary) }
    }
}

/** Mock-up 12a, after: « Rendez-vous créé » with « Annuler », for an appointment this phone wrote. */
@Composable
private fun Created(row: CreatedRow, canWrite: Boolean, actions: DetailActions) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).background(TdahColors.Card, RoundedCornerShape(16.dp))
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(AppointmentCopy.CREATED, style = TdahType.Label.copy(color = TdahColors.Green))
            Text(row.text, style = TdahType.Body)
        }
        OutlinedButton(onClick = { actions.onCancelAppointment(row.id) }, enabled = canWrite,
            modifier = Modifier.heightIn(min = 48.dp)) { Text("Annuler", color = TdahColors.Text) }
    }
}

/** Mock-up 12b: the mission is blocked for the calendar; « Accorder l’accès » grants calendar.write to this mission. */
@Composable
private fun CalendarAccess(canWrite: Boolean, offReason: String?, actions: DetailActions) {
    var later by rememberSaveable { mutableStateOf(false) }
    if (later) return
    Column(
        Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(AppointmentCopy.BLOCKED, style = TdahType.Body)
        Text(AppointmentCopy.BLOCKED_NEXT, style = TdahType.Secondary.copy(color = TdahColors.Text))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { actions.onGrant("calendar.write") }, enabled = canWrite,
                modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent)) {
                Text("Accorder l’accès")
            }
            TextButton(onClick = { later = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Pas maintenant", color = TdahColors.Text)
            }
        }
        offReason?.let { Text(it, style = TdahType.Secondary) }
    }
}
