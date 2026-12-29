package com.example.hermes.atelier.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.hermes.atelier.AtelierViewModel
import com.example.hermes.atelier.Screen
import com.example.hermes.atelier.SheetKind
import com.example.hermes.atelier.data.Entry
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.data.Scene
import com.example.hermes.atelier.data.StoryApi
import com.example.hermes.atelier.dayOf
import com.example.hermes.atelier.detailsFor

private val SECTIONS = listOf("core" to "Le cœur", "character" to "Personnages", "place" to "Lieux", "rule" to "Règles", "decision" to "Décisions", "gap" to "À trouver")
private val CORE = mapOf("envie" to "Qui veut quoi", "obstacle" to "Ce qui l'empêche", "bascule" to "Ce qui change", "fin" to "La fin")

@Composable
fun ColumnScope.NotebookTab(vm: AtelierViewModel, book: Notebook) = Middle {
    SheetsLinks(vm, book)
    if (book.entries.isEmpty()) Text("Ce que tu dis à l'agent s'écrira ici.", style = Type.Body, color = palette.muted)
    for ((kind, title) in SECTIONS) {
        val entries = book.entries.filter { it.kind == kind }
        if (entries.isEmpty()) continue
        SectionTitle(title)
        entries.forEach { entry -> Item(entry.content, { vm.go(Screen.EditEntry(entry.id, kind, entry.content)) }, detail = detailOf(entry)) }
    }
    if (book.ideas.isNotEmpty()) SectionTitle("Idées rangées ici")
    book.ideas.forEach { Item("« ${it.text} »", null, detail = dayOf(it.createdAt)) }
    Tap("Ajouter", { vm.go(Screen.EditEntry(null, "decision", "")) }, Modifier.fillMaxWidth(), Look.Outline, icon = Icons.Rounded.Add)
}

private fun detailOf(entry: Entry): String = listOfNotNull(
    if (entry.kind == "core") CORE[entry.title.lowercase()] else entry.title.ifBlank { null },
    if (entry.certainty == "maybe") "à confirmer" else null,
    if (entry.origin == "person") "de toi" else "proposé par l'agent, gardé par toi",
).joinToString(" · ")

@Composable
fun ColumnScope.EntryScreen(vm: AtelierViewModel, screen: Screen.EditEntry) {
    var text by rememberSaveable { mutableStateOf(screen.text) }
    var kind by rememberSaveable { mutableStateOf(screen.kind) }
    val entry = vm.book?.entries?.firstOrNull { it.id == screen.id }
    Header(if (screen.id == null) "Ajouter au carnet" else SECTIONS.first { it.first == kind }.second, onBack = vm::back)
    Middle {
        LabelledField(text, { text = it }, "Contenu")
        entry?.quote?.takeIf { it.isNotBlank() }?.let {
            Text("Tu l'as dit", style = Type.SmallStrong, color = palette.muted)
            Text("« $it »", style = Type.Large, color = palette.ink)
        }
        if (entry?.origin == "agent_accepted") Text("Proposé par l'agent, gardé par toi.", style = Type.Small, color = palette.muted)
        if (screen.id == null) { SectionTitle("Où le ranger"); SECTIONS.forEach { (id, name) -> Item(name, { kind = id }, bordered = true, chosen = kind == id) } }
    }
    Bottom {
        Tap("Enregistrer", { vm.saveEntry(screen.id, kind, text) }, Modifier.fillMaxWidth(), enabled = !vm.busy && text.isNotBlank() && text != screen.text)
        screen.id?.let { Tap("Retirer du carnet", { vm.removeEntry(it) }, Modifier.fillMaxWidth(), Look.Outline, enabled = !vm.busy) }
    }
}

@Composable
fun ColumnScope.PlanTab(vm: AtelierViewModel, book: Notebook) {
    var moving by rememberSaveable { mutableStateOf(false) }
    val format = book.story.format
    if (format == null) {
        Middle {
            Text("Le plan attend un format", style = Type.Heading, color = palette.ink)
            Text("Une nouvelle et une série ne se découpent pas pareil. Choisis le format et le plan s'ouvre.", style = Type.Body, color = palette.muted)
        }
        Bottom { Tap("Choisir un format", { vm.go(Screen.ChooseFormat) }, Modifier.fillMaxWidth()) }
        return
    }
    Middle {
        if (book.scenes.isEmpty()) Text("Aucune scène pour l'instant. L'agent t'en proposera, ou ajoute la tienne.", style = Type.Body, color = palette.muted)
        var act: Int? = null
        var sequence: String? = null
        book.scenes.forEachIndexed { index, scene ->
            if (format == "film" && scene.act != null && scene.act != act) {
                act = scene.act; sequence = null
                Text("Acte ${scene.act}", Modifier.semantics { heading() }, style = Type.Heading, color = palette.ink)
            }
            if (format == "film" && !scene.sequence.isNullOrBlank() && scene.sequence != sequence) { sequence = scene.sequence; SectionTitle(scene.sequence) }
            Item(scene.title, if (moving) null else ({ vm.go(Screen.EditScene(scene)) }), detail = scene.changes.ifBlank { scene.summary }.ifBlank { null },
                before = { Text("${index + 1}", Modifier.width(24.dp), style = Type.Small, color = palette.muted) },
                after = if (!moving) null else ({
                    Row {
                        IconTap(Icons.Rounded.KeyboardArrowUp, "Monter ${scene.title}", { vm.moveScene(index, -1) }, enabled = index > 0 && !vm.busy)
                        IconTap(Icons.Rounded.KeyboardArrowDown, "Descendre ${scene.title}", { vm.moveScene(index, 1) }, enabled = index < book.scenes.lastIndex && !vm.busy)
                    }
                }))
        }
        Tap("Changer de format", { vm.go(Screen.ChooseFormat) }, Modifier.fillMaxWidth(), Look.Outline)
    }
    Bottom {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tap("Ajouter une scène", { vm.go(Screen.EditScene(Scene(title = ""))) }, Modifier.weight(1f), Look.Soft)
            if (book.scenes.size > 1) Tap(if (moving) "Terminé" else "Réordonner", { moving = !moving }, Modifier.weight(1f), Look.Outline)
        }
    }
}

