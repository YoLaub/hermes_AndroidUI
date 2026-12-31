package com.example.hermes.atelier.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.hermes.atelier.AtelierViewModel
import com.example.hermes.atelier.Screen
import com.example.hermes.atelier.SheetKind
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.data.Sheet
import com.example.hermes.atelier.data.StoryApi

private fun scenesText(count: Int) = when (count) { 0 -> "dans aucune scène"; 1 -> "dans 1 scène"; else -> "dans $count scènes" }

/** The way to the sheets, at the top of the notebook. */
@Composable
fun SheetsLinks(vm: AtelierViewModel, book: Notebook) {
    if (book.story.format == null && book.sheets.isEmpty()) return
    SectionTitle("Fiches")
    SheetKind.entries.forEach { kind ->
        val made = book.sheets.count { it.kind == kind.key }
        if (!kind.shownIn(book.story.format, made)) return@forEach
        val family = book.progress?.sheets?.get(kind.key)
        val detail = if (family != null && family.total > 0) "${family.done} sur ${family.total} ${if (family.done > 1) "faites" else "faite"}"
            else if (made > 0) "$made ${if (made > 1) "fiches" else "fiche"}" else "Aucune fiche"
        Item(kind.plural, { vm.go(Screen.Sheets(kind)) }, detail = detail)
    }
}

@Composable
fun ColumnScope.SheetsScreen(vm: AtelierViewModel, book: Notebook, kind: SheetKind) {
    val sheets = book.sheets.filter { it.kind == kind.key }
    val left = book.progress?.sheetsLeft.orEmpty().filter { it.sheetKind == kind.key }
    val toOpen = left.filter { it.sheetId == null }
    val rules = kind == SheetKind.Rules
    val foes = kind == SheetKind.Enemy || kind == SheetKind.Boss
    val once = book.namesLeft[kind.namesKey].orEmpty() - toOpen.map { it.name }.toSet()
    fun new(name: String) = Screen.EditSheet(Sheet(kind = kind.key, title = name))
    Header(kind.plural, book.story.title, book.story, vm::back)
    Middle {
        Text(if (rules) "Les règles se disent une fois et valent pour toute l'histoire." else "Une fiche se remplit une fois et sert à toutes les scènes. Corrige-la ici, elle change partout.", style = Type.Body, color = palette.muted)
        if (toOpen.isNotEmpty()) SectionTitle(if (rules) "À faire" else "À faire : ils reviennent dans plusieurs scènes")
        toOpen.forEach { item -> Item(item.name, { vm.go(new(item.name)) }, bordered = true) }
        if (sheets.isNotEmpty() && !rules) SectionTitle("Tes fiches")
        sheets.forEach { sheet ->
            val missing = kind.boxes.filter { it.key in sheet.missing }.joinToString(", ") { it.label.lowercase() }
            Item(sheet.title, { vm.go(Screen.EditSheet(sheet)) }, detail = if (missing.isNotEmpty()) "Il manque : $missing" else if (rules) "Complète" else "Complète · ${scenesText(sheet.scenes.size)}",
                before = if (missing.isEmpty()) ({ Icon(Icons.Rounded.Check, null, tint = palette.accent) }) else null)
        }
        if (once.isNotEmpty()) SectionTitle(if (foes) "Dans les scènes, sans fiche : qui combat le joueur ?" else "Vus une seule fois : une fiche si tu veux")
        once.forEach { name -> Item(name, { vm.go(new(name)) }) }
    }
    Bottom {
        left.firstOrNull()?.let { next -> Tap("Remplir « ${next.name} » avec l'agent", { vm.describe(kind, next.name) }, Modifier.fillMaxWidth(), enabled = !vm.busy) }
        if (!rules || (sheets.isEmpty() && toOpen.isEmpty())) Tap("Ajouter une fiche", { vm.go(new(if (rules) kind.plural else "")) }, Modifier.fillMaxWidth(), Look.Outline, icon = Icons.Rounded.Add)
    }
}

private val SheetDraft = Saver<Sheet, String>({ StoryApi.json.encodeToString(Sheet.serializer(), it) }, { StoryApi.json.decodeFromString(Sheet.serializer(), it) })

@Composable
fun ColumnScope.SheetScreen(vm: AtelierViewModel, book: Notebook, sheet: Sheet) {
    val kind = SheetKind.of(sheet.kind)
    var draft by rememberSaveable(stateSaver = SheetDraft) { mutableStateOf(sheet) }
    val isNew = sheet.id.isEmpty()
    val (needed, others) = kind.boxesFor(book.story.format, sheet.boxes.keys).partition { it.neededFor(book.story.format) }
    val new = when (kind) { SheetKind.Place -> "Nouveau lieu"; SheetKind.Enemy -> "Nouvel ennemi"; SheetKind.Boss -> "Nouveau boss"; else -> "Nouveau personnage" }
    Header(sheet.title.ifBlank { new }, if (isNew) kind.one.replaceFirstChar(Char::uppercase) else null, onBack = vm::back)
    Middle {
        if (kind != SheetKind.Rules) LabelledField(draft.title, { draft = draft.copy(title = it) }, "Nom", singleLine = true)
        if (draft == sheet && sheet.title.isNotBlank()) Tap("La travailler avec l'agent", { vm.describe(kind, sheet.title) }, Modifier.fillMaxWidth(), Look.Soft, enabled = !vm.busy)
        needed.forEach { box -> LabelledField(draft.boxes[box.key].orEmpty(), { draft = draft.copy(boxes = draft.boxes + (box.key to it)) }, box.label, box.hint) }
        SectionTitle("Si tu as une idée")
        others.forEach { box -> LabelledField(draft.boxes[box.key].orEmpty(), { draft = draft.copy(boxes = draft.boxes + (box.key to it)) }, box.label, box.hint) }

        val names = (sheet.names + book.namesLeft[kind.namesKey].orEmpty()).distinct() - sheet.title
        if (names.isNotEmpty()) {
            SectionTitle("Dans les scènes, c'est aussi")
            names.forEach { name ->
                val chosen = name in draft.names
                Item(name, { draft = draft.copy(names = if (chosen) draft.names - name else draft.names + name) }, bordered = true, chosen = chosen)
            }
        }
        val scenes = book.scenes.filter { it.id in sheet.scenes }
        if (scenes.isNotEmpty()) SectionTitle("Ses scènes")
        scenes.forEach { scene -> Item(scene.title, if (draft == sheet) ({ vm.go(Screen.EditScene(scene)) }) else null) }

        if (!isNew && kind != SheetKind.Rules) {
            SectionTitle("Dans toute l'histoire")
            Tap("Retirer ou changer partout", { vm.go(Screen.Revise("Retire « ${sheet.title} » de l'histoire.")) }, Modifier.fillMaxWidth(), Look.Outline, enabled = draft == sheet)
        }

        val turns = kind.turnsInto(book.story.format)
        if (!isNew && turns.isNotEmpty()) {
            SectionTitle("Ce n'est pas la bonne famille ?")
            turns.forEach { other ->
                Tap("En faire ${other.one}", { vm.turnSheet(sheet.id, other) }, Modifier.fillMaxWidth(), Look.Outline, enabled = !vm.busy && draft == sheet)
            }
        }
    }
    Bottom {
        Tap("Enregistrer", { vm.saveSheet(draft) }, Modifier.fillMaxWidth(), enabled = !vm.busy && draft.title.isNotBlank() && (isNew || draft != sheet))
        if (!isNew) Tap("Retirer la fiche", { vm.removeSheet(sheet.id) }, Modifier.fillMaxWidth(), Look.Outline, enabled = !vm.busy)
    }
}
