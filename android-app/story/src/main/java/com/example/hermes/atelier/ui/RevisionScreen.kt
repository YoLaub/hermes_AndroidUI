package com.example.hermes.atelier.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.hermes.atelier.AtelierViewModel
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.data.Revision
import com.example.hermes.atelier.data.RevisionChange

/** On the story's screens: a change is being prepared, or waits for the person. */
@Composable
fun RevisionLine(revision: Revision, open: () -> Unit) {
    val text = when (revision.status) {
        "pending" -> "Changement en préparation…"
        "failed" -> "Le changement s'est arrêté en route"
        else -> "Un changement attend ta décision"
    }
    Item(text, open, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), bordered = true)
}

@Composable
fun ColumnScope.ReviseScreen(vm: AtelierViewModel, book: Notebook, draft: String) {
    Header("Changer tout un pan", book.story.title, book.story, vm::back)
    val revision = book.revision ?: return Ask(vm, draft)
    when (revision.status) {
        "pending" -> {
            Middle {
                Text("« ${revision.request} »", style = Type.Heading, color = palette.ink)
                AgentLine("L'agent relit toute l'histoire : ${revision.done} sur ${revision.total}", strong = true)
                Text("Plusieurs minutes pour une longue histoire. Tu peux quitter l'app. Rien n'est changé pour l'instant.", style = Type.Body, color = palette.muted)
            }
            Bottom { Tap("Abandonner", { vm.applyRevision(revision.id, emptyList()) }, Modifier.fillMaxWidth(), Look.Outline, enabled = !vm.busy) }
        }
        "failed" -> {
            Middle {
                Text("« ${revision.request} »", style = Type.Heading, color = palette.ink)
                Text("L'agent s'est arrêté à ${revision.done} sur ${revision.total}. Ce qu'il a déjà préparé est gardé.", style = Type.Body, color = palette.ink)
            }
            Bottom {
                Tap("Reprendre", { vm.retryRevision(revision.id) }, Modifier.fillMaxWidth(), enabled = !vm.busy)
                Tap("Abandonner", { vm.applyRevision(revision.id, emptyList()) }, Modifier.fillMaxWidth(), Look.Outline, enabled = !vm.busy)
            }
        }
        else -> Ready(vm, revision)
    }
}

@Composable
private fun ColumnScope.Ask(vm: AtelierViewModel, draft: String) {
    var text by rememberSaveable { mutableStateOf(draft) }
    Middle {
        Text("Dis ce qui change. L'agent relit toute l'histoire et te montre chaque modification avant de l'écrire.", style = Type.Body, color = palette.muted)
        LabelledField(text, { text = it }, "Ce qui change", "Retire l'enfant. Ou : l'enfant devient un frère adulte.")
    }
    Bottom { Tap("Préparer le changement", { vm.revise(text) }, Modifier.fillMaxWidth(), enabled = !vm.busy && text.isNotBlank()) }
}

@Composable
private fun ColumnScope.Ready(vm: AtelierViewModel, revision: Revision) {
    // What the person unticks, not what they keep: everything is ticked at first.
    var left by rememberSaveable(revision.id) { mutableStateOf(listOf<String>()) }
    val chosen = revision.changes.map { it.id } - left.toSet()
    Middle {
        Text("« ${revision.request} »", style = Type.Heading, color = palette.ink)
        if (revision.summary.isNotBlank()) Text(revision.summary, style = Type.Body, color = palette.ink)
        if (revision.changes.isEmpty()) Text("L'agent n'a rien trouvé à changer.", style = Type.Body, color = palette.muted)
        else Text("Touche une modification pour la garder comme avant.", style = Type.Small, color = palette.muted)
        revision.changes.forEach { change ->
            Change(change, change.id in chosen) { left = if (change.id in left) left - change.id else left + change.id }
        }
    }
    Bottom {
        if (revision.changes.isNotEmpty()) Tap("Appliquer (${chosen.size} sur ${revision.changes.size})", { vm.applyRevision(revision.id, chosen) }, Modifier.fillMaxWidth(), enabled = !vm.busy && chosen.isNotEmpty())
        Tap("Abandonner", { vm.applyRevision(revision.id, emptyList()) }, Modifier.fillMaxWidth(), Look.Outline, enabled = !vm.busy)
    }
}

@Composable
private fun Change(change: RevisionChange, chosen: Boolean, toggle: () -> Unit) {
    val detail = change.fields.joinToString("\n\n") { field ->
        listOfNotNull(field.label, field.before.ifBlank { null }?.let { "Avant : $it" }, field.after.ifBlank { null }?.let { "Après : $it" }).joinToString("\n")
    }
    Item(if (change.remove) "Retirer : ${change.title}" else change.title, toggle, detail = detail.ifBlank { null }, bordered = true, chosen = chosen,
        before = { Icon(if (chosen) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank, if (chosen) "Cochée" else "Décochée", tint = palette.accent) })
}
