package com.example.hermes.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hermes.R
import com.example.hermes.features.chat.GoalBadge
import com.example.hermes.features.chat.GoalPhase
import com.example.hermes.theme.HermesColors
import com.example.hermes.ui.components.formatElapsed
import kotlinx.coroutines.delay

/** One active state in the status strip. */
sealed interface StripItem {
    data object Yolo : StripItem
    data class Goal(val badge: GoalBadge) : StripItem
    data class Control(val startedAt: Long) : StripItem
}

/** What the strip shows, in a fixed order; empty means no strip at all. */
fun statusStripItems(yolo: Boolean, goal: GoalBadge?, controlStartedAt: Long?): List<StripItem> = buildList {
    if (yolo) add(StripItem.Yolo)
    if (goal != null) add(StripItem.Goal(goal))
    if (controlStartedAt != null) add(StripItem.Control(controlStartedAt))
}

/** The goal chip's text: the counter, marked when the judge is reading, paused or done. */
fun goalChipLabel(badge: GoalBadge): String {
    val counter = badge.counter ?: "Objectif"
    return when (badge.phase) {
        GoalPhase.Active -> counter
        GoalPhase.Evaluating -> "$counter …"
        GoalPhase.Paused -> "⏸ $counter"
        GoalPhase.Done -> "✓"
    }
}

/**
 * Single strip above every tab, replacing the stacked banners: auto-approval, the standing goal and phone
 * control each show as one chip. Phone control keeps the warning colour and its Arrêter button (two taps with
 * the confirmation), as the global session banner did.
 */
@Composable
fun StatusStrip(
    items: List<StripItem>,
    onDisableYolo: () -> Unit,
    onGoalAction: (String) -> Unit,
    onOpenControl: () -> Unit,
    onStopControl: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val controlLive = items.any { it is StripItem.Control }
    val onStrip = if (controlLive) HermesColors.Background else HermesColors.OnSurface
    Row(
        modifier
            .fillMaxWidth()
            .background(if (controlLive) HermesColors.Warning else HermesColors.Surface)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { item ->
            when (item) {
                StripItem.Yolo -> YoloChip(controlLive, onDisableYolo)
                is StripItem.Goal -> GoalChip(item.badge, onStrip, onGoalAction)
                is StripItem.Control -> {
                    ControlClock(item.startedAt, onStrip, onOpenControl)
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = onStopControl,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = HermesColors.Background, contentColor = Color.White),
                    ) { Text(stringResource(R.string.session_stop), fontWeight = FontWeight.Bold) }
                }
            }
        }
    }
}

@Composable
private fun StripChip(
    icon: ImageVector,
    text: String,
    description: String,
    tint: Color,
    background: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .background(background, RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Text(text, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun YoloChip(onWarning: Boolean, onDisable: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        StripChip(
            icon = Icons.Filled.Shield,
            text = stringResource(R.string.status_yolo),
            description = stringResource(R.string.yolo_banner_title),
            tint = if (onWarning) HermesColors.Background else HermesColors.OnWarningContainer,
            background = if (onWarning) HermesColors.Warning else HermesColors.WarningContainer,
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.yolo_banner_text)) },
                onClick = {},
                enabled = false,
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.status_yolo_disable)) },
                onClick = { open = false; onDisable() },
            )
        }
    }
}

@Composable
private fun GoalChip(badge: GoalBadge, tint: Color, onAction: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        StripChip(
            icon = Icons.Outlined.Flag,
            text = goalChipLabel(badge),
            description = stringResource(R.string.status_goal_description, badge.goal),
            tint = tint,
            background = Color.Transparent,
            onClick = { open = true },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(listOfNotNull(badge.goal.ifBlank { null }, badge.detail).joinToString("\n")) },
                onClick = {},
                enabled = false,
            )
            when (badge.phase) {
                GoalPhase.Active, GoalPhase.Evaluating -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.status_goal_pause)) },
                    onClick = { open = false; onAction("pause") },
                )
                GoalPhase.Paused -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.status_goal_resume)) },
                    onClick = { open = false; onAction("resume") },
                )
                GoalPhase.Done -> {}
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.status_goal_clear)) },
                onClick = { open = false; onAction("clear") },
            )
        }
    }
}

@Composable
private fun ControlClock(startedAt: Long, tint: Color, onOpen: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    StripChip(
        icon = Icons.Outlined.PhoneAndroid,
        text = formatElapsed(now - startedAt),
        description = stringResource(R.string.session_banner_text, formatElapsed(now - startedAt)),
        tint = tint,
        background = Color.Transparent,
        onClick = onOpen,
    )
}
