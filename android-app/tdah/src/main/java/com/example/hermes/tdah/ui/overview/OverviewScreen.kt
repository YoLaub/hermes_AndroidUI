package com.example.hermes.tdah.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hermes.tdah.OverviewState
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.offline.PendingCapture
import com.example.hermes.tdah.overview.MissionRow
import com.example.hermes.tdah.overview.ProjectRow
import com.example.hermes.tdah.overview.Projects
import com.example.hermes.tdah.overview.Section
import com.example.hermes.tdah.overview.Sections
import com.example.hermes.tdah.ui.OfflineBanner
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.ui.BottomOverlay
import com.example.hermes.tdah.ui.rememberOverlayTail
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType
import java.time.LocalDate

internal data class Look(val icon: ImageVector, val color: Color, val tint: Color)

/** The state pills of the mock-up: icon + word on a tint; coral stays for blocked or failed (concept board). */
private val looks = mapOf(
    Sections.WAITING to Look(Icons.Outlined.CloudUpload, TdahColors.Accent, TdahColors.AccentTint),
    "open" to Look(Icons.Outlined.RadioButtonUnchecked, TdahColors.Text, TdahColors.NeutralTint),
    Sections.IDEAS to Look(Icons.Outlined.Lightbulb, TdahColors.TextSecondary, TdahColors.MutedTint),
    "delegated" to Look(Icons.Outlined.Send, TdahColors.Teal, TdahColors.TealTint),
    "postponed" to Look(Icons.Outlined.Schedule, TdahColors.Lavender, TdahColors.LavenderTint),
    "done" to Look(Icons.Outlined.CheckCircleOutline, TdahColors.Green, TdahColors.GreenTint),
    "abandoned" to Look(Icons.Outlined.RemoveCircleOutline, TdahColors.TextSecondary, TdahColors.MutedTint),
)

/** The mission status chips of the concept board (`Main`); offline, an unknown state (mock-up « hors ligne »). */
internal val missionLooks = mapOf(
    "todo" to Look(Icons.Outlined.RadioButtonUnchecked, TdahColors.Text, TdahColors.NeutralTint),
    "running" to Look(Icons.Outlined.Sync, TdahColors.Teal, TdahColors.TealTint),
    "needs_decision" to Look(Icons.AutoMirrored.Outlined.HelpOutline, TdahColors.Accent, TdahColors.AccentTint),
    "blocked" to Look(Icons.Outlined.Block, TdahColors.Coral, TdahColors.CoralTint),
    "done" to Look(Icons.Outlined.CheckCircleOutline, TdahColors.Green, TdahColors.GreenTint),
    "failed" to Look(Icons.Outlined.ErrorOutline, TdahColors.Coral, TdahColors.CoralTint),
    Projects.UNKNOWN to Look(Icons.Outlined.CloudOff, TdahColors.TextSecondary, TdahColors.MutedTint),
)

/**
 * Screen 3 of spec §7, list view (the default): every item by state, each state an icon, a word and a tint, and every
 * project with its missions after the near deadlines. [onOpenProject] / [onOpenMission]: the hook for the detail
 * screens (#74 to #76); without them a project or a mission is not tappable.
 */
@Composable
fun OverviewScreen(state: OverviewState, onCapture: () -> Unit, onRetry: () -> Unit, onSettings: () -> Unit,
                   waiting: List<PendingCapture> = emptyList(), toast: Toast? = null, onUndo: () -> Unit = {},
                   onDismissToast: () -> Unit = {}, onOpenProject: ((String) -> Unit)? = null,
                   onOpenMission: ((String) -> Unit)? = null) {
    val today = remember { LocalDate.now() }
    val tail = rememberOverlayTail()
    val sections = remember(state.items, state.offline, state.groups, waiting) {
        Sections.of(state.items, today, state.offline, state.groups, waiting)
    }
    val projects = remember(state.projects, state.offline) { Projects.of(state.projects, state.offline) }
    // As the mock-up: the waiting drops and the near deadlines, then the projects, then the items by state.
    val (head, rest) = sections.partition { it.state == Sections.WAITING || it.state == Sections.DEADLINES }
    val read = !state.loading && state.problem == null
    var opened by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = tail.tail),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Text("Vue d’ensemble", style = TdahType.PageTitle) }
            if (state.offline) item {
                OfflineBanner(OfflineText.OVERVIEW_TITLE, OfflineText.OVERVIEW_BODY, state.syncedAt, onRetry)
            }
            when {
                state.loading -> item { CircularProgressIndicator(color = TdahColors.Accent) }
                state.problem != null -> item {
                    Column {
                        Text(if (state.problem == Problem.Network) "Le relais ne répond pas. Rien n’est perdu."
                            else "Il manque un jeton valide pour lire tes éléments.", style = TdahType.Body)
                        Row {
                            if (state.problem == Problem.Network) TextButton(onClick = onRetry) { Text("Réessayer") }
                            TextButton(onClick = onSettings) { Text("Connexion") }
                        }
                    }
                }
                sections.isEmpty() && state.projects?.isEmpty() == true -> item {
                    Text("Rien pour l’instant. Ce que tu déposes apparaîtra ici, trié par l’agent.", style = TdahType.Secondary)
                }
            }
            sectionItems(head, opened) { opened = !opened }
            if (read) {
                item(key = "h-projects") {
                    Text("Projets", Modifier.padding(top = 14.dp),
                        style = TdahType.PageTitle.copy(fontSize = 20.sp, lineHeight = 28.sp))
                }
                Projects.note(state.projects)?.let { line ->
                    item(key = "projects-note") { Text(line, style = TdahType.Secondary) }
                }
                items(projects, key = { "p-${it.id}" }) { ProjectCard(it, onOpenProject, onOpenMission) }
            }
            sectionItems(rest, opened) { opened = !opened }
        }
        // The waiting drops have their own section here (« En attente d’envoi »): no chip in the overlay.
        BottomOverlay(toast, waiting = 0, tail, onUndo, onDismissToast, onCapture)
    }
}