private val SceneDetails = Saver<Scene, String>({ StoryApi.json.encodeToString(Scene.serializer(), it) }, { StoryApi.json.decodeFromString(Scene.serializer(), it) })

@Composable
fun ColumnScope.SceneScreen(vm: AtelierViewModel, screen: Screen.EditScene) {
    val scene = screen.scene
    var title by rememberSaveable { mutableStateOf(scene.title) }
    var summary by rememberSaveable { mutableStateOf(scene.summary) }
    var place by rememberSaveable { mutableStateOf(scene.place) }
    var who by rememberSaveable { mutableStateOf(scene.who.joinToString(", ")) }
    var wants by rememberSaveable { mutableStateOf(scene.wants) }
    var changes by rememberSaveable { mutableStateOf(scene.changes) }
    var notes by rememberSaveable { mutableStateOf(scene.notes) }
    var act by rememberSaveable { mutableStateOf(scene.act) }
    var sequence by rememberSaveable { mutableStateOf(scene.sequence.orEmpty()) }
    var described by rememberSaveable(stateSaver = SceneDetails) { mutableStateOf(scene) }
    val edited = described.copy(title = title, summary = summary, place = place, who = who.split(",").map { it.trim() }.filter { it.isNotEmpty() },
        wants = wants, changes = changes, notes = notes, act = act, sequence = sequence.ifBlank { null })
    val unchanged = edited == scene.copy(sequence = scene.sequence?.ifBlank { null })  // the relay sends "" for none
    Header(scene.title.ifBlank { "Nouvelle scène" }, onBack = vm::back)
    Middle {
        LabelledField(title, { title = it }, "Titre")
        LabelledField(summary, { summary = it }, "Ce qui se passe")
        LabelledField(place, { place = it }, "Lieu")
        LabelledField(who, { who = it }, "Qui est là", "Alice, le vieux monsieur")
        val sheets = vm.book?.sheets.orEmpty().filter { scene.id in it.scenes }
        if (sheets.isNotEmpty()) SectionTitle("Ses fiches")
        sheets.forEach { sheet -> Item(sheet.title, if (unchanged) ({ vm.go(Screen.EditSheet(sheet)) }) else null, detail = SheetKind.of(sheet.kind).boxes.firstNotNullOfOrNull { sheet.boxes[it.key] }) }
        LabelledField(wants, { wants = it }, "Ce que chacun veut")
        LabelledField(changes, { changes = it }, "Ce qui change")
        if (vm.book?.story?.format == "film") {
            SectionTitle("Où dans le film")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..3).forEach { n -> Item("Acte $n", { act = if (act == n) null else n }, Modifier.weight(1f), bordered = true, chosen = act == n) }
            }
            LabelledField(sequence, { sequence = it }, "Séquence")
        }
        SectionTitle("À quoi elle ressemble")
        if (scene.id.isNotEmpty()) Tap("La décrire avec l'agent", { vm.describe(scene.title) }, Modifier.fillMaxWidth(), Look.Soft, enabled = !vm.busy && unchanged)
        detailsFor(vm.book?.story?.format).forEach { detail ->
            LabelledField(detail.of(described), { described = detail.into(described, it) }, detail.label, detail.hint)
        }
        LabelledField(notes, { notes = it }, "Notes")
    }
    Bottom {
        Tap("Enregistrer", { vm.saveScene(edited) }, Modifier.fillMaxWidth(), enabled = !vm.busy && title.isNotBlank() && !unchanged)
        if (scene.id.isNotEmpty()) Tap("Retirer du plan", { vm.removeScene(scene.id) }, Modifier.fillMaxWidth(), Look.Outline, enabled = !vm.busy)
    }
}

@Composable
fun ColumnScope.HistoryScreen(vm: AtelierViewModel, book: Notebook) {
    Header("Échanges passés", book.story.title, book.story, vm::back)
    Middle {
        var day = ""
        book.turns.filter { it.text.isNotBlank() || it.question.isNotBlank() }.forEach { turn ->
            dayOf(turn.createdAt).takeIf { it != day }?.let { day = it; SectionTitle(it) }
            if (turn.author == "person") Said(turn.text)
            else Column { AgentLine("Agent"); Text("${turn.text} ${turn.question}".trim(), style = Type.Body, color = palette.ink) }
        }
    }
    Bottom { Tap("Revenir à la question", vm::back, Modifier.fillMaxWidth(), Look.Soft) }
}
