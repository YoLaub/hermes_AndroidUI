package com.example.hermes.tdah.ui.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.hermes.tdah.overview.MapShape
import com.example.hermes.tdah.overview.MapSpot
import com.example.hermes.tdah.overview.MapZoom
import com.example.hermes.tdah.overview.OverviewMapLayout
import com.example.hermes.tdah.overview.Projects
import com.example.hermes.tdah.overview.Sections
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType

/** A zone's round: its icon and outline colour, its fill (mock-up `Vue-ensemble-carte`). */
private data class ZoneLook(val icon: ImageVector, val color: Color, val fill: Color)

private val zoneLooks = mapOf(
    Sections.WAITING to ZoneLook(Icons.Outlined.CloudUpload, TdahColors.Accent, Color(0xFF544837)),
    Sections.DEADLINES to ZoneLook(Icons.Outlined.CalendarToday, TdahColors.Accent, Color(0xFF544837)),
    "open" to ZoneLook(Icons.Outlined.RadioButtonUnchecked, TdahColors.Text, Color(0xFF4B4E51)),
    Sections.IDEAS to ZoneLook(Icons.Outlined.Lightbulb, TdahColors.TextSecondary, Color(0xFF3F4349)),
    "delegated" to ZoneLook(Icons.Outlined.Send, TdahColors.Teal, Color(0xFF3A4C4E)),
    "postponed" to ZoneLook(Icons.Outlined.Schedule, TdahColors.Lavender, Color(0xFF45475B)),
    "done" to ZoneLook(Icons.Outlined.CheckCircleOutline, TdahColors.Green, Color(0xFF3B473D)),
    "abandoned" to ZoneLook(Icons.Outlined.RemoveCircleOutline, TdahColors.TextSecondary, TdahColors.Background),
)
private val ProjectOutline = Color(0xFF8A93A1)
private val LinkColour = Color(0xFF6B7380)
private val OffColour = Color(0xFF6B7380)

/**
 * The map of spec §12.6 at the [zoom] chosen: the links behind, then each shape at its spot. It scrolls both ways
 * once bigger than the screen; [bottom] keeps the last shapes clear of the floating buttons.
 */
@Composable
internal fun MapCanvas(layout: OverviewMapLayout, zoom: MapZoom, bottom: Dp, onTap: (MapShape) -> Unit,
                       modifier: Modifier = Modifier) {
    val z = zoom.scale
    Box(modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
        Box(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = bottom)
            .size((layout.width * z).dp, (layout.height * z).dp)) {
            Canvas(Modifier.fillMaxSize()) {
                layout.links.forEach { (a, b) ->
                    drawLine(LinkColour, Offset(a.first * z * density, a.second * z * density),
                        Offset(b.first * z * density, b.second * z * density), strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round)
                }
            }
            layout.spots.forEach { Spot(it, zoom) { onTap(it.shape) } }
        }
    }
}

/** One shape: a round with its icon (zones), name and, from 100 %, its line; a project's mission chip under it. */
@Composable
private fun Spot(spot: MapSpot, zoom: MapZoom, onTap: () -> Unit) {
    val z = zoom.scale
    val t = zoom.textScale
    val shape = spot.shape
    val zone = (shape as? MapShape.Zone)?.let { zoneLooks[it.section] }
    val outline = zone?.color?.takeUnless { shape.dashed } ?: ProjectOutline
    val fill = zone?.fill ?: TdahColors.Card
    Column(
        Modifier.offset((spot.box.x * z).dp, (spot.box.y * z).dp).width((spot.box.w * z).dp)
            .clickable(role = Role.Button, onClick = onTap)
            .clearAndSetSemantics { contentDescription = shape.spoken; role = Role.Button; onClick { onTap(); true } },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.size((spot.diameter * z).dp).background(fill, CircleShape).outline(outline, shape.dashed)
                .padding(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            zone?.let { Icon(it.icon, null, Modifier.size((20 * t).dp), tint = it.color) }
            // Measured last (weight): the count keeps its room and the name ends with an ellipsis if it must.
            Text(shape.name, Modifier.weight(1f, fill = false),
                style = TdahType.Label.copy(fontSize = (15 * t).sp, lineHeight = (18 * t).sp),
                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (zoom.showsCounts) shape.line?.let {
                Text(it, style = TdahType.Secondary.copy(fontSize = (14 * t).sp, lineHeight = (17 * t).sp),
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (shape is MapShape.ProjectShape && shape.chip != null) {
            val look = missionLooks[shape.chipStatus] ?: missionLooks.getValue(Projects.UNKNOWN)
            Row(
                Modifier.offset(y = (-8).dp).widthIn(max = (spot.box.w * z).dp).height(36.dp)
                    .background(look.tint, RoundedCornerShape(18.dp)).padding(start = 8.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(look.icon, null, Modifier.size(18.dp), tint = look.color)
                Text(shape.chip, style = TdahType.Label.copy(color = look.color), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A solid outline, or a dashed one (abandoned, or a project read from the snapshot). */
private fun Modifier.outline(colour: Color, dashed: Boolean): Modifier =
    if (!dashed) border(3.dp, colour, CircleShape)
    else drawBehind {
        val width = 2.5.dp.toPx()
        drawCircle(colour, radius = size.minDimension / 2 - width / 2,
            style = Stroke(width, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
    }

/** Mock-up: « − », the percentage, « + »; 48 dp targets, each off at its limit, named for TalkBack. */
@Composable
internal fun ZoomBar(zoom: MapZoom, onZoom: (MapZoom) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.height(48.dp).background(TdahColors.Surface, RoundedCornerShape(24.dp))
            .border(1.5.dp, TdahColors.Outline, RoundedCornerShape(24.dp)).padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZoomButton(Icons.Outlined.Remove, "Dézoomer", zoom.canZoomOut) { onZoom(zoom.zoomOut()) }
        Text(zoom.percent, Modifier.widthIn(min = 58.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = TdahType.Label.copy(fontSize = 15.sp), textAlign = TextAlign.Center)
        ZoomButton(Icons.Outlined.Add, "Zoomer", zoom.canZoomIn) { onZoom(zoom.zoomIn()) }
    }
}

@Composable
private fun ZoomButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp, 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = if (enabled) TdahColors.Text else OffColour)
    }
}

/** The zoom kept across a rotation, at the start each time the map opens. */
@Composable
internal fun rememberMapZoom(): Pair<MapZoom, (MapZoom) -> Unit> {
    var step by rememberSaveable { mutableIntStateOf(MapZoom.START.step) }
    val zoom = remember(step) { MapZoom.at(step) }
    return zoom to { next: MapZoom -> step = next.step }
}