/** Each section: its header, then its rows unless it is collapsed and not [opened]. */
private fun LazyListScope.sectionItems(sections: List<Section>, opened: Boolean, onToggle: () -> Unit) {
    sections.forEach { section ->
        val hidden = section.collapsed && !opened
        item(key = "h-${section.state}") {
            Header(section, Modifier.padding(top = 14.dp), open = !hidden,
                onToggle = if (section.collapsed) onToggle else null)
        }
        if (!hidden) items(section.rows, key = { "${section.state}-${it.id}" }) { row ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).background(TdahColors.Card, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(row.title, style = TdahType.Body)
                    row.detail?.let { Text(it, style = TdahType.Secondary) }
                }
                row.day?.let { day ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.CalendarToday, null, Modifier.size(18.dp), tint = TdahColors.TextSecondary)
                        Text(day, style = TdahType.Secondary, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** A project: its title and what it is, then each of its missions with its status chip and reason. */
@Composable
private fun ProjectCard(project: ProjectRow, onOpen: ((String) -> Unit)?, onOpenMission: ((String) -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).background(TdahColors.Card, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp)
                .then(if (onOpen != null) Modifier.clickable(role = Role.Button) { onOpen(project.id) } else Modifier)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(project.title, style = TdahType.Body)
                Text(project.detail, style = TdahType.Secondary)
            }
            if (onOpen != null) Icon(Icons.Outlined.ChevronRight, null, tint = TdahColors.TextSecondary)
        }
        project.missions.forEach { MissionLine(it, onOpenMission) }
    }
}

/** A mission: its goal, its status chip, and its reason, in full text when it waits on the person. */
@Composable
private fun MissionLine(mission: MissionRow, onOpen: ((String) -> Unit)?) {
    val look = missionLooks[mission.status] ?: missionLooks.getValue(Projects.UNKNOWN)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (onOpen != null) Modifier.clickable(role = Role.Button) { onOpen(mission.id) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(mission.goal, style = TdahType.Body)
        Row(
            Modifier.height(36.dp).background(look.tint, RoundedCornerShape(18.dp)).padding(start = 10.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(look.icon, null, Modifier.size(20.dp), tint = look.color)
            Text(mission.chip, style = TdahType.Secondary.copy(color = look.color, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        mission.detail?.let {
            Text(it, style = if (mission.needsYou) TdahType.Secondary.copy(color = TdahColors.Text) else TdahType.Secondary)
        }
    }
}

/**
 * A section header: a state pill (icon + word + tint) with the count on the right, or a plain heading (near
 * deadlines). A collapsible one ([onToggle]) is a 48 dp button with a chevron.
 */
@Composable
private fun Header(section: Section, modifier: Modifier, open: Boolean, onToggle: (() -> Unit)?) {
    val look = looks[section.state]
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (onToggle != null) Modifier.clickable(role = Role.Button, onClick = onToggle) else Modifier),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (look == null || !section.pill) Text(section.title, style = TdahType.PageTitle.copy(fontSize = 20.sp, lineHeight = 28.sp))
        else Row(
            Modifier.height(36.dp).background(look.tint, RoundedCornerShape(18.dp)).padding(start = 10.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(look.icon, null, Modifier.size(20.dp), tint = look.color)
            Text(section.title, style = TdahType.Secondary.copy(color = look.color, fontWeight = FontWeight.Bold), maxLines = 1)
        }
        Box(Modifier.weight(1f))
        if (section.pill) Text("${section.rows.size}", style = TdahType.Secondary)
        if (onToggle != null) Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = if (open) "Replier" else "Déplier", tint = TdahColors.TextSecondary)
    }
}
