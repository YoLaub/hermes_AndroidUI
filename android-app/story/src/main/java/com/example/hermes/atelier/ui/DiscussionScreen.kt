package com.example.hermes.atelier.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.hermes.atelier.AtelierViewModel
import com.example.hermes.atelier.Detail
import com.example.hermes.atelier.FORMATS
import com.example.hermes.atelier.Screen
import com.example.hermes.atelier.SheetKind
import com.example.hermes.atelier.Step
import com.example.hermes.atelier.Tab
import com.example.hermes.atelier.data.Advice
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.data.Proposal
import com.example.hermes.atelier.data.Scene
import com.example.hermes.atelier.data.Sheet
import com.example.hermes.atelier.firstSize
import com.example.hermes.atelier.formatName

@Composable
fun ColumnScope.Discussion(vm: AtelierViewModel, book: Notebook) {
    when (val step = vm.step()) {
        null -> Unit
        Step.Start -> {
            Middle {
                SectionTitle("Ton idée")
                book.ideas.forEach { Text("« ${it.text} »", style = Type.Heading, color = palette.ink) }
                Text("L'agent va lire ton idée et te poser une première question.", style = Type.Body, color = palette.muted)
            }
            Bottom { Tap("Commencer", { vm.say("") { } }, Modifier.fillMaxWidth(), enabled = !vm.busy) }
        }
        is Step.Waiting -> {
            Middle {
                if (step.said.isNotBlank()) Said(step.said)
                Column(Modifier.fillMaxWidth().padding(top = 96.dp).semantics(true) { liveRegion = LiveRegionMode.Polite },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Seed(56.dp)
                    Text("L'agent réfléchit", style = Type.Strong, color = palette.ink)
                    Text("Une vingtaine de secondes. Tu peux quitter l'app.", style = Type.Body, color = palette.muted, textAlign = TextAlign.Center)
                }
            }
            Bottom { Tap("Lire le carnet en attendant", { vm.showTab(Tab.Notebook) }, Modifier.fillMaxWidth(), Look.Soft, icon = Icons.AutoMirrored.Rounded.MenuBook) }
        }
        is Step.Failed -> {
            Middle {
                if (step.turn.text.isNotBlank()) Said(step.turn.text)
                Row(Modifier.fillMaxWidth().border(2.dp, palette.error, Shapes.Item).padding(14.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Rounded.Warning, null, tint = palette.error)
                    Text("La réponse de l'agent n'est pas arrivée. Ton message est conservé.", style = Type.Body, color = palette.ink)
                }
            }
            Bottom { Tap("Réessayer", { vm.retry(step.turn.id) }, Modifier.fillMaxWidth(), enabled = !vm.busy) }
        }
        is Step.Noted -> {
            Middle {
                if (step.said.isNotBlank()) Said(step.said)
                AgentLine("L'agent a lu ta réponse")
                if (step.turn.text.isNotBlank()) Text(step.turn.text, style = Type.Large, color = palette.ink)
            }
            Bottom {
                Column(Modifier.fillMaxWidth().heightIn(max = 240.dp).clip(Shapes.Item).background(palette.inverse)
                    .verticalScroll(rememberScrollState()).padding(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Noté dans le carnet", style = Type.SmallStrong, color = palette.onInverse)
                    step.entries.forEach { Text(it.content + if (it.certainty == "maybe") " (à confirmer)" else "", style = Type.Body, color = palette.onInverse) }
                    step.turn.notedDetails.forEach { Text(it, style = Type.Body, color = palette.onInverse) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    step.turn.notedGroup?.let { Tap("Annuler", { vm.undoNote(step.turn.id, it) }, Modifier.weight(1f), Look.Outline, enabled = !vm.busy) }
                    Tap("Continuer", { vm.noteSeen(step.turn.id) }, Modifier.weight(1f))
                }
            }
        }
        is Step.Propose -> Propose(vm, step)
        is Step.ChooseFormat -> FormatChoice(vm, book, step.turn.advice)
        is Step.Ask -> Ask(vm, step, finished = book.progress?.complete == true && book.story.state != "done", storyId = book.story.id)
    }
}

@Composable
private fun ColumnScope.Ask(vm: AtelierViewModel, step: Step.Ask, finished: Boolean, storyId: String) {
    val turn = step.turn
    var text by rememberSaveable(turn.id) { mutableStateOf("") }
    var fromLead by rememberSaveable(turn.id) { mutableStateOf(false) }
    val dictation = rememberDictation(text) { text = it }
    Middle {
        if (turn.text.isNotBlank()) Text(turn.text, style = Type.Body, color = palette.muted)
        turn.warnings.forEach { warning -> Warning(warning) { vm.go(Screen.Revise()) } }
        Spacer(Modifier.weight(1f, fill = false))
        AgentLine("Question de l'agent")
        Text(turn.question, Modifier.semantics { heading() }, style = Type.Question, color = palette.ink)
        if (turn.leads.isNotEmpty() && !fromLead) {
            Text("Ou pars d'une piste, et tords-la", style = Type.Small, color = palette.muted)
            turn.leads.forEach { lead -> Item(lead, { text = lead; fromLead = true }, bordered = true) }
        }
        if (fromLead) Text("Parti d'une piste. Change ce que tu veux avant d'envoyer.", style = Type.Small, color = palette.muted)
    }
    Bottom {
        DictationLine(dictation)
        Row(Modifier.fillMaxWidth().clip(Shapes.Card).background(palette.card).border(2.dp, palette.accent, Shapes.Card).padding(start = 18.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.weight(1f).heightIn(max = 160.dp).padding(vertical = 12.dp)) { Field(text, { text = it }, "Ta réponse", Modifier.fillMaxWidth(), "Réponds avec tes mots") }
            if (dictation.available) IconTap(if (dictation.listening) Icons.Rounded.Stop else Icons.Rounded.Mic, if (dictation.listening) "Arrêter la dictée" else "Dicter", dictation::toggle)
            IconTap(Icons.AutoMirrored.Rounded.ArrowForward, "Envoyer", { vm.say(text) { text = "" } }, enabled = text.isNotBlank() && !vm.busy && !dictation.listening, filled = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (fromLead) Tap("Autres pistes", { text = ""; fromLead = false }, Modifier.weight(1f), Look.Outline)
            if (finished) Tap("Terminer l'histoire", { vm.setState(storyId, "done") }, Modifier.weight(1f), Look.Outline, enabled = !vm.busy)
            Tap("Je ne sais pas", { vm.say("Je ne sais pas.") { } }, Modifier.weight(1f), Look.Soft, enabled = !vm.busy)
        }
    }
}

@Composable
private fun Warning(text: String, treat: () -> Unit) = Column(Modifier.fillMaxWidth().clip(Shapes.Item).background(palette.card).border(2.dp, palette.ink, Shapes.Item).padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.Warning, null, tint = palette.ink)
        Text("Un point à vérifier", style = Type.Strong, color = palette.ink)
    }
    Text(text, style = Type.Body, color = palette.ink)
    Tap("Changer dans toute l'histoire", treat, Modifier.fillMaxWidth(), Look.Outline)
}

private fun kindOf(proposal: Proposal): String = proposal.sheet?.let { SheetKind.of(it.kind).one } ?: when (proposal.kind) {
    "scene" -> if (proposal.scene?.detailsOnly == true) "décrire une scène" else if (proposal.before == null) "une scène à ajouter" else "remplacer une scène"
    "character" -> "un personnage"
    "place" -> "un lieu"
    "rule" -> "une règle"
    "decision" -> "une décision"
    "gap" -> "un point à trouver"
    else -> "le cœur de l'histoire"
}

@Composable
private fun ColumnScope.Propose(vm: AtelierViewModel, step: Step.Propose) {
    val proposal = step.proposal
    val scene = proposal.scene
    if (scene?.detailsOnly == true) return ProposeDetails(vm, step, scene)
    proposal.sheet?.let { return ProposeSheet(vm, step, it) }
    var editing by rememberSaveable(proposal.id) { mutableStateOf(false) }
    var title by rememberSaveable(proposal.id) { mutableStateOf(scene?.title.orEmpty()) }
    var text by rememberSaveable(proposal.id) { mutableStateOf(proposal.content) }
    Middle {
        Spacer(Modifier.weight(1f, fill = false))
        ProposalFrame {
            AgentLine("Proposition ${step.number} sur ${step.total} : ${kindOf(proposal)}", strong = true)
            if (editing) {
                if (scene != null) LabelledField(title, { title = it }, "Titre de la scène")
                LabelledField(text, { text = it }, "À ta façon")
            } else {
                proposal.before?.let {
                    Column(Modifier.fillMaxWidth().border(1.dp, palette.line, Shapes.Item).padding(12.dp)) {
                        Text("Avant", style = Type.Small, color = palette.muted)
                        Text(listOf(it.title, it.summary.ifBlank { it.content }).filter(String::isNotBlank).joinToString(" : "), style = Type.Body, color = palette.ink)
                    }
                    Text("Après", style = Type.Small, color = palette.muted)
                }
                scene?.let { Text(it.title, style = Type.Heading, color = palette.ink) }
                Text(proposal.content, style = Type.Large, color = palette.ink)
                scene?.let {
                    val facts = listOf("Lieu" to it.place, "Qui est là" to it.who.joinToString(", "), "Ce que chacun veut" to it.wants, "Ce qui change" to it.changes)
                    facts.filter { (_, value) -> value.isNotBlank() }.forEach { (name, value) ->
                        Column { Text(name, style = Type.Small, color = palette.muted); Text(value, style = Type.Body, color = palette.ink) }
                    }
                }
            }
        }
    }
    Bottom {
        if (editing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tap("Garder ma version", { vm.decide(proposal.id, true, title.takeIf { scene != null }, text) }, Modifier.weight(1f),
                enabled = !vm.busy && text.isNotBlank() && (scene == null || title.isNotBlank()))
            Tap("Annuler", { editing = false }, Modifier.weight(1f), Look.Outline)
        } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tap("Garder", { vm.decide(proposal.id, true) }, Modifier.weight(1f), enabled = !vm.busy)
            if (!proposal.fixed) Tap("Modifier", { editing = true }, Modifier.weight(1f), Look.Outline)
            Tap("Jeter", { vm.decide(proposal.id, false) }, Modifier.weight(1f), Look.Outline, enabled = !vm.busy)
        }
    }
}

