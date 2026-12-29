package store.johnworld.famille.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import store.johnworld.famille.GastonStore
import store.johnworld.famille.Notice
import store.johnworld.famille.Session
import store.johnworld.famille.TicketReading
import store.johnworld.famille.cooking.CookingRecipe
import store.johnworld.famille.cooking.CookingState
import store.johnworld.famille.leaveTicket
import store.johnworld.famille.showWeek
import store.johnworld.famille.stopEditing

/** Runs a gesture of the store in its own scope. */
typealias Act = (suspend GastonStore.() -> Unit) -> Unit

/** A tab per moment of the day (SPEC-gaston-hermes §9). Gaston's own tab shows the pebble instead of an icon. */
enum class Tab(val label: String, val icon: ImageVector?) {
    Today("Aujourd’hui", Icons.Outlined.CalendarToday),
    Meals("Repas", Icons.Outlined.Restaurant),
    Shopping("Courses", Icons.Outlined.ShoppingBasket),
    Gaston("Gaston", null),
}

@Composable
fun GastonApp(store: GastonStore, shared: Uri? = null, onShared: () -> Unit = {}, act: Act) {
    val state by store.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.Today) }
    /** The page over the tabs: see [mealPage] and its neighbours. */
    var over by rememberSaveable { mutableStateOf<String?>(null) }
    /** The recipe being cooked, as text, with its place and its timers: found again after leaving the page. */
    var cooking by rememberSaveable { mutableStateOf<String?>(null) }
    var atStove by rememberSaveable { mutableStateOf(false) }
    val ways = rememberOtherWays(state, shared, onShared, act)
    val page = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer)

    when (val session = state.session) {
        Session.Starting -> Box(page, Alignment.Center) { GastonMark(64.dp) }
        is Session.SignedOut -> {
            LaunchedEffect(Unit) { over = null; tab = Tab.Today }
            Box(page) { SignInScreen(session, onSignIn = { act { signIn(it) } }) }
        }
        Session.SignedIn -> {
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { act { refresh() } }
            RetryWhileCutOff(state.offline || state.waiting.isNotEmpty()) { act { retry() } }
            BackHandler(over == null && tab != Tab.Today) { tab = Tab.Today }
            BackHandler(over != null) { over = null }
            val editing = state.meals.editing
            BackHandler(editing != null) { act { stopEditing() } }
            val cooked = if (atStove) CookingState.reopened(cooking) else null
            BackHandler(cooked != null) { atStove = false }
            val tabs = rememberSaveableStateHolder()
            val dish = over?.let { dishAt(it, state) }
            val ticket = ticketAt(over, state)
            // A page whose subject is gone, decided a moment ago, shows its tab again: the tab bar comes back with it.
            val covered = cooked != null || editing != null || over == SETTINGS_PAGE || over == NEW_RECIPE_PAGE || dish != null || ticket != null
            Scaffold(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface,
                bottomBar = { if (!covered) Tabs(tab, state.proposals.size) { tab = it } },
            ) { insets ->
                Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()) {
                    val openSettings = { over = SETTINGS_PAGE }
                    val open = { page: String -> over = page }
                    val back = { over = null }
                    val refresh = { act { refresh() } }
                    when {
                        // Everything it shows is its own copy: a change on the menu does not take the recipe away meanwhile.
                        cooked != null -> CookingScreen(cooked, onKeep = { cooking = it }, onLeave = { atStove = false },
                            onFinish = { atStove = false; over = null; tab = Tab.Today })
                        editing != null -> RecipeEditor(editing, state, act)
                        over == SETTINGS_PAGE -> SettingsScreen(state.waiting.size, back, onSignOut = { act { signOut() } })
                        over == NEW_RECIPE_PAGE -> NewRecipeScreen(state, act, back)
                        ticket != null -> TicketScreen(ticket, state, act, back)
                        dish != null -> {
                            // A dish still proposed is to be decided first.
                            val recipe = CookingRecipe.from(dish.name, dish.sheet)?.takeIf { over?.startsWith("proposal") == false }
                            RecipeScreen(dish, state, act, back, bookRecipe(over, state), onCook = if (recipe == null) null else ({ portions ->
                                val now = System.currentTimeMillis()
                                cooking = CookingState.resumed(cooking, CookingRecipe.from(dish.name, dish.sheet, portions) ?: recipe, now).kept(now)
                                atStove = true
                            }))
                        }
                        // Leaving for a page and coming back finds the tab as it was: its view, its place, its choices.
                        else -> tabs.SaveableStateProvider(tab) {
                            when {
                                tab == Tab.Today -> TodayScreen(state, openSettings, refresh, act, open,
                                    onReview = { week -> tabs.removeState(Tab.Meals); tab = Tab.Meals; act { showWeek(week) } })
                                tab == Tab.Meals -> MealsScreen(state, openSettings, refresh, act, open)
                                tab == Tab.Shopping -> ShoppingScreen(state, openSettings, refresh,
                                    onAdd = { label, quantity, done -> act { if (add(label, quantity)) done() } },
                                    onCheck = { item, checked -> act { setChecked(item, checked) } },
                                    onClose = { act { closeList() } }, act = act, ways = ways)
                                else -> ChatScreen(state, openSettings, act, open,
                                    onReview = { week -> tabs.removeState(Tab.Meals); tab = Tab.Meals; act { showWeek(week) } })
                            }
                        }
                    }
                    when (val reading = state.ticket) {
                        null -> Unit
                        is TicketReading.Read -> LaunchedEffect(reading) { over = proposalPage(reading.proposalId); act { leaveTicket() } }
                        else -> TicketSheet(reading, act, ways.photo, ways.file)
                    }
                    state.notice?.let { notice ->
                        val aboveButton = when {
                            covered -> cooked != null || editing != null || ticket != null || dish != null
                            tab == Tab.Shopping -> state.list?.items.orEmpty().any { it.checked }
                            else -> tab == Tab.Meals || tab == Tab.Gaston // a week to review, the book and the conversation end with a button
                        }
                        NoticeBar(notice, Modifier.align(Alignment.BottomCenter).padding(bottom = if (aboveButton) 72.dp else 0.dp), onUndo = { act { undo() } },
                            onShopping = { over = null; tab = Tab.Shopping; store.dismissNotice() }, onDone = { store.dismissNotice() })
                    }
                }
            }
        }
    }
}

