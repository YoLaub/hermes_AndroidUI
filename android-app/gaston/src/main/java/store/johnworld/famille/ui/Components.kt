package store.johnworld.famille.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import store.johnworld.famille.GastonState
import store.johnworld.famille.ago
import store.johnworld.famille.drawing.DrawnShape
import store.johnworld.famille.parisNow
import store.johnworld.famille.ui.theme.LocalExtras
import store.johnworld.famille.ui.theme.LocalNight

/** A surface that stands out of the page: light from the top left, shade at the bottom right. */
@Composable
fun Modifier.raised(shape: Shape, color: Color = MaterialTheme.colorScheme.surfaceContainer): Modifier {
    val extras = LocalExtras.current
    return dropShadow(shape, Shadow(radius = 10.dp, color = extras.neumorphHighlight, offset = DpOffset((-4).dp, (-4).dp)))
        .dropShadow(shape, Shadow(radius = 10.dp, color = extras.neumorphShadow, offset = DpOffset(4.dp, 4.dp)))
        .clip(shape).background(color)
}

/** A surface pressed into the page: fields and small quantities. */
@Composable
fun Modifier.inset(shape: Shape): Modifier {
    val extras = LocalExtras.current
    return clip(shape).background(MaterialTheme.colorScheme.surfaceContainer)
        .innerShadow(shape, Shadow(radius = 6.dp, color = extras.neumorphShadow, offset = DpOffset(2.dp, 2.dp)))
        .innerShadow(shape, Shadow(radius = 6.dp, color = extras.neumorphHighlight, offset = DpOffset((-2).dp, (-2).dp)))
}

@Composable
fun PageTitle(text: String, onSettings: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        if (onSettings != null) {
            NightSwitch(Modifier.padding(end = 12.dp))
            RoundButton(Icons.Outlined.Settings, "Réglages", onSettings)
        }
    }
}