/** One box of a proposal; [before]: what it already holds. */
private data class Filled(val key: String, val label: String, val hint: String, val text: String, val before: String?)

/** What the agent would add to the description of a scene. */
@Composable
private fun ColumnScope.ProposeDetails(vm: AtelierViewModel, step: Step.Propose, scene: Scene) {
    val current = vm.book?.scenes?.firstOrNull { it.title == step.proposal.before?.title }
    ProposeBoxes(vm, step, current?.title ?: scene.title, Detail.entries.filter { it.of(scene).isNotBlank() }
        .map { Filled(it.key, it.label, it.hint, it.of(scene), current?.let(it.of)) })
}

@Composable
private fun ColumnScope.ProposeSheet(vm: AtelierViewModel, step: Step.Propose, sheet: Sheet) {
    // Not by kind: a proposal may turn a character into an enemy or a boss. A place may bear the name of someone.
    val current = vm.book?.sheets?.firstOrNull { (it.kind == "place") == (sheet.kind == "place") && it.title == step.proposal.before?.title }
    ProposeBoxes(vm, step, current?.title ?: sheet.title, SheetKind.of(sheet.kind).boxes.filter { !sheet.boxes[it.key].isNullOrBlank() }
        .map { Filled(it.key, it.label, it.hint, sheet.boxes.getValue(it.key), current?.boxes?.get(it.key)) }, sheet.names, sheet.merged)
}

