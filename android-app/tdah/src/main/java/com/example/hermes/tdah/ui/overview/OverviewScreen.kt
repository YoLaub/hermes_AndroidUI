package com.example.hermes.tdah.ui.overview

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.example.hermes.tdah.OverviewState
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.overview.Sections
import com.example.hermes.tdah.ui.OfflineBanner
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.ui.BottomOverlay
import com.example.hermes.tdah.ui.rememberOverlayTail
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType
import java.time.LocalDate

private data class Look(val icon: ImageVector, val color: Color, val tint: Color)

private val looks = mapOf(
    "open" to Look(Icons.Outlined.RadioButtonUnchecked, TdahColors.Accent, TdahColors.AccentTint),
    Sections.IDEAS to Look(Icons.Outlined.Lightbulb, TdahColors.TextSecondary, TdahColors.Surface),
    "delegated" to Look(Icons.Outlined.Send, TdahColors.Teal, TdahColors.TealTint),
    "postponed" to Look(Icons.Outlined.Schedule, TdahColors.Lavender, TdahColors.LavenderTint),
    "done" to Look(Icons.Outlined.CheckCircleOutline, TdahColors.Green, TdahColors.GreenTint),
    "abandoned" to Look(Icons.Outlined.RemoveCircleOutline, TdahColors.Coral, TdahColors.CoralTint),
)

/** Screen 3 of spec §7, list view (the default): every item by state, each state an icon, a word and a tint. */
@Composable
fun OverviewScreen(state: OverviewState, onCapture: () -> Unit, onRetry: () -> Unit, onSettings: () -> Unit,
                   toast: Toast? = null, waiting: Int = 0, onUndo: () -> Unit = {}, onDismissToast: () -> Unit = {}) {
    val today = remember { LocalDate.now() }
    val tail = rememberOverlayTail()
    val sections = remember(state.items, state.offline, state.groups) {
        Sections.of(state.items, today, state.offline, state.groups)
    }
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
                val look = looks.getValue(section.state)
                item(key = "h-${section.state}") {
                    Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(look.icon, null, Modifier.size(20.dp), tint = look.color)
                        Text(section.title, style = TdahType.BodyStrong)
                        Text("${section.rows.size}", style = TdahType.Secondary)
                    }
                }
                items(section.rows, key = { "${section.state}-${it.id}" }) { row ->
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(TdahColors.Surface, RoundedCornerShape(16.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Text(row.title, style = TdahType.Body)
                        row.detail?.let { Text(it, style = TdahType.Secondary) }
                    }
                }
            }
        }
        BottomOverlay(toast, waiting, tail, onUndo, onDismissToast, onCapture)
    }
}
