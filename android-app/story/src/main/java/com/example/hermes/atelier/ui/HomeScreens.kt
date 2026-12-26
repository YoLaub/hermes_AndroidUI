package com.example.hermes.atelier.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hermes.atelier.AtelierViewModel
import com.example.hermes.atelier.Screen
import com.example.hermes.atelier.data.Idea
import com.example.hermes.atelier.data.Story
import com.example.hermes.atelier.dayOf
import com.example.hermes.atelier.formatName
import com.example.hermes.atelier.tooMany

@Composable
fun ColumnScope.WelcomeScreen(vm: AtelierViewModel) {
    Middle(PaddingValues(24.dp, 48.dp)) {
        Seed(64.dp)
        Text("Tu arrives avec une idée, tu repars avec une histoire construite.", style = Type.Title, color = palette.ink)
        Text("Un agent repère le plus gros trou et te pose une seule question à la fois. Il n'écrit pas l'histoire à ta place.", style = Type.Large, color = palette.ink)
        Column(Modifier.fillMaxWidth().clip(Shapes.Card).background(palette.card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("À savoir", style = Type.Strong, color = palette.ink)
            Text("Le contenu du carnet est envoyé à un service d'IA à chaque échange.", style = Type.Body, color = palette.ink)
        }
    }
    Bottom { Tap("J'ai compris", { vm.welcomeDone() }, Modifier.fillMaxWidth()) }
}

@Composable
fun ColumnScope.SetupScreen(vm: AtelierViewModel) {
    var url by rememberSaveable { mutableStateOf(vm.connection?.relayUrl ?: "https://") }
    var token by remember { mutableStateOf("") } // never written to the saved state
    if (vm.canGoBack) Header("Réglages", onBack = vm::back)
    Middle(PaddingValues(24.dp, 16.dp)) {
        if (!vm.canGoBack) Seed(48.dp)
        Text("Connexion", style = Type.Title, color = palette.ink)
        Text("L'adresse du service et ton code d'accès.", style = Type.Body, color = palette.muted)
        LabelledField(url, { url = it }, "Adresse du service", "https://", singleLine = true, keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri))
        LabelledField(token, { token = it }, "Code d'accès", "Ton code", singleLine = true, transformation = PasswordVisualTransformation(),
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Password))
        vm.setupTrouble?.let { Text(it, style = Type.Body, color = palette.error) }
        Text("Le contenu du carnet est envoyé à un service d'IA à chaque échange.", style = Type.Small, color = palette.muted)
    }
    Bottom { Tap(if (vm.busy) "Vérification…" else "Se connecter", { vm.connect(url, token) }, Modifier.fillMaxWidth(), enabled = !vm.busy && token.isNotBlank()) }
}

@Composable
private fun HomeBar(vm: AtelierViewModel) = Bottom {
    Tap("Déposer une idée", { vm.go(Screen.DropIdea) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Add)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TabTap("Histoires", vm.screen == Screen.Stories, Modifier.weight(1f)) { vm.goHome(Screen.Stories) }
        TabTap("Idées", vm.screen == Screen.Ideas, Modifier.weight(1f)) { vm.goHome(Screen.Ideas) }
    }
}

@Composable
fun ColumnScope.StoriesScreen(vm: AtelierViewModel) {
    Header("Histoires", onBack = null) { IconTap(Icons.Rounded.Settings, "Réglages", { vm.go(Screen.Setup) }) }
    Middle {
        if (vm.stories.isEmpty()) {
            Text("Aucune histoire pour l'instant.", style = Type.Heading, color = palette.ink)
            Text("Dépose une idée, même vague. Elle peut attendre, ou devenir une histoire.", style = Type.Body, color = palette.muted)
        }
        for ((state, title) in listOf("active" to "En cours", "paused" to "En pause", "reserve" to "En réserve", "done" to "Terminées")) {
            val stories = vm.stories.filter { it.state == state }
            if (stories.isEmpty()) continue
            SectionTitle(title)
            stories.forEach { story ->
                if (state == "active") StoryCard(story) { vm.openStory(story.id) }
                else Item(story.title, { vm.openStory(story.id) }, detail = formatName(story.format), before = { StoryMark(story) })
            }
        }
    }
    HomeBar(vm)
}