/** A sun on the left by day, a moon on the right by night. */
@Composable
private fun NightSwitch(modifier: Modifier = Modifier) {
    val night = LocalNight.current
    val place by animateFloatAsState(if (night.on) 1f else -1f, label = "night")
    Box(modifier.toggleable(night.on, role = Role.Switch, onValueChange = night.choose).semantics { contentDescription = "Mode nuit" }
        .size(72.dp, 48.dp).padding(vertical = 6.dp).inset(CircleShape).padding(4.dp), BiasAlignment(place, 0f)) {
        Box(Modifier.size(28.dp).raised(CircleShape, MaterialTheme.colorScheme.primaryContainer), Alignment.Center) {
            Icon(if (night.on) Icons.Outlined.DarkMode else Icons.Outlined.LightMode, null, Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

@Composable
fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).raised(CircleShape).clickable(role = Role.Button, onClick = onClick), Alignment.Center) {
        Icon(icon, label)
    }
}

enum class Tone { Main, Soft, Quiet }

@Composable
fun GastonButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tone: Tone = Tone.Main, icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val (back, front) = when {
        !enabled -> colors.surfaceContainerHigh to colors.onSurfaceVariant
        tone == Tone.Main -> colors.primary to colors.onPrimary
        tone == Tone.Soft -> colors.primaryContainer to colors.onPrimaryContainer
        else -> Color.Transparent to colors.onSurface
    }
    val shape = RoundedCornerShape(28.dp)
    val surface = if (enabled && tone != Tone.Quiet) Modifier.raised(shape, back) else Modifier.clip(shape).background(back)
    Row(
        modifier.then(surface).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = if (tone == Tone.Main) 56.dp else 48.dp).padding(horizontal = 20.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = front)
        Text(text, color = front, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.padding(top = 16.dp, bottom = 6.dp).semantics { heading() },
    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
fun EmptyPage(icon: ImageVector, title: String, text: String, action: @Composable () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        Box(Modifier.size(128.dp).inset(CircleShape), Alignment.Center) {
            Icon(icon, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(text, Modifier.padding(horizontal = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        action()
    }
}

@Composable
fun OfflineBanner(state: GastonState, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).inset(RoundedCornerShape(20.dp)).padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Icon(Icons.Outlined.CloudOff, null)
        Text(state.readAt?.let { "Hors ligne, dernière synchro ${ago(it, parisNow())}" } ?: "Hors ligne : Gaston ne répond pas.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        GastonButton("Réessayer", onRetry, tone = Tone.Quiet)
    }
}

/** The dashed frame that tells a proposal of Gaston from what is already true. */
@Composable
fun ProposalFrame(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val line = MaterialTheme.colorScheme.primary
    val back = LocalExtras.current.proposal
    Column(
        modifier.fillMaxWidth().drawBehind {
            val radius = CornerRadius(24.dp.toPx())
            drawRoundRect(back, cornerRadius = radius)
            drawRoundRect(line, cornerRadius = radius,
                style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))))
        }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

/** Gaston's soft pebble, at rest. */
@Composable
fun GastonMark(size: Dp, modifier: Modifier = Modifier, mood: Mood = Mood.Resting) {
    val extras = LocalExtras.current
    // Still at rest. The phone's "remove animations" setting stops the movement too.
    val moving = if (mood == Mood.Resting) null else rememberInfiniteTransition(label = "Gaston")
    val beat = moving?.animateFloat(0f, 1f, infiniteRepeatable(tween(if (mood == Mood.Listening) 700 else 1_400), RepeatMode.Reverse), label = "beat")
    Box(modifier.size(size).graphicsLayer {
        val at = beat?.value ?: 0f
        if (mood == Mood.Listening) { scaleX = 1f + .12f * at; scaleY = scaleX }
        if (mood == Mood.Thinking) { rotationZ = 40f * at - 20f; scaleY = 1f - .08f * at }
    }.clip(Pebble).drawBehind {
        drawRect(Brush.radialGradient(0f to extras.avatarLight, 0.6f to extras.avatarMid, 1f to extras.avatarDark,
            center = Offset(this.size.width * .32f, this.size.height * .28f), radius = this.size.width * .95f))
    })
}

enum class Mood { Resting, Listening, Thinking }

val Pebble: Shape = GenericShape { size, _ ->
    val (w, h) = size.width to size.height
    moveTo(w * .5f, 0f)
    cubicTo(w * .85f, 0f, w, h * .3f, w, h * .58f)
    cubicTo(w, h * .85f, w * .75f, h, w * .46f, h)
    cubicTo(w * .18f, h, 0f, h * .78f, 0f, h * .46f)
    cubicTo(0f, h * .16f, w * .2f, 0f, w * .5f, 0f)
    close()
}

/** The dish as Gaston drew it. Nothing is shown for an unreadable drawing. */
@Composable
fun DishPicture(shapes: List<DrawnShape>, modifier: Modifier = Modifier) {
    val drawn: List<Pair<DrawnShape, Path>> = remember(shapes) {
        runCatching {
            shapes.map { shape ->
                shape to PathParser().parsePathString(shape.path).toPath()
                    .apply { fillType = if (shape.evenOdd) PathFillType.EvenOdd else PathFillType.NonZero }
            }
        }.getOrDefault(emptyList())
    }
    Canvas(modifier) {
        scale(size.minDimension / 100f, pivot = Offset.Zero) {
            for ((shape, path) in drawn) withTransform({
                for (move in shape.moves) {
                    val a = move.values.getOrElse(0) { 0f }
                    when (move.kind) {
                        "translate" -> translate(a, move.values.getOrElse(1) { 0f })
                        "scale" -> scale(a, move.values.getOrElse(1) { a }, Offset.Zero)
                        "rotate" -> rotate(a, Offset(move.values.getOrElse(1) { 0f }, move.values.getOrElse(2) { 0f }))
                    }
                }
            }) {
                shape.fill?.let { drawPath(path, Color(it), shape.alpha) }
                shape.stroke?.let {
                    drawPath(path, Color(it), shape.alpha, Stroke(shape.strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

/** Two views of the same tab. */
@Composable
fun Segments(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(28.dp)
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).inset(shape).padding(4.dp).selectableGroup()) {
        labels.forEachIndexed { index, label ->
            val on = index == selected
            Row(
                Modifier.weight(1f).then(if (on) Modifier.raised(shape, colors.primaryContainer) else Modifier.clip(shape))
                    .selectable(on, role = Role.Tab) { onSelect(index) }.heightIn(min = 48.dp),
                Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically,
            ) {
                if (on) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = colors.onPrimaryContainer)
                Text(label, color = if (on) colors.onPrimaryContainer else colors.onSurface, style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** A choice among several: a filter, a category. */
@Composable
fun Choice(label: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    Row(
        (if (on) Modifier.raised(shape, colors.primaryContainer) else Modifier.inset(shape)).toggleable(on, role = Role.Checkbox) { onClick() }
            .heightIn(min = 48.dp).padding(horizontal = 16.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        if (on) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = colors.onPrimaryContainer)
        Text(label, color = if (on) colors.onPrimaryContainer else colors.onSurface, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A field pressed into the page. [mark] sits at its end, for instance what Gaston estimated. */
@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, hint: String = label, lines: Int = 1,
    max: Int = 1000, keyboard: KeyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences), mark: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value, { onChange(it.take(max)) }, modifier.semantics { contentDescription = label }, singleLine = lines == 1, minLines = lines,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface), cursorBrush = SolidColor(colors.primary),
        keyboardOptions = keyboard,
        decorationBox = { field ->
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).inset(RoundedCornerShape(20.dp)).padding(16.dp, 12.dp),
                Arrangement.spacedBy(8.dp), if (lines == 1) Alignment.CenterVertically else Alignment.Top) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(hint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    field()
                }
                mark?.invoke()
            }
        },
    )
}

@Composable
fun BackTitle(title: String, onBack: () -> Unit, icon: ImageVector = Icons.AutoMirrored.Outlined.ArrowBack, actions: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        RoundButton(icon, "Retour", onBack)
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        actions()
    }
}
