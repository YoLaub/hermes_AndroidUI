package com.example.hermes.atelier.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.hermes.atelier.AtelierViewModel
import com.example.hermes.atelier.Notice
import com.example.hermes.atelier.Screen
import com.example.hermes.atelier.Tab
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.formatName
import kotlinx.coroutines.delay

@Composable
fun AtelierApp(vm: AtelierViewModel) {
    BackHandler(vm.canGoBack, vm::back)
    Column(Modifier.fillMaxSize().background(palette.bg).systemBarsPadding().imePadding()) {
        if (vm.offline) Text("Hors ligne. Tu lis ce qui est gardé sur le téléphone.", Modifier.fillMaxWidth().background(palette.soft).padding(16.dp, 8.dp),
            style = Type.Small, color = palette.ink)
        vm.notice?.let { NoticeLine(it, vm::dismissNotice) }
        val screen = vm.screen
        val drafts = rememberSaveableStateHolder()
        key(if (screen is Screen.OpenStory) screen.id else screen) {
            when (screen) {
                Screen.Loading -> Unit
                Screen.Welcome -> WelcomeScreen(vm)
                Screen.Setup -> SetupScreen(vm)
                Screen.Stories -> StoriesScreen(vm)
                Screen.Ideas -> IdeasScreen(vm)
                Screen.DropIdea -> drafts.SaveableStateProvider("drop") { DropScreen(vm) }
                is Screen.FileIdea -> FileScreen(vm, screen.idea)
                // What is being typed survives a look at the notebook, or at another screen.
                is Screen.OpenStory -> drafts.SaveableStateProvider("${screen.id}/${screen.tab}") { StoryScreen(vm, screen) }
                is Screen.EditEntry -> EntryScreen(vm, screen)
                is Screen.EditScene -> SceneScreen(vm, screen)
                is Screen.Sheets -> vm.book?.let { SheetsScreen(vm, it, screen.kind) }
                is Screen.EditSheet -> vm.book?.let { SheetScreen(vm, it, screen.sheet) }
                Screen.ChooseFormat -> vm.book?.let { Header("Changer de format", it.story.title, it.story, vm::back); FormatChoice(vm, it, null) }
                Screen.Export -> vm.book?.let { ExportScreen(vm, it) }
                is Screen.Revise -> vm.book?.let { ReviseScreen(vm, it, screen.draft) }
                Screen.Progress -> vm.book?.let { ProgressScreen(vm, it) }
                is Screen.MissingScene -> vm.book?.let { MissingSceneScreen(vm, it, screen.left) }
                Screen.History -> vm.book?.let { HistoryScreen(vm, it) }
            }
        }
    }
}

/** Above the screen, never over the thumb's buttons. */
@Composable
private fun NoticeLine(notice: Notice, dismiss: () -> Unit) {
    LaunchedEffect(notice) { delay(if (notice.undo == null) 5_000 else 10_000); dismiss() }
    Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp, 16.dp, 0.dp).clip(Shapes.Item).background(palette.inverse).padding(start = 16.dp, end = 4.dp)
        .defaultMinSize(minHeight = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically) {
        Text(notice.text, Modifier.weight(1f).padding(vertical = 8.dp), style = Type.Body, color = palette.onInverse)
        val action = notice.undo
        Box(Modifier.defaultMinSize(48.dp, 48.dp).clickable(role = Role.Button) { dismiss(); action?.invoke() }.padding(12.dp), contentAlignment = Alignment.Center) {
            Text(if (action == null) "OK" else "Annuler", style = Type.Strong, color = palette.onInverse)
        }
    }
}

@Composable
fun TabTap(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    modifier.defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(24.dp, 10.dp, 24.dp, 10.dp)).background(if (selected) palette.soft else palette.bg)
        .clickable(role = Role.Tab, onClick = onClick).semantics { this.selected = selected }, contentAlignment = Alignment.Center) {
    Text(label, style = if (selected) Type.Strong else Type.Body, color = if (selected) palette.ink else palette.muted)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.StoryScreen(vm: AtelierViewModel, screen: Screen.OpenStory) {
    var menu by remember { mutableStateOf(false) }
    val book = vm.book
    if (book == null || book.story.id != screen.id) {
        Header("Histoire", onBack = vm::back)
        Middle { Text(if (vm.offline) "Cette histoire n'est pas encore gardée sur le téléphone." else "Ouverture…", style = Type.Body, color = palette.muted) }
        return
    }
    Header(book.story.title, formatName(book.story.format), book.story, vm::back) { IconTap(Icons.Rounded.MoreVert, "Menu de l'histoire", { menu = true }) }
    // With the keyboard open the tabs leave their place to the question (spec §7.4).
    if (!WindowInsets.isImeVisible) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Tab.entries.forEach { tab -> TabTap(tab.label, tab == screen.tab, Modifier.weight(1f)) { vm.showTab(tab) } }
        }
        book.progress?.let { ProgressLine(it) { vm.go(Screen.Progress) } }
        book.revision?.let { RevisionLine(it) { vm.go(Screen.Revise()) } }
    }
    when (screen.tab) {
        Tab.Discussion -> Discussion(vm, book)
        Tab.Notebook -> NotebookTab(vm, book)
        Tab.Plan -> PlanTab(vm, book)
    }
    if (menu) StoryMenu(vm, book) { menu = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StoryMenu(vm: AtelierViewModel, book: Notebook, close: () -> Unit) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf(book.story.title) }
    val story = book.story
    ModalBottomSheet(onDismissRequest = close, containerColor = palette.card, shape = Shapes.Sheet) {
        Column(Modifier.padding(16.dp, 0.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                deleting -> {
                    Text("Supprimer « ${story.title} » ?", style = Type.Heading, color = palette.ink)
                    Text("La discussion, le carnet et le plan seront effacés. C'est définitif.", style = Type.Body, color = palette.muted)
                    Tap("Garder l'histoire", close, Modifier.fillMaxWidth())
                    Tap("Supprimer définitivement", { close(); vm.deleteStory() }, Modifier.fillMaxWidth(), Look.Danger)
                }
                renaming -> {
                    LabelledField(title, { title = it }, "Titre", singleLine = true)
                    Tap("Enregistrer", { close(); vm.rename(title) }, Modifier.fillMaxWidth(), enabled = title.isNotBlank() && title != story.title)
                }
                else -> {
                    Text(story.title, style = Type.Heading, color = palette.ink)
                    Tap("Changer tout un pan", { close(); vm.go(Screen.Revise()) }, Modifier.fillMaxWidth(), Look.Soft)
                    Tap("Échanges passés", { close(); vm.go(Screen.History) }, Modifier.fillMaxWidth(), Look.Soft)
                    Tap("Exporter", { close(); vm.go(Screen.Export) }, Modifier.fillMaxWidth(), Look.Soft)
                    Tap("Renommer", { renaming = true }, Modifier.fillMaxWidth(), Look.Soft)
                    if (story.state == "active") Tap("Mettre en pause", { close(); vm.setState(story.id, "paused") }, Modifier.fillMaxWidth(), Look.Soft)
                    else Tap("Reprendre", { close(); vm.setState(story.id, "active") }, Modifier.fillMaxWidth(), Look.Soft)
                    if (story.state != "done") Tap("Terminer", { close(); vm.setState(story.id, "done") }, Modifier.fillMaxWidth(), Look.Soft)
                    Tap("Supprimer", { deleting = true }, Modifier.fillMaxWidth(), Look.Danger)
                }
            }
        }
    }
}
