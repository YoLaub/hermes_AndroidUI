package com.example.hermes.atelier.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.hermes.atelier.AtelierViewModel
import com.example.hermes.atelier.Screen
import com.example.hermes.atelier.SheetKind
import com.example.hermes.atelier.data.Left
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.data.Progress
import com.example.hermes.atelier.firstSize
import com.example.hermes.atelier.formatName
import com.example.hermes.atelier.nextSize

private val STAGES = listOf("core", "format", "plan", "description")
private const val TO_DESCRIBE_SHOWN = 5

/** Under the tabs of a story: how far it is, and the way to what is left. */
@Composable
fun ProgressLine(progress: Progress, onClick: () -> Unit) = Row(
    Modifier.padding(16.dp, 4.dp).fillMaxWidth().defaultMinSize(minHeight = 48.dp).clip(Shapes.Item)
        .clickable(onClickLabel = "Voir l'avancement", role = Role.Button, onClick = onClick).padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    val here = if (!progress.complete) STAGES.indexOf(progress.stage) else if (progress.toDescribe.isNotEmpty() || progress.sheetsLeft.isNotEmpty()) STAGES.lastIndex else STAGES.size
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        STAGES.indices.forEach { index ->
            Box(Modifier.width(18.dp).height(6.dp).clip(CircleShape).background(if (index < here) palette.accent else if (index == here) palette.muted else palette.line))
        }
    }
    Text(progress.line, Modifier.weight(1f), style = Type.SmallStrong, color = palette.ink)
    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = palette.muted)
}

@Composable
fun ColumnScope.ProgressScreen(vm: AtelierViewModel, book: Notebook) {
    val progress = book.progress ?: return
    val story = book.story
    Header("Avancement", story.title, story, vm::back)
    Middle {
        Text(progress.line, style = Type.Heading, color = palette.ink)
        if (progress.complete) Text(if (progress.toDescribe.isEmpty() && progress.sheetsLeft.isEmpty()) "Tu peux t'arrêter là, ou approfondir ce que tu veux : rien ne se ferme."
            else "Le plan tient. Il reste à dire à quoi tout cela ressemble, pour pouvoir le fabriquer. Tu peux aussi t'arrêter là.", style = Type.Body, color = palette.muted)

        SectionTitle("1. Le cœur")
        progress.core.forEach { point -> Point(point.text, point.known, if (point.known) null else "Pas encore dit") }

        SectionTitle("2. La forme")
        Point(formatName(story.format), story.format != null, null)

        SectionTitle("3. Le plan")
        if (story.format == null) Text("Il s'ouvre une fois la forme choisie.", style = Type.Body, color = palette.muted)
        else {
            Point(if (progress.scenes > 1) "${progress.scenes} scènes" else "${progress.scenes} scène", progress.scenes >= (progress.target ?: 1),
                progress.target?.let { "Taille visée : $it" })
            if (progress.paths > 0) Point("${progress.pathsClosed} chemins sur ${progress.paths} reliés", progress.pathsClosed == progress.paths, null)
        }

        if (progress.left.isNotEmpty()) {
            SectionTitle(if (progress.left.size == 1) "Il reste 1 point" else "Il reste ${progress.left.size} points")
            progress.left.forEach { left -> Item(left.text, if (left.kind == "size" || vm.busy) null else ({ open(vm, book, left) })) }
        }

        val families = SheetKind.entries.filter { (progress.sheets[it.key]?.total ?: 0) > 0 }
        if (families.isNotEmpty()) SectionTitle("4. Les fiches")
        families.forEach { kind ->
            val family = progress.sheets.getValue(kind.key)
            Item(kind.plural, { vm.go(Screen.Sheets(kind)) }, detail = "${family.done} sur ${family.total} ${if (family.done > 1) "faites" else "faite"}")
        }

        if (progress.described + progress.toDescribe.size > 0) {
            SectionTitle("${if (families.isEmpty()) 4 else 5}. La description des scènes")
            Point("${progress.described} sur ${progress.scenes} ${if (progress.described > 1) "décrites" else "décrite"}", progress.toDescribe.isEmpty(), "Ambiance, décor, tenues, objets, armes, sons")
            progress.toDescribe.take(TO_DESCRIBE_SHOWN).forEach { left -> Item(left.text, if (vm.busy) null else ({ open(vm, book, left) })) }
            (progress.toDescribe.size - TO_DESCRIBE_SHOWN).takeIf { it > 0 }?.let { Text(if (it > 1) "Et $it autres scènes." else "Et 1 autre scène.", style = Type.Small, color = palette.muted) }
        }

        if (story.format != null) {
            var size by rememberSaveable(progress.target) { mutableIntStateOf(progress.target ?: maxOf(firstSize(story.format, null), progress.scenes)) }
            SectionTitle(if (progress.target != null) "Changer la taille" else if (story.format == "game") "Viser une taille, si tu veux" else "Choisir une taille")
            SizePicker(size) { size = it }
            if (size != progress.target) Tap("Viser $size ${if (size > 1) "scènes" else "scène"}", { vm.chooseSize(size) }, Modifier.fillMaxWidth(), Look.Soft, enabled = !vm.busy)
        }
    }
    if (progress.complete && story.state != "done") Bottom {
        Tap("Exporter", { vm.go(Screen.Export) }, Modifier.fillMaxWidth(), Look.Soft)
        val next = book.scenes.firstOrNull { it.id == progress.toDescribe.firstOrNull()?.sceneId }
        if (next != null) Tap("Décrire les scènes avec l'agent", { vm.describe(next.title) }, Modifier.fillMaxWidth(), enabled = !vm.busy)
        val sheet = progress.sheetsLeft.firstOrNull().takeIf { next == null }
        if (sheet != null) Tap("Faire les fiches avec l'agent", { vm.describe(SheetKind.of(sheet.sheetKind), sheet.name) }, Modifier.fillMaxWidth(), enabled = !vm.busy)
        Tap("Terminer l'histoire", { vm.setState(story.id, "done") { vm.back() } }, Modifier.fillMaxWidth(), if (next != null || sheet != null) Look.Outline else Look.Main, enabled = !vm.busy)
        if (next == null && sheet == null) Tap("Continuer à approfondir", vm::back, Modifier.fillMaxWidth(), Look.Soft)
    }
}

