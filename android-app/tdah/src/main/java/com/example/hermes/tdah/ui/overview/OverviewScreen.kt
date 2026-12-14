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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lightbulb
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
import com.example.hermes.tdah.overview.Section
import com.example.hermes.tdah.overview.Sections
import com.example.hermes.tdah.ui.OfflineBanner
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.ui.BottomOverlay
import com.example.hermes.tdah.ui.rememberOverlayTail
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType
import java.time.LocalDate

private data class Look(val icon: ImageVector, val color: Color, val tint: Color)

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

/** Screen 3 of spec §7, list view (the default): every item by state, each state an icon, a word and a tint. */
@Composable
fun OverviewScreen(state: OverviewState, onCapture: () -> Unit, onRetry: () -> Unit, onSettings: () -> Unit,
                   waiting: List<PendingCapture> = emptyList(), toast: Toast? = null, onUndo: () -> Unit = {},
                   onDismissToast: () -> Unit = {}) {
    val today = remember { LocalDate.now() }
    val tail = rememberOverlayTail()
    val sections = remember(state.items, state.offline, state.groups, waiting) {
        Sections.of(state.items, today, state.offline, state.groups, waiting)
    }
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
                sections.isEmpty() -> item {
                    Text("Rien pour l’instant. Ce que tu déposes apparaîtra ici, trié par l’agent.", style = TdahType.Secondary)
                }
            }
            sections.forEach { section ->
                val hidden = section.collapsed && !opened
                item(key = "h-${section.state}") {
                    Header(section, Modifier.padding(top = 14.dp), open = !hidden,
                        onToggle = if (section.collapsed) ({ opened = !opened }) else null)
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
        // The waiting drops have their own section here (« En attente d’envoi »): no chip in the overlay.
        BottomOverlay(toast, waiting = 0, tail, onUndo, onDismissToast, onCapture)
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
