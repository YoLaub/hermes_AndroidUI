package com.example.hermes.tdah.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.hermes.tdah.AppState
import com.example.hermes.tdah.TdahViewModel
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.project.ProjectDetail
import com.example.hermes.tdah.ui.agent.AgentScreen
import com.example.hermes.tdah.ui.now.CaptureSheet
import com.example.hermes.tdah.ui.now.NowScreen
import com.example.hermes.tdah.ui.overview.OverviewScreen
import com.example.hermes.tdah.ui.project.ProjectScreen
import com.example.hermes.tdah.ui.setup.SetupScreen
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType

/** The three tabs decided on 2026-12-13 (spec §7). */
enum class Tab(val label: String, val icon: ImageVector) {
    Now("Maintenant", Icons.Outlined.RadioButtonChecked),
    Overview("Vue d’ensemble", Icons.Outlined.ViewAgenda),
    Agent("Agent", Icons.Outlined.ChatBubbleOutline),
}

@Composable
fun TdahApp(vm: TdahViewModel) {
    val app by vm.app.collectAsStateWithLifecycle()
    when (val state = app) {
        AppState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = TdahColors.Accent)
        }
        is AppState.Setup -> SetupScreen(state.form, state.saving, state.failure, vm::save)
        is AppState.Ready -> Tabs(vm)
    }
}

@Composable
private fun Tabs(vm: TdahViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Now) }
    var capturing by rememberSaveable { mutableStateOf(false) }
    // The idea sheet or plan opened from the Overview (#74, #75); back returns to the Overview.
    var openProject by rememberSaveable { mutableStateOf<String?>(null) }
    val chat by vm.chat.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()
    val overview by vm.overview.collectAsStateWithLifecycle()
    val relayDown by vm.relayDown.collectAsStateWithLifecycle()
    val agentDown by vm.agentDown.collectAsStateWithLifecycle()
    val waiting by vm.waitingCaptures.collectAsStateWithLifecycle()
    // Each visit reloads: the agent may have written since.
    LaunchedEffect(tab) {
        when (tab) {
            Tab.Now -> vm.refreshNow()
            Tab.Overview -> vm.refreshOverview()
            Tab.Agent -> Unit
        }
    }
    val askAgent: (String) -> Unit = { text -> vm.send(text); tab = Tab.Agent }
    Scaffold(
        containerColor = TdahColors.Background,
        bottomBar = {
            NavigationBar(containerColor = TdahColors.Card) {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry, onClick = { tab = entry; openProject = null },
                        icon = { Icon(entry.icon, contentDescription = null) },
                        label = { Text(entry.label, style = TdahType.Label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = TdahColors.Accent, indicatorColor = TdahColors.ActiveTab,
                            selectedTextColor = TdahColors.Text, unselectedIconColor = TdahColors.TextSecondary,
                            unselectedTextColor = TdahColors.TextSecondary,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            when (tab) {
                Tab.Now -> NowScreen(now, onDone = vm::done, onPostpone = vm::postpone, onAbandon = vm::abandon,
                    onDelegate = vm::delegate, onGroup = vm::group,
                    onUndo = vm::undoToast, onDismissToast = vm::dismissToast, onCapture = { capturing = true },
                    onAskAgent = askAgent, onRetry = vm::retry, onSettings = vm::editConnection, waiting = waiting.size,
                    onSeeAll = { tab = Tab.Overview })
                Tab.Overview -> openProject?.let { id ->
                    ProjectScreen(ProjectDetail.of(overview.projects, id), overview.offline, overview.syncedAt,
                        onBack = { openProject = null }, onRetry = vm::refreshOverview)
                } ?: OverviewScreen(overview, onCapture = { capturing = true }, onRetry = vm::refreshOverview,
                    onSettings = vm::editConnection, waiting = waiting, toast = now.toast, onUndo = vm::undoToast,
                    onDismissToast = vm::dismissToast,
                    onOpenProject = { id -> if (ProjectDetail.of(overview.projects, id) != null) openProject = id })
                Tab.Agent -> AgentScreen(chat, vm::send, vm::stop, vm::answer, vm::approve, vm::newConversation,
                    vm::editConnection, vm::undoReceipt, vm::unqueue, banner = OfflineText.chatBanner(relayDown, agentDown), onRetry = vm::retry,
                    waiting = waiting.map { it.text }, onCapture = { capturing = true })
            }
        }
    }
    if (capturing) {
        // Spec §9: the drop is kept on the phone and leaves when the agent answers. Decision D3 (#65): the person
        // stays on this tab; the toast, then the agent's receipt, says what became of it.
        CaptureSheet(note = OfflineText.captureNote(relayDown, agentDown), onDismiss = { capturing = false },
            onSend = { text -> vm.capture(text); capturing = false },
            onPhoto = { uri, text -> vm.capturePhoto(uri, text); capturing = false }, newPhotoUri = vm::newPhotoUri)
    }
}