/** Boxes to keep, change one by one or throw away; one already filled shows what it held. [names]: other names of the same sheet; [merged]: sheets that join it. */
@Composable
private fun ColumnScope.ProposeBoxes(vm: AtelierViewModel, step: Step.Propose, title: String, proposed: List<Filled>, names: List<String> = emptyList(), merged: List<String> = emptyList()) {
    val id = step.proposal.id
    var editing by rememberSaveable(id) { mutableStateOf(false) }
    val texts = rememberSaveable(id, saver = listSaver({ it.toList() }, { it.toMutableStateList() })) { proposed.map { it.text }.toMutableStateList() }
    Middle {
        Spacer(Modifier.weight(1f, fill = false))
        ProposalFrame {
            AgentLine("Proposition ${step.number} sur ${step.total} : ${kindOf(step.proposal)}", strong = true)
            Text(title, style = Type.Heading, color = palette.ink)
            proposed.forEachIndexed { index, box ->
                if (editing) LabelledField(texts[index], { texts[index] = it }, box.label, box.hint)
                else Column {
                    Text(box.label, style = Type.Small, color = palette.muted)
                    Text(box.text, style = Type.Body, color = palette.ink)
                    box.before?.takeIf { it.isNotBlank() }?.let { Text("Avant : $it", style = Type.Small, color = palette.muted) }
                }
            }
            if (names.isNotEmpty()) Column {
                Text("Dans les scènes, c'est aussi", style = Type.Small, color = palette.muted)
                Text(names.joinToString("\n"), style = Type.Body, color = palette.ink)
            }
            merged.forEach { Text("La fiche « $it » rejoint celle-ci.", style = Type.SmallStrong, color = palette.ink) }
        }
    }
    Bottom {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (editing) {
                Tap("Garder ma version", { vm.decideBoxes(id, proposed.map { it.key }.zip(texts).toMap()) }, Modifier.weight(1f), enabled = !vm.busy)
                Tap("Annuler", { editing = false }, Modifier.weight(1f), Look.Outline)
            } else {
                Tap("Garder", { vm.decide(id, true) }, Modifier.weight(1f), enabled = !vm.busy)
                if (proposed.isNotEmpty()) Tap("Modifier", { editing = true }, Modifier.weight(1f), Look.Outline)
                Tap("Jeter", { vm.decide(id, false) }, Modifier.weight(1f), Look.Outline, enabled = !vm.busy)
            }
        }
    }
}

