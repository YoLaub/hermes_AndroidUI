package com.example.hermes.tdah.ui.project

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.project.IdeaSheet
import com.example.hermes.tdah.project.MapState
import com.example.hermes.tdah.ui.ToastBar
import com.example.hermes.tdah.project.Plan
import com.example.hermes.tdah.project.PlanStep
import com.example.hermes.tdah.project.ProjectDetail
import com.example.hermes.tdah.ui.OfflineBanner
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType

/**
 * Screens 10 and 11 of spec §7: an idea's sheet or a real-world project's plan, read from the Overview's projects.
 * Read-only: the person changes them through the agent. An idea also has its « Carte mentale » (spec §12.5), read from
 * its own route and edited here. Offline it keeps the last known data under the banner.
 * [detail] null: the project is no longer held (ex. no snapshot), said plainly with the way back.
 */
@Composable
fun ProjectScreen(
    detail: ProjectDetail?, offline: Boolean, syncedAt: Long?, onBack: () -> Unit, onRetry: () -> Unit,
    map: MapState? = null, mapActions: MapActions? = null, onShowMap: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    // An idea shows « Fiche » (#74, unchanged) or « Carte mentale » (#105); « Voir la rubrique » comes back to a field.
    var onMap by rememberSaveable { mutableStateOf(false) }
    var seeField by remember { mutableStateOf<Int?>(null) }
    val list = rememberLazyListState()
    val mapShown = onMap && detail is ProjectDetail.Idea && mapActions != null
    val bannerShown = offline || (mapShown && map?.offline == true)
    // The view comes back after the app was killed (onMap is saved, the map is not): it reads the map again itself.
    LaunchedEffect(mapShown, map == null) {
        if (mapShown && map == null) onShowMap()
    }
    LaunchedEffect(seeField, onMap) {
        val field = seeField ?: return@LaunchedEffect
        if (onMap) return@LaunchedEffect
        // Items before the fields: Back, the banner when shown, title, pill, note, switch.
        list.animateScrollToItem((if (bannerShown) 6 else 5) + field)
        seeField = null
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(), state = list,
            // A toast floats at the bottom of the map: the content scrolls clear of it.
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp,
                bottom = if (mapShown && map?.toast != null) 120.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(
                    Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack).padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null, tint = TdahColors.TextSecondary)
                    Text("Vue d’ensemble", style = TdahType.Secondary)
                }
            }
            if (bannerShown) item {
                OfflineBanner(OfflineText.OVERVIEW_TITLE, OfflineText.OVERVIEW_BODY,
                    if (mapShown) map?.syncedAt ?: syncedAt else syncedAt) {
                    onRetry()
                    if (mapShown) mapActions?.onRetry?.invoke()
                }
            }
            when (detail) {
                is ProjectDetail.Idea -> ideaItems(detail.sheet, mapActions?.let {
                    // « Voir la rubrique » is this screen's own: back to « Fiche », scrolled to that field.
                    val seeing = it.copy(onSeeField = { branch -> seeField = IdeaSheet.fieldOf(branch); onMap = false })
                    MapView(mapShown, map, seeing, onFiche = { onMap = false }, onCarte = { onMap = true; onShowMap() })
                })
                is ProjectDetail.RealWorld -> planItems(detail.plan)
                null -> item { Text("Ce projet n’est pas disponible pour l’instant.", style = TdahType.Secondary) }
            }
        }
        if (mapShown) map?.toast?.let { toast ->
            Box(Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                ToastBar(toast, onUndo = mapActions!!.onUndo, onDismiss = mapActions.onDismissToast)
            }
        }
    }
}

/** The idea's two views (spec §12.5): which one shows, the map's state, and how to switch. */
private class MapView(val shown: Boolean, val state: MapState?, val actions: MapActions,
                      val onFiche: () -> Unit, val onCarte: () -> Unit)

/** A tinted pill: icon + word, as the state chips of the concept board. */
@Composable
private fun Pill(text: String, icon: ImageVector, color: Color, tint: Color) {
    Row(
        Modifier.height(36.dp).background(tint, RoundedCornerShape(18.dp)).padding(start = 10.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = color)
        Text(text, style = TdahType.Secondary.copy(color = color, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

/** A calm note on a card: what this screen promises (no commitment, no automatic step). */
@Composable
private fun Note(text: String) {
    Row(
        Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(16.dp)).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Info, null, tint = TdahColors.Teal)
        Text(text, style = TdahType.Body)
    }
}

private fun LazyListScope.ideaItems(sheet: IdeaSheet, view: MapView?) {
    item { Text(sheet.title, style = TdahType.Heading) }
    item { Pill("Idée", Icons.Outlined.Lightbulb, TdahColors.TextSecondary, TdahColors.MutedTint) }
    item { Note(sheet.promise) }
    if (view != null) item { ViewSwitch(view.shown, view.onFiche, view.onCarte) }
    if (view?.shown == true) {
        item { IdeaMapBody(view.state, view.actions) }
        return
    }
    items(sheet.fields, key = { it.label }) { field ->
        Column(
            Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(field.label, style = TdahType.Label.copy(color = TdahColors.TextSecondary))
            Text(field.text, style = if (field.explored) TdahType.Body
                else TdahType.Secondary.copy(fontStyle = FontStyle.Italic))
        }
    }
}

private fun LazyListScope.planItems(plan: Plan) {
    item { Text(plan.title, style = TdahType.Heading) }
    item { Text("Projet réel", style = TdahType.Secondary) }
    item { Note(plan.note) }
    plan.outcome?.let { item { Labelled("Résultat attendu", it) } }
    plan.limits?.let { item { Labelled("Limites", it) } }
    item {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Plan", Modifier.weight(1f), style = TdahType.PageTitle.copy(fontSize = 20.sp, lineHeight = 28.sp))
            Text(plan.count, style = TdahType.Secondary)
        }
    }
    items(plan.steps, key = { it.number }) { StepRow(it) }
}

@Composable
private fun Labelled(label: String, text: String) {
    Column(
        Modifier.fillMaxWidth().background(TdahColors.Card, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, style = TdahType.Label.copy(color = TdahColors.TextSecondary))
        Text(text, style = TdahType.Body)
    }
}

/** A step: its number, title, and its state as icon + word + tint; the next one to do is said so. */
@Composable
private fun StepRow(step: PlanStep) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp)
            .background(if (step.next) TdahColors.AccentTint else TdahColors.Card, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("${step.number}", style = TdahType.BodyStrong.copy(color = TdahColors.TextSecondary))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(step.title, style = TdahType.Body)
            if (step.done) Pill(step.mark, Icons.Outlined.CheckCircleOutline, TdahColors.Green, TdahColors.GreenTint)
            else Pill(step.mark, Icons.Outlined.RadioButtonUnchecked, TdahColors.Text, TdahColors.NeutralTint)
            if (step.next) Text("Prochaine étape", style = TdahType.Label.copy(color = TdahColors.Accent))
        }
    }
}
