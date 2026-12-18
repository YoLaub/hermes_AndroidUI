package com.example.hermes.tdah.ui.project

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.data.IdeaMap
import com.example.hermes.tdah.project.MapEdit
import com.example.hermes.tdah.project.MapLayout
import com.example.hermes.tdah.project.MapPiece
import com.example.hermes.tdah.project.MapState
import com.example.hermes.tdah.project.MapTarget
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType

/** What the « Carte mentale » view asks of the app; [onSeeField] is set by the idea screen itself. */
data class MapActions(
    val onAdd: (branch: String, parent: String?, label: String) -> Unit,
    val onRename: (MapTarget.Node, String) -> Unit,
    val onRemove: (MapTarget.Node) -> Unit,
    val onRetry: () -> Unit,
    val onUndo: () -> Unit,
    val onDismissToast: () -> Unit,
    val onSeeField: (branch: String) -> Unit = {},
)

/** The map view's body under the switch: the drawn map and its count, or why there is none. */
@Composable
fun IdeaMapBody(state: MapState?, actions: MapActions) {
    val map = state?.map
    when {
        state == null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Lecture de la carte…", style = TdahType.Secondary)
            RetryButton(actions.onRetry)
        }
        state.loading && map == null -> Text("Lecture de la carte…", style = TdahType.Secondary)
        state.refusal != null -> Text(state.refusal, style = TdahType.Body)
        map == null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(when (state.problem) {
                Problem.TokenRejected -> "Le relais refuse le jeton : la carte ne peut pas être lue."
                Problem.NoToken -> "Aucun relais configuré : la carte ne peut pas être lue."
                else -> "La carte n’a pas encore été lue sur ce téléphone. Elle revient avec le réseau."
            }, style = TdahType.Body)
            RetryButton(actions.onRetry)
        }
        else -> MapDrawing(state, map, actions)
    }
}

@Composable
private fun RetryButton(onRetry: () -> Unit) {
    OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp),
        border = BorderStroke(1.5.dp, TdahColors.Outline)) { Text("Réessayer", style = TdahType.Label) }
}

@Composable
private fun MapDrawing(state: MapState, map: IdeaMap, actions: MapActions) {
    // The tapped box is kept by its key and found again in each map read: its sheet shows it as it is now, and closes
    // once it is gone.
    var selectedKey by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(MapEdit.count(map.count, map.max), Modifier.fillMaxWidth(), style = TdahType.Secondary,
            textAlign = TextAlign.End)
        if (state.problem == Problem.TokenRejected)
            Text("Le relais refuse le jeton : la carte ne peut pas être modifiée.", style = TdahType.Body)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale
            val layout = remember(map, maxWidth, fontScale) { MapLayout.of(map, maxWidth.value, fontScale) }
            selectedKey?.let(layout::target)?.takeIf { it !is MapTarget.Idea }?.let { target ->
                NodeSheet(target, state.offers(target), actions, onDismiss = { selectedKey = null })
            }
            Box(Modifier.horizontalScroll(rememberScrollState())) {
                Box(Modifier.size(layout.width.dp, layout.height.dp)) {
                    Canvas(Modifier.size(layout.width.dp, layout.height.dp)) {
                        val stroke = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        layout.edges.forEach { edge ->
                            val path = Path()
                            edge.points.forEachIndexed { i, (x, y) ->
                                val at = Offset(x.dp.toPx(), y.dp.toPx())
                                if (i == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
                            }
                            drawPath(path, LINE, style = stroke)
                        }
                    }
                    layout.pieces.forEach { piece -> MapBox(piece) { selectedKey = piece.target.key } }
                }
            }
        }
        Text("Touche une branche ou un nœud pour le modifier ou revenir à sa rubrique. Modifier la carte ne change pas la fiche.",
            style = TdahType.Secondary)
    }
}

private val LINE = androidx.compose.ui.graphics.Color(0xFF6B7380)

/** One box: the idea ringed in amber, a branch bold on a raised card, a node or sub-node on a calm card. */
@Composable
private fun MapBox(piece: MapPiece, onTap: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val target = piece.target
    val base = Modifier.offset(piece.box.x.dp, piece.box.y.dp).size(piece.box.w.dp, piece.box.h.dp)
    val styled = when (target) {
        MapTarget.Idea -> base.background(TdahColors.Card, shape).border(3.dp, TdahColors.Accent, shape)
        is MapTarget.Branch -> base.background(TdahColors.Surface, shape).border(1.5.dp, LINE, shape)
        is MapTarget.Node -> base.background(TdahColors.Card, shape)
            .border(1.dp, if (target.subNode) TdahColors.Rule else TdahColors.Outline, shape)
    }
    Box(
        (if (target is MapTarget.Idea) styled else styled.clickable(role = Role.Button, onClick = onTap))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(piece.label, maxLines = 3, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = TdahType.Label.copy(
                fontWeight = if (target is MapTarget.Node) FontWeight.Normal else FontWeight.Bold,
                fontSize = 14.sp, lineHeight = 18.sp, color = TdahColors.Text,
            ))
    }
}

private enum class Editing { NONE, ADD, RENAME }