/** Nothing is chosen at first: « conseillé » is a label (spec §7.4). */
@Composable
fun ColumnScope.FormatChoice(vm: AtelierViewModel, book: Notebook, advice: Advice?) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val current = book.story.format
    var size by rememberSaveable(chosen) { mutableIntStateOf(chosen?.let { firstSize(it, advice) } ?: 1) }
    Middle {
        if (advice != null && current == null) {
            AgentLine("Mon conseil")
            Text(formatName(advice.format), style = Type.Question, color = palette.ink)
            Text(advice.why, style = Type.Body, color = palette.ink)
            advice.second?.let { Text("Second choix : ${formatName(it).lowercase()}. ${advice.whySecond.orEmpty()}", style = Type.Body, color = palette.muted) }
        }
        if (current != null) Text("Le plan actuel sera mis de côté, pas effacé. Le carnet ne change pas.", style = Type.Body, color = palette.muted)
        SectionTitle("Choisis une forme")
        FORMATS.forEach { (id, what) ->
            val label = when (id) { current -> " · actuel"; advice?.format -> " · conseillé"; advice?.second -> " · second choix"; else -> "" }
            Item(formatName(id) + label, { chosen = id }, detail = what, bordered = true, chosen = chosen == id)
        }
    }
    Bottom {
        chosen?.takeIf { it != current }?.let { SizePicker(size) { new -> size = new } }
        chosen?.takeIf { it != current }?.let { Tap("Choisir ${formatName(it)}", { vm.chooseFormat(it, size) }, Modifier.fillMaxWidth(), enabled = !vm.busy) }
        if (vm.screen != Screen.ChooseFormat) Tap("En parler encore", { vm.say("Je ne sais pas encore quelle forme choisir.") { } }, Modifier.fillMaxWidth(), Look.Soft, enabled = !vm.busy)
    }
}