@Composable
private fun StoryCard(story: Story, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(Shapes.Story).background(palette.card).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StoryMark(story)
        Column {
            Text(story.title, style = Type.Large.copy(fontWeight = Type.Strong.fontWeight), color = palette.ink)
            Text(formatName(story.format), style = Type.Small, color = palette.muted)
            story.progressLine?.let { Text(it, style = Type.SmallStrong, color = palette.accent) }
        }
    }
    if (story.pitch.isNotBlank() && story.pitch != story.title)
        Text(story.pitch, style = Type.Body, color = palette.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
    story.question?.let {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp, 18.dp, 18.dp, 18.dp)).background(palette.soft).padding(14.dp, 10.dp)) {
            AgentLine("Question en attente", strong = true)
            Text(it, style = Type.Body, color = palette.ink)
        }
    }
}

@Composable
fun ColumnScope.IdeasScreen(vm: AtelierViewModel) {
    Header("Idées", onBack = null)
    Middle {
        if (vm.ideas.isEmpty() && vm.waitingIdeas.isEmpty())
            Text("Rien en attente. Une idée peut rester ici aussi longtemps que tu veux.", style = Type.Body, color = palette.muted)
        vm.waitingIdeas.forEach { Item("« ${it.text} »", null, detail = "Sur le téléphone, en attente du réseau") }
        vm.ideas.asReversed().forEach { idea -> Item("« ${idea.text} »", { vm.go(Screen.FileIdea(idea)) }, detail = dayOf(idea.createdAt)) }
    }
    HomeBar(vm)
}

@Composable
fun ColumnScope.DropScreen(vm: AtelierViewModel) {
    var text by rememberSaveable { mutableStateOf("") }
    var voice by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val dictation = rememberDictation(text) { text = it; voice = true }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Header("Déposer une idée", onBack = vm::back)
    Middle { Field(text, { text = it }, "Ton idée", Modifier.fillMaxWidth().padding(8.dp).focusRequester(focus), "Dis-la comme elle vient", Type.Drop) }
    Bottom {
        DictationLine(dictation)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (dictation.available) Tap(if (dictation.listening) "Arrêter" else "Dicter", dictation::toggle, Modifier.weight(1f), Look.Soft,
                icon = if (dictation.listening) Icons.Rounded.Stop else Icons.Rounded.Mic)
            Tap("Déposer", { vm.dropIdea(text, voice) { text = "" } }, Modifier.weight(1f), enabled = text.isNotBlank() && !dictation.listening)
        }
    }
}

@Composable
fun DictationLine(dictation: Dictation) {
    if (dictation.listening) { AgentLine("J'écoute", strong = true); Text(dictation.promise, style = Type.Small, color = palette.muted) }
    dictation.trouble?.let { Text(it, style = Type.Small, color = palette.error) }
}

@Composable
fun ColumnScope.FileScreen(vm: AtelierViewModel, idea: Idea) {
    var warned by rememberSaveable { mutableStateOf(false) }
    val active = vm.stories.filter { it.state == "active" }
    Header(if (warned) "Trois histoires en cours" else "Ranger l'idée", onBack = { if (warned) warned = false else vm.back() })
    if (warned) {
        Middle {
            Text("Tu as déjà ${active.size} histoires en cours", style = Type.Heading, color = palette.ink)
            Text("En mettre une en pause avant d'en ouvrir une autre ? Rien n'est perdu.", style = Type.Body, color = palette.muted)
            active.forEach { story ->
                Item("Mettre « ${story.title} » en pause", { vm.setState(story.id, "paused") { vm.fileAfterPause(idea) } }, detail = "Reprise quand tu veux", before = { StoryMark(story) })
            }
        }
        Bottom { Tap("Continuer quand même", { vm.fileIdea(idea, null) }, Modifier.fillMaxWidth(), Look.Outline, enabled = !vm.busy) }
        return
    }
    Middle {
        Text("Ton idée, ${dayOf(idea.createdAt)}", style = Type.Small, color = palette.muted)
        Text("« ${idea.text} »", style = Type.Heading, color = palette.ink)
        val open = vm.stories.filter { it.state != "done" }
        if (open.isNotEmpty()) SectionTitle("Dans une histoire existante")
        open.forEach { story -> Item(story.title, { vm.fileIdea(idea, story.id) }, detail = formatName(story.format), before = { StoryMark(story) }) }
    }
    Bottom {
        Tap("Nouvelle histoire", { if (tooMany(vm.stories)) warned = true else vm.fileIdea(idea, null) }, Modifier.fillMaxWidth(), enabled = !vm.busy)
        Tap("Laisser dans les idées", vm::back, Modifier.fillMaxWidth(), Look.Soft)
    }
}