/**
 * Tapping a box (spec §12.5): its full label and what it offers. Add and rename ask for a short label, the button off
 * until it is 1 to 120 characters once trimmed; an edit that is off says why.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NodeSheet(target: MapTarget, offers: List<MapEdit.Offer>, actions: MapActions, onDismiss: () -> Unit) {
    var editing by remember(target.key) { mutableStateOf(Editing.NONE) }
    val label = when (target) {
        is MapTarget.Branch -> target.label
        is MapTarget.Node -> target.label
        MapTarget.Idea -> ""
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = TdahColors.Card) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(when (target) {
                is MapTarget.Branch -> "Rubrique"
                is MapTarget.Node -> if (target.subNode) "Sous-nœud" else "Nœud"
                MapTarget.Idea -> ""
            }, style = TdahType.Label.copy(color = TdahColors.TextSecondary))
            Text(label, style = TdahType.Heading.copy(fontSize = 22.sp, lineHeight = 28.sp))
            when (editing) {
                Editing.ADD -> LabelField("Ajouter sous « $label »", "", "Ajouter",
                    enabled = offers.any { it.action == MapEdit.Action.ADD && it.enabled }) { text ->
                    when (target) {
                        is MapTarget.Branch -> actions.onAdd(target.branch, null, text)
                        is MapTarget.Node -> actions.onAdd(target.branch, target.id, text)
                        MapTarget.Idea -> Unit
                    }
                    onDismiss()
                }
                Editing.RENAME -> LabelField("Nouveau nom", label, "Renommer",
                    enabled = offers.any { it.action == MapEdit.Action.RENAME && it.enabled }) { text ->
                    (target as? MapTarget.Node)?.let { actions.onRename(it, text) }
                    onDismiss()
                }
                Editing.NONE -> offers.forEach { offer ->
                    OfferRow(offer) {
                        when (offer.action) {
                            MapEdit.Action.ADD -> editing = Editing.ADD
                            MapEdit.Action.RENAME -> editing = Editing.RENAME
                            MapEdit.Action.REMOVE -> { (target as? MapTarget.Node)?.let(actions.onRemove); onDismiss() }
                            MapEdit.Action.SEE_FIELD -> { (target as? MapTarget.Branch)?.let { actions.onSeeField(it.branch) }; onDismiss() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.OfferRow(offer: MapEdit.Offer, onTap: () -> Unit) {
    val icon = when (offer.action) {
        MapEdit.Action.ADD -> Icons.Outlined.Add
        MapEdit.Action.RENAME -> Icons.Outlined.Edit
        MapEdit.Action.REMOVE -> Icons.Outlined.Delete
        MapEdit.Action.SEE_FIELD -> Icons.AutoMirrored.Outlined.Article
    }
    OutlinedButton(
        onClick = onTap, enabled = offer.enabled, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.5.dp, if (offer.enabled) TdahColors.Outline else TdahColors.Rule),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        val tint = if (offer.enabled) TdahColors.Text else TdahColors.TextSecondary
        Icon(icon, null, tint = tint)
        Text("  ${offer.action.label}", style = TdahType.BodyStrong.copy(color = tint))
    }
    offer.why?.let { Text(it, style = TdahType.Secondary) }
}

/** A short label: trimmed, 1 to 120 characters; the button stays off otherwise, and while edits are off. */
@Composable
private fun LabelField(title: String, initial: String, button: String, enabled: Boolean, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val valid = MapEdit.label(text)
    Text(title, style = TdahType.Body)
    OutlinedTextField(
        value = text, onValueChange = { text = it.take(MapEdit.MAX_LABEL + 20) }, singleLine = false, maxLines = 3,
        textStyle = TdahType.Body, shape = RoundedCornerShape(18.dp),
        supportingText = { Text("${text.trim().length} / ${MapEdit.MAX_LABEL}", style = TdahType.Secondary) },
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = TdahColors.Deep,
            unfocusedContainerColor = TdahColors.Deep, focusedBorderColor = TdahColors.Accent,
            unfocusedBorderColor = TdahColors.Outline, cursorColor = TdahColors.Accent),
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { valid?.let(onSend) }, enabled = enabled && valid != null, shape = RoundedCornerShape(18.dp),
        colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Accent, contentColor = TdahColors.OnAccent),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) { Text(button, style = TdahType.BodyStrong.copy(color = TdahColors.OnAccent)) }
}

/** « Fiche » / « Carte mentale », as the mock-up: two 56 dp buttons, the chosen one bold with an amber outline. */
@Composable
fun ViewSwitch(onMap: Boolean, onFiche: () -> Unit, onCarte: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchButton("Fiche", Icons.AutoMirrored.Outlined.List, !onMap, onFiche)
        SwitchButton("Carte mentale", Icons.Outlined.AccountTree, onMap, onCarte)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.SwitchButton(
    text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, on: Boolean, onTap: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.weight(1f).height(56.dp)
            .background(if (on) TdahColors.Surface else androidx.compose.ui.graphics.Color.Transparent, shape)
            .border(1.5.dp, if (on) TdahColors.Accent else TdahColors.Outline, shape)
            .clickable(role = Role.Tab, onClick = onTap),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = if (on) TdahColors.Accent else TdahColors.Text)
        Text("  $text", style = TdahType.Body.copy(fontSize = 16.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal))
    }
}
