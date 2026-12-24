package com.example.hermes.atelier.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.hermes.atelier.data.Story
import com.example.hermes.atelier.initialOf
import com.example.hermes.atelier.markOf

private val SEED = PathParser()
    .parsePathString("M50 6C78 8 94 28 90 52C87 78 66 92 44 89C20 86 8 68 11 46C14 22 28 5 50 6Z").toPath()

/** The agent's sign. Always beside a word that says the same thing. */
@Composable
fun Seed(size: Dp = 16.dp) {
    val colour = palette.accent
    Canvas(Modifier.size(size)) { scale(this.size.width / 100f, Offset.Zero) { drawPath(SEED, colour) } }
}

/** A story's mark: colour, pattern and initial together, so that none is needed alone. */
@Composable
fun StoryMark(story: Story, size: Dp = 40.dp) {
    val p = palette
    val mark = markOf(story.mark)
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(p.marks[mark.colour]).clearAndSetSemantics { },
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val unit = this.size.width / 40f
            val ink = p.onMark.copy(alpha = 0.55f)
            when (mark.pattern) {
                0 -> for (x in listOf(8f, 32f)) for (y in listOf(8f, 32f)) drawCircle(ink, 2.5f * unit, Offset(x * unit, y * unit))
                1 -> for (y in listOf(6f, 31f)) drawRect(ink, Offset(0f, y * unit), Size(40 * unit, 3 * unit))
                2 -> drawCircle(ink, 16f * unit, style = Stroke(2.5f * unit))
                else -> for (x in listOf(5f, 32f)) drawRect(ink, Offset(x * unit, 0f), Size(3 * unit, 40 * unit))
            }
        }
        Text(initialOf(story.title), style = Type.Strong, color = p.onMark)
    }
}

@Composable
fun Header(title: String, subtitle: String? = null, story: Story? = null, onBack: (() -> Unit)?, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (onBack != null) IconTap(Icons.AutoMirrored.Rounded.ArrowBack, "Retour", onBack)
        story?.let { StoryMark(it, 36.dp) }
        Column(Modifier.weight(1f).padding(start = if (onBack == null) 8.dp else 0.dp).semantics(true) { heading() }) {
            Text(title, style = if (story == null) Type.Heading else Type.Large.copy(fontWeight = Type.Strong.fontWeight), color = palette.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = Type.Small, color = palette.muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        actions()
    }
}

@Composable
fun IconTap(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true, filled: Boolean = false) {
    val p = palette
    Box(Modifier.size(48.dp).clip(CircleShape).background(if (filled) (if (enabled) p.accent else p.soft) else Color.Transparent)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (filled && enabled) p.onAccent else if (enabled) p.ink else p.muted)
    }
}

enum class Look { Main, Soft, Outline, Danger }

@Composable
fun Tap(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, look: Look = Look.Main, enabled: Boolean = true, icon: ImageVector? = null) {
    val p = palette
    val (back, front) = when {
        !enabled -> p.soft to p.muted
        look == Look.Main -> p.accent to p.onAccent
        look == Look.Soft -> p.soft to p.ink
        look == Look.Danger -> Color.Transparent to p.error
        else -> Color.Transparent to p.ink
    }
    val border = if (enabled && (look == Look.Outline || look == Look.Danger)) Modifier.border(1.dp, if (look == Look.Danger) p.error else p.line, Shapes.Button) else Modifier
    Row(modifier.defaultMinSize(minHeight = 52.dp).clip(Shapes.Button).background(back).then(border)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        icon?.let { Icon(it, null, tint = front) }
        Text(text, style = Type.Strong, color = front, textAlign = TextAlign.Center)
    }
}

/** A row that opens something. */
@Composable
fun Item(text: String, onClick: (() -> Unit)?, modifier: Modifier = Modifier, detail: String? = null, before: (@Composable () -> Unit)? = null,
         after: (@Composable () -> Unit)? = null, bordered: Boolean = false, chosen: Boolean = false) {
    val p = palette
    val border = when { chosen -> Modifier.border(2.dp, p.accent, Shapes.Item); bordered -> Modifier.border(1.dp, p.line, Shapes.Item); else -> Modifier }
    Row(modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).clip(Shapes.Item).background(p.card).then(border)
        .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
        .semantics { if (chosen) selected = true }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        before?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text, style = Type.Body, color = p.ink)
            detail?.let { Text(it, style = Type.Small, color = p.muted) }
        }
        if (after != null) after() else if (onClick != null && !bordered) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = p.muted)
    }
}

@Composable
fun SectionTitle(text: String) = Text(text, Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() }, style = Type.SmallStrong, color = palette.muted)

@Composable
fun AgentLine(text: String, strong: Boolean = false) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Seed()
    Text(text, style = if (strong) Type.SmallStrong else Type.Small, color = if (strong) palette.ink else palette.muted)
}

/** What the person wrote, as they wrote it. */
@Composable
fun Said(text: String) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
    Column(Modifier.fillMaxWidth(0.88f).clip(RoundedCornerShape(18.dp, 6.dp, 18.dp, 18.dp)).background(palette.soft).padding(16.dp, 12.dp)) {
        Text("Toi", style = Type.Small, color = palette.muted)
        Text(text, style = Type.Large, color = palette.ink)
    }
}

/** The dashed frame of everything the agent proposes: nothing in it is in the notebook yet. */
@Composable
fun ProposalFrame(content: @Composable ColumnScope.() -> Unit) {
    val p = palette
    Column(Modifier.fillMaxWidth().clip(Shapes.Card).background(p.card).drawBehind {
        val wide = CornerRadius(28.dp.toPx()); val tight = CornerRadius(12.dp.toPx()); val inset = 1.dp.toPx()
        val path = Path().apply { addRoundRect(RoundRect(inset, inset, size.width - inset, size.height - inset, wide, tight, wide, tight)) }
        drawPath(path, p.accent, style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))))
    }.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

@Composable
fun Field(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, hint: String = "", style: TextStyle = Type.Large,
          singleLine: Boolean = false, transformation: VisualTransformation = VisualTransformation.None, keyboard: KeyboardOptions = TEXT) {
    val p = palette
    BasicTextField(value, onChange, modifier.semantics { contentDescription = label }, textStyle = style.copy(color = p.ink), singleLine = singleLine,
        cursorBrush = SolidColor(p.accent), visualTransformation = transformation, keyboardOptions = keyboard) { inner ->
        Box { if (value.isEmpty()) Text(hint, Modifier.clearAndSetSemantics { }, style = style, color = p.muted); inner() }
    }
}

val TEXT = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)

@Composable
fun LabelledField(value: String, onChange: (String) -> Unit, label: String, hint: String = "", singleLine: Boolean = false,
                  transformation: VisualTransformation = VisualTransformation.None, keyboard: KeyboardOptions = TEXT) =
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, Modifier.clearAndSetSemantics { }, style = Type.Small, color = palette.muted)
        Field(value, onChange, label, Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp).clip(Shapes.Item).background(palette.card)
            .border(2.dp, palette.line, Shapes.Item).padding(16.dp), hint, singleLine = singleLine, transformation = transformation, keyboard = keyboard)
    }

/** The scrolling middle of a screen. */
@Composable
fun ColumnScope.Middle(padding: PaddingValues = PaddingValues(16.dp, 8.dp), content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

/** The actions within reach of the thumb. */
@Composable
fun Bottom(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