/** What can be settled by hand opens there; the rest is talked over with the agent. */
private fun open(vm: AtelierViewModel, book: Notebook, left: Left) {
    val scene = book.scenes.firstOrNull { it.id == left.sceneId }
    when {
        left.kind == "format" -> vm.go(Screen.ChooseFormat)
        left.kind in listOf("fields", "describe") && scene != null -> vm.go(Screen.EditScene(scene))
        left.kind == "path" -> vm.go(Screen.MissingScene(left))
        else -> vm.discuss(left)
    }
}

@Composable
private fun Point(text: String, done: Boolean, detail: String?) = Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).semantics(true) { },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    if (done) Icon(Icons.Rounded.Check, "Fait", Modifier.width(24.dp), tint = palette.accent)
    else Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { Box(Modifier.width(10.dp).height(10.dp).clip(CircleShape).background(palette.line)) }
    Column {
        Text(text, style = Type.Body, color = palette.ink)
        detail?.let { Text(it, style = Type.Small, color = palette.muted) }
    }
}

@Composable
fun SizePicker(size: Int, onChange: (Int) -> Unit) = Row(Modifier.fillMaxWidth().clip(Shapes.Item).background(palette.card).padding(4.dp),
    verticalAlignment = Alignment.CenterVertically) {
    IconTap(Icons.Rounded.Remove, "Moins de scènes", { onChange(nextSize(size, -1)) }, enabled = size > 1)
    Text(if (size > 1) "Environ $size scènes" else "1 scène", Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        style = Type.Strong, color = palette.ink, textAlign = TextAlign.Center)
    IconTap(Icons.Rounded.Add, "Plus de scènes", { onChange(nextSize(size, 1)) }, enabled = size < 300)
}

@Composable
fun ColumnScope.MissingSceneScreen(vm: AtelierViewModel, book: Notebook, left: Left) {
    val to = left.to ?: return
    Header("Scène manquante", book.story.title, book.story, vm::back)
    Middle {
        Text(left.text, style = Type.Heading, color = palette.ink)
        Text("Écris-la avec l'agent, ou fais mener ces chemins à une scène qui existe déjà.", style = Type.Body, color = palette.muted)
        SectionTitle("Mener plutôt à")
        book.scenes.forEach { scene -> Item(scene.title, if (vm.busy) null else ({ vm.link(to, scene.id) }), detail = scene.changes.ifBlank { null }, bordered = true) }
    }
    Bottom { Tap("L'écrire avec l'agent", { vm.discuss(left) }, Modifier.fillMaxWidth(), enabled = !vm.busy) }
}