/** While the app is on screen only: nothing is sent behind the parent's back. */
@Composable
private fun RetryWhileCutOff(cutOff: Boolean, onRetry: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val again by rememberUpdatedState(onRetry)
    LaunchedEffect(owner, cutOff) {
        if (cutOff) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(15_000)
                again()
            }
        }
    }
}

@Composable
private fun Tabs(selected: Tab, waiting: Int, onSelect: (Tab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    // The bar has the colour of the page: this soft edge, the same by day and by night in the mock-ups, sets it apart.
    val edge = Shadow(radius = 14.dp, color = Color(0x38687062), offset = DpOffset(0.dp, (-4).dp))
    NavigationBar(Modifier.dropShadow(RectangleShape, edge), containerColor = colors.surfaceContainer) {
        for (tab in Tab.entries) NavigationBarItem(
            selected = tab == selected, onClick = { onSelect(tab) },
            icon = {
                BadgedBox({ if (tab == Tab.Today && waiting > 0) Badge(containerColor = colors.primary) { Text("$waiting") } }) {
                    if (tab.icon != null) Icon(tab.icon, null)
                    else Box(Modifier.size(22.dp).border(2.dp, LocalContentColor.current, Pebble))
                }
            },
            label = { Text(tab.label, fontWeight = if (tab == selected) FontWeight.Bold else FontWeight.Medium) },
            colors = NavigationBarItemDefaults.colors(
                indicatorColor = colors.primaryContainer, selectedIconColor = colors.onPrimaryContainer,
                selectedTextColor = colors.onSurface, unselectedIconColor = colors.onSurfaceVariant,
                unselectedTextColor = colors.onSurfaceVariant),
        )
    }
}

@Composable
private fun NoticeBar(notice: Notice, modifier: Modifier, onUndo: () -> Unit, onShopping: () -> Unit, onDone: () -> Unit) {
    LaunchedEffect(notice) { delay(if (notice.undo == null && !notice.toShopping) 5_000 else 8_000); onDone() }
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier.padding(20.dp, 12.dp).fillMaxWidth().shadow(6.dp, shape).background(MaterialTheme.colorScheme.inverseSurface, shape)
            .heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        Arrangement.SpaceBetween, Alignment.CenterVertically,
    ) {
        Text(notice.text, Modifier.weight(1f).padding(vertical = 12.dp), color = MaterialTheme.colorScheme.inverseOnSurface,
            style = MaterialTheme.typography.bodyMedium)
        if (notice.undo != null || notice.toShopping) TextButton(if (notice.toShopping) onShopping else onUndo) {
            Text(if (notice.toShopping) "Voir mes courses" else "Annuler", color = MaterialTheme.colorScheme.inversePrimary, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
