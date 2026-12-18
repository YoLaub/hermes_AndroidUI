package com.example.hermes.tdah.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.hermes.tdah.AppState
import com.example.hermes.tdah.TdahViewModel
import com.example.hermes.tdah.mission.Opened
import com.example.hermes.tdah.notice.MissionNotice
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.project.ProjectDetail
import com.example.hermes.tdah.ui.agent.AgentScreen
import com.example.hermes.tdah.ui.mission.DetailActions
import com.example.hermes.tdah.ui.mission.DetailScreen
import com.example.hermes.tdah.ui.now.CaptureSheet
import com.example.hermes.tdah.ui.now.NowScreen
import com.example.hermes.tdah.ui.overview.OverviewScreen
import com.example.hermes.tdah.ui.project.MapActions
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
        is AppState.Setup -> {
            val reminders by vm.reminders.collectAsStateWithLifecycle()
            SetupScreen(state.form, state.saving, state.failure, vm::save, reminders, vm::setReminders)
        }
        is AppState.Ready -> {
            AskNotifications(relaySetUp = state.connection.tdahToken != null)
            Tabs(vm)
        }
    }
}

/** Asks POST_NOTIFICATIONS once the relay is set up (spec §8); refused, the background check shows nothing. */
@Composable
private fun AskNotifications(relaySetUp: Boolean) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var asked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(relaySetUp) {
        val granted = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context,
            Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!asked && MissionNotice.askPermission(Build.VERSION.SDK_INT, granted, relaySetUp)) {
            asked = true
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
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
    val waitingGestures by vm.waitingGestures.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()
    val ideaMap by vm.ideaMap.collectAsStateWithLifecycle()
    val missionRequest by vm.missionRequest.collectAsStateWithLifecycle()
    val overviewViews by vm.overviewViews.collectAsStateWithLifecycle()
    // A mission notice (spec §8) opens that mission's screen, under the Overview tab as from its list.
    LaunchedEffect(missionRequest) {
        if (missionRequest != null) {
            tab = Tab.Overview
            openProject = null
            vm.openRequestedMission()
        }
    }
    val nowRequest by vm.nowRequest.collectAsStateWithLifecycle()
    // A reminder (spec §8.1) opens Now.
    LaunchedEffect(nowRequest) {
        if (nowRequest) {
            tab = Tab.Now
            openProject = null
            vm.nowShown()
        }
    }
    BackHandler(enabled = detail != null && openProject == null) { vm.closeDetail() }
    // Each visit reloads: the agent may have written since.
    LaunchedEffect(tab) {
        when (tab) {
            Tab.Now -> vm.refreshNow()
            Tab.Overview -> { vm.overviewVisited(); vm.refreshOverview() }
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
                        selected = tab == entry, onClick = { vm.leaveDetail(); tab = entry; openProject = null },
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
                    onDelegate = vm::delegate, onGroup = vm::group, onSetDue = vm::setDue, onChoose = vm::chooseNext,
                    onTriageHold = { refused -> if (refused) vm.refuseTriage() else vm.postponeTriage() },
                    onTriageResume = vm::resumeTriage, queued = waitingGestures, onDismissChanged = vm::dismissChanged,
                    onUndo = vm::undoToast, onDismissToast = vm::dismissToast, onCapture = { capturing = true },
                    onAskAgent = askAgent, onRetry = vm::retry, onSettings = vm::editConnection, waiting = waiting.size,
                    onSeeAll = { tab = Tab.Overview })
                Tab.Overview -> openProject?.let { id ->
                    ProjectScreen(ProjectDetail.of(overview.projects, id), overview.offline, overview.syncedAt,
                        onBack = { openProject = null; vm.closeMap() }, onRetry = vm::refreshOverview,
                        map = ideaMap, onShowMap = { vm.openMap(id) },
                        mapActions = MapActions(onAdd = vm::addMapNode, onRename = vm::renameMapNode,
                            onRemove = vm::removeMapNode, onRetry = { vm.openMap(id) },
                            onUndo = vm::undoMapToast, onDismissToast = vm::dismissMapToast))
                } ?: detail?.let { opened ->
                    DetailScreen(opened, DetailActions(onBack = vm::closeDetail, onRetry = vm::loadDetail,
                        onOpenMission = { vm.openDetail(Opened.Mission(it)) }, onGrant = vm::grant, onRevoke = vm::revoke,
                        onVerify = vm::verify, onConfirm = vm::confirmPending, onReject = vm::rejectPending,
                        onUndo = vm::undoDetailToast, onDismissToast = vm::dismissDetailToast,
                        onValidateAppointment = vm::validateAppointment, onCancelAppointment = vm::cancelAppointment,
                        onCalendarPermission = vm::calendarPermission))
                } ?: OverviewScreen(overview, onCapture = { capturing = true }, onRetry = vm::refreshOverview,
                    onSettings = vm::editConnection, waiting = waiting, toast = now.toast, onUndo = vm::undoToast,
                    onDismissToast = vm::dismissToast,
                    // An idea or a real-world project opens its sheet or plan (#74, #75); a digital project, or any
                    // other, opens the project / mission screen (#76): no card is a dead tap.
                    onOpenProject = { id ->
                        if (ProjectDetail.of(overview.projects, id) != null) openProject = id
                        else vm.openDetail(Opened.Project(id))
                    },
                    onOpenMission = { vm.openDetail(Opened.Mission(it)) },
                    view = overviewViews.shown, onChooseView = vm::chooseOverviewView,
                    onShowList = vm::showOverviewList)
                Tab.Agent -> AgentScreen(chat, vm::send, vm::stop, vm::answer, vm::approve, vm::newConversation,
                    vm::editConnection, vm::undoReceipt, vm::unqueue, banner = OfflineText.chatBanner(relayDown, agentDown), onRetry = vm::retry,
                    waiting = waiting.map { it.text }, onCapture = { capturing = true },
                    onUnsentTaken = vm::unsentTaken)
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
