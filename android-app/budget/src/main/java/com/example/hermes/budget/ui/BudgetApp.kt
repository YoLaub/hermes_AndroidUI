package com.example.hermes.budget.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.hermes.budget.AppState
import com.example.hermes.budget.BudgetViewModel
import com.example.hermes.budget.R
import androidx.compose.runtime.LaunchedEffect
import com.example.hermes.budget.ui.agent.AgentScreen
import com.example.hermes.budget.ui.banks.BanksScreen
import com.example.hermes.budget.ui.categories.CategoriesScreen
import com.example.hermes.budget.ui.overview.OverviewScreen
import com.example.hermes.budget.ui.review.ReviewScreen
import com.example.hermes.budget.ui.transactions.TransactionsScreen
import com.example.hermes.budget.ui.upcoming.UpcomingScreen
import com.example.hermes.budget.ui.setup.SetupScreen
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

/** The three tabs of spec §7, plus Mario's fortnightly review. */
enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    Overview(R.string.tab_overview, Icons.Outlined.DonutLarge),
    Review(R.string.tab_review, Icons.Outlined.Assessment),
    Upcoming(R.string.tab_upcoming, Icons.Outlined.CalendarMonth),
    Agent(R.string.tab_agent, Icons.Outlined.ChatBubbleOutline),
}

@Composable
fun BudgetApp(vm: BudgetViewModel = viewModel()) {
    val app by vm.app.collectAsStateWithLifecycle()
    when (val state = app) {
        AppState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = BudgetColors.Accent)
        }
        is AppState.Setup -> SetupScreen(state.form, state.saving, state.failure, vm::save)
        is AppState.Ready -> Tabs(vm)
    }
}

@Composable
private fun Tabs(vm: BudgetViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Agent) }
    val chat by vm.chat.collectAsStateWithLifecycle()
    val overview by vm.overview.collectAsStateWithLifecycle()
    val categories by vm.categories.collectAsStateWithLifecycle()
    val upcoming by vm.upcoming.collectAsStateWithLifecycle()
    val transactions by vm.transactions.collectAsStateWithLifecycle()
    val review by vm.review.collectAsStateWithLifecycle()
    val reviewTabRequested by vm.reviewTabRequested.collectAsStateWithLifecycle()
    LaunchedEffect(reviewTabRequested) {
        if (reviewTabRequested) {
            tab = Tab.Review
            vm.reviewTabOpened()
        }
    }
    val latestReview = review.reviews.firstOrNull()?.id
    LaunchedEffect(tab, latestReview) {
        if (tab == Tab.Review && latestReview != null) vm.latestReviewSeen(latestReview)
    }
    var showCategories by rememberSaveable { mutableStateOf(false) }
    var showBanks by rememberSaveable { mutableStateOf(false) }
    val banks by vm.banks.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    if (transactions != null) {
        androidx.activity.compose.BackHandler { vm.backFromTransactions() }
    } else if (showCategories) {
        androidx.activity.compose.BackHandler { showCategories = false; vm.refreshOverview() }
    } else if (showBanks) {
        androidx.activity.compose.BackHandler { showBanks = false; vm.refreshOverview() }
    }
    // Each visit to Aperçu reloads it: Mario may have written since.
    LaunchedEffect(tab) {
        if (tab == Tab.Overview) vm.refreshOverview()
        if (tab == Tab.Upcoming) vm.refreshUpcoming()
        if (tab == Tab.Review) vm.refreshReview()
    }
    Scaffold(
        containerColor = BudgetColors.Background,
        bottomBar = {
            NavigationBar(containerColor = BudgetColors.Surface) {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = { Icon(entry.icon, contentDescription = null) },
                        label = { Text(stringResource(entry.label), style = BudgetType.Small) },
                    )
                }
            }
        },
    ) { padding ->
        // The keyboard pushes the content up (composer stays visible) without counting the bottom bar twice.
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            when (tab) {
                Tab.Agent -> AgentScreen(chat, vm::send, vm::stop, vm::answer, vm::approve, vm::newConversation,
                    vm::editConnection, vm::undo, vm::confirm, vm::reject, vm::attach, vm::detach, vm::newPhotoUri, vm::unqueue)
                Tab.Overview -> if (transactions != null) {
                    TransactionsScreen(transactions!!, onBack = vm::backFromTransactions, onRetry = vm::refreshTransactions,
                        onSettings = vm::editConnection, onPick = vm::chooseCategoryFor, onChoose = vm::classifyInto,
                        onNewCategory = vm::newCategoryForChoice, onCreate = vm::createAndClassify,
                        onInternalTransfer = vm::markInternalTransfer)
                } else if (showCategories) {
                    CategoriesScreen(categories, onBack = { showCategories = false; vm.refreshOverview() },
                        onSave = vm::saveCategory, onMerge = vm::mergeCategories, onAnswerMerge = vm::answerMergeValidation)
                } else if (showBanks) {
                    BanksScreen(banks, onBack = { showBanks = false; vm.refreshOverview() },
                        onLink = { bank -> vm.linkBank(bank) { url ->
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(url)))
                        } },
                        onUnlink = vm::unlinkBank)
                } else {
                    OverviewScreen(overview, vm::showMonth, vm::showScope, vm::refreshOverview, vm::editConnection,
                        onManageCategories = { showCategories = true; vm.loadCategories() },
                        onOpenTransactions = vm::openTransactions,
                        onManageBanks = { showBanks = true; vm.loadBanks() })
                }
                Tab.Review -> ReviewScreen(review, onRetry = vm::refreshReview, onSettings = vm::editConnection,
                    onShow = vm::showReview, onOpenOverview = { tab = Tab.Overview }, onAskMario = { tab = Tab.Agent })
                Tab.Upcoming -> UpcomingScreen(upcoming, vm::refreshUpcoming, vm::editConnection)
            }
        }
    }
}
