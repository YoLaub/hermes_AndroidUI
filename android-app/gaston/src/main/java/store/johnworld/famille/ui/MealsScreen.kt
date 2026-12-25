package store.johnworld.famille.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.EditCalendar
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay
import store.johnworld.famille.GastonState
import store.johnworld.famille.MealSlot
import store.johnworld.famille.PLANNED_WEEKS
import store.johnworld.famille.askAnotherIdea
import store.johnworld.famille.count
import store.johnworld.famille.dayAndMonth
import store.johnworld.famille.dayText
import store.johnworld.famille.followPlan
import store.johnworld.famille.mondayOf
import store.johnworld.famille.planWeek
import store.johnworld.famille.proposedSlot
import store.johnworld.famille.putOnMenu
import store.johnworld.famille.relay.Proposal
import store.johnworld.famille.relay.WeekMeal
import store.johnworld.famille.showWeek
import store.johnworld.famille.slot
import store.johnworld.famille.swapMeals
import store.johnworld.famille.swapProposed
import store.johnworld.famille.weekDistance
import store.johnworld.famille.weekPlan
import store.johnworld.famille.weekTitle

private const val LUNCH = "déjeuner"
private const val DINNER = "dîner"

private fun words(slot: MealSlot) = "${dayText(LocalDate.parse(slot.date)).lowercase()}, ${slot.mealType}"

@Composable
fun MealsScreen(state: GastonState, onSettings: () -> Unit, onRetry: () -> Unit, act: Act, onOpen: (String) -> Unit) {
    var view by rememberSaveable { mutableIntStateOf(0) }
    // A meal waiting for one of our recipes, or for the meal to exchange it with.
    var filling by remember { mutableStateOf<MealSlot?>(null) }
    var moving by remember { mutableStateOf<MealSlot?>(null) }
    var picked by remember(state.meals.week) { mutableStateOf<WeekMeal?>(null) }
    BackHandler(filling != null) { filling = null }
    BackHandler(moving != null) { moving = null }

    // While Gaston prepares a week and this page is on screen, look again every few seconds.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.meals.job?.jobId) {
        if (state.meals.job != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) { delay(5_000); act { followPlan() } }
        }
    }

    filling?.let { slot ->
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.padding(20.dp, 8.dp)) { BackTitle("Choisir pour ${words(slot)}", { filling = null }) }
            RecipeList(state, onPick = { filling = null; act { putOnMenu(it, slot) } })
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) {
            PageTitle("Repas", onSettings)
            Segments(listOf("Semaine", "Nos recettes"), view) { view = it; moving = null }
        }
        if (view == 0) Week(state, act, onRetry, onOpen, moving, onMoved = { moving = null }, onPick = { picked = it })
        else Book(state, act, onRetry, onOpen)
    }
    picked?.let { meal ->
        MealSheet(meal, state, onDismiss = { picked = null }, onOpen = { picked = null; onOpen(mealPage(meal.slot)) },
            onIdea = { picked = null; act { askAnotherIdea(meal.slot) } }, onFill = { picked = null; filling = meal.slot },
            onMove = { picked = null; moving = meal.slot })
    }
}

@Composable
private fun Week(
    state: GastonState, act: Act, onRetry: () -> Unit, onOpen: (String) -> Unit, moving: MealSlot?, onMoved: () -> Unit, onPick: (WeekMeal) -> Unit,
) {
    val meals = state.meals
    val today = LocalDate.now()
    val thisWeek = mondayOf(today)
    val proposal = state.proposals.firstOrNull { weekPlan(it)?.week == meals.week }
    if (proposal != null) {
        Review(proposal, state, act, onRetry, onOpen) { WeekHeader(state, today, act) }
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { WeekHeader(state, today, act) }
        if (state.offline) item { OfflineBanner(state, onRetry) }
        val job = meals.job
        if (job != null) item { Preparing(LocalDate.parse(job.weekStart), meals.week, act) }
        else if (meals.failedWeek == meals.week) item { Failed(meals.week, !meals.sending) { act { planWeek(meals.week) } } }
        meals.asking?.let { item { Thinking("Gaston cherche une autre idée", "Pour ${words(it)}. Votre menu ne change pas.") } }
        if (moving != null) item {
            Row(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp)).padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Touchez le repas à échanger avec celui de ${words(moving)}.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                GastonButton("Annuler", onMoved, tone = Tone.Quiet)
            }
        }
        items(state.proposals.filter { p -> proposedSlot(p)?.let { mondayOf(LocalDate.parse(it.date)) == meals.week } == true }, key = { it.proposalId }) {
            ProposalCard(it, state, act, onOpen) {}
        }
        val shown = meals.shown
        when {
            shown == null -> item {
                if (!state.offline) LinearProgressIndicator(Modifier.fillMaxWidth())
                else EmptyPage(Icons.Outlined.EditCalendar, "Semaine pas encore lue", "Elle s’affichera au retour du réseau.")
            }
            shown.isNotEmpty() -> {
                item {
                    WeekTable(meals.week, shown, today, selected = setOfNotNull(moving), lockPast = true) { meal, past ->
                        when {
                            moving == null && past -> if (meal.sheet != null) onOpen(mealPage(meal.slot))
                            moving == null -> onPick(meal)
                            !past && meal.slot != moving -> { act { swapMeals(moving, meal.slot) }; onMoved() }
                        }
                    }
                }
                if (job == null && meals.week >= thisWeek) item {
                    GastonButton("Planifier une autre semaine", { act { planWeek(null) } }, Modifier.fillMaxWidth(), Tone.Soft,
                        Icons.Outlined.EditCalendar, enabled = !meals.sending && !state.offline)
                }
            }
            meals.week < thisWeek -> item { EmptyPage(Icons.Outlined.EditCalendar, "Aucun repas noté", "Rien n’avait été prévu cette semaine-là.") }
            job == null && meals.failedWeek != meals.week -> item {
                EmptyPage(Icons.Outlined.EditCalendar, "Aucun repas cette semaine",
                    "Gaston peut préparer les 14 repas et la liste de courses. Vous relirez tout avant de valider.") {
                    GastonButton("Planifier la semaine", { act { planWeek(meals.week) } }, Modifier.fillMaxWidth(), icon = Icons.Outlined.EditCalendar,
                        enabled = !meals.sending && !state.offline)
                }
            }
        }
    }
}

@Composable
private fun WeekHeader(state: GastonState, today: LocalDate, act: Act) {
    val week = state.meals.week
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ act { showWeek(week.minusWeeks(1)) } }) { Icon(Icons.Outlined.ChevronLeft, "Semaine précédente") }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(weekTitle(week), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(weekDistance(week, today), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        }
        val last = week >= mondayOf(today).plusWeeks(PLANNED_WEEKS - 1)
        IconButton({ act { showWeek(week.plusWeeks(1)) } }, enabled = !last) { Icon(Icons.Outlined.ChevronRight, "Semaine suivante") }
    }
}

/** The week as a table, lunch and dinner side by side. Days gone by are a record: a lock says they no longer change. */
@Composable
private fun WeekTable(
    monday: LocalDate, meals: List<WeekMeal>, today: LocalDate, selected: Set<MealSlot>, lockPast: Boolean, onTap: (WeekMeal, Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp))) {
        Row(Modifier.padding(top = 12.dp, bottom = 6.dp)) {
            Box(Modifier.width(56.dp))
            for (title in listOf("Déjeuner", "Dîner")) Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        }
        for (offset in 0L..6L) {
            val day = monday.plusDays(offset)
            val past = lockPast && day < today
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).then(if (day == today) Modifier.inset(RoundedCornerShape(0.dp)) else Modifier),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(56.dp).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.FRENCH).removeSuffix(".").replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.labelLarge)
                    Box(Modifier.size(32.dp).then(if (day == today) Modifier.background(colors.primary, CircleShape) else Modifier), Alignment.Center) {
                        Text("${day.dayOfMonth}", color = if (day == today) colors.onPrimary else colors.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
                for (type in listOf(LUNCH, DINNER)) {
                    val slot = MealSlot(day.toString(), type)
                    val meal = meals.firstOrNull { it.slot == slot }
                    if (meal == null) Text("—", Modifier.weight(1f).padding(8.dp), color = colors.onSurfaceVariant)
                    else Cell(meal, slot in selected, past, Modifier.weight(1f)) { onTap(meal, past) }
                }
            }
        }
    }
}

@Composable
private fun Cell(meal: WeekMeal, on: Boolean, past: Boolean, modifier: Modifier, onTap: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val front = if (on) colors.onPrimaryContainer else if (past) colors.onSurfaceVariant else colors.onSurface
    Row(
        modifier.padding(2.dp).then(if (on) Modifier.background(colors.primaryContainer, RoundedCornerShape(12.dp)) else Modifier)
            .clickable(role = Role.Button, onClick = onTap).semantics { selected = on; contentDescription = "${meal.recipeName}, ${words(meal.slot)}" }
            .heightIn(min = 56.dp).padding(6.dp),
        Arrangement.spacedBy(4.dp), Alignment.CenterVertically,
    ) {
        Text(meal.recipeName, Modifier.weight(1f), color = front, style = MaterialTheme.typography.bodyMedium)
        if (on) Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = front)
        else if (past) Icon(Icons.Outlined.Lock, null, Modifier.size(16.dp).alpha(.7f), tint = front)
    }
}

@Composable
private fun Thinking(title: String, text: String) {
    Column(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp)).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            GastonMark(40.dp)
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Preparing(prepared: LocalDate, shown: LocalDate, act: Act) {
    if (prepared == shown) {
        Thinking("Gaston prépare votre semaine", "Quelques minutes, en général. Vous pouvez quitter cet écran : la proposition vous attendra ici. Rien n’est appliqué pour l’instant.")
    } else {
        GastonButton("Gaston prépare la semaine du ${dayAndMonth(prepared)}", { act { showWeek(prepared) } }, Modifier.fillMaxWidth(), Tone.Soft)
    }
}

@Composable
private fun Failed(week: LocalDate, free: Boolean, onRetry: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.errorContainer, RoundedCornerShape(24.dp)).padding(20.dp), Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ErrorOutline, null, tint = colors.onErrorContainer)
            Text("La planification n’a pas abouti", color = colors.onErrorContainer, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
        Text("Gaston n’a pas pu terminer la semaine du ${dayAndMonth(week)}. Rien n’a été modifié dans vos repas ni dans vos courses.",
            color = colors.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
        GastonButton("Réessayer", onRetry, Modifier.fillMaxWidth(), icon = Icons.Outlined.Refresh, enabled = free)
    }
}

/** A proposed week: read it, exchange two meals, then keep or refuse the whole. */
@Composable
private fun Review(proposal: Proposal, state: GastonState, act: Act, onRetry: () -> Unit, onOpen: (String) -> Unit, header: @Composable () -> Unit) {
    val plan = weekPlan(proposal) ?: return
    var chosen by rememberSaveable(proposal.proposalId) { mutableStateOf(listOf<MealSlot>()) }
    val free = state.deciding == null && !state.offline && !state.meals.sending
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = pagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { header() }
            if (state.offline) item { OfflineBanner(state, onRetry) }
            item {
                ProposalFrame {
                    ProposalHeader()
                    Text("${plan.meals.size} repas et ${count(plan.articles.size, "article")} de courses à relire.", style = MaterialTheme.typography.bodyMedium)
                    if (!state.meals.shown.isNullOrEmpty()) Text("Valider remplacera le menu actuel de cette semaine.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GastonButton("Échanger les 2", { val (a, b) = chosen; chosen = emptyList(); act { swapProposed(proposal, a, b) } }, tone = Tone.Soft,
                        icon = Icons.Outlined.SwapHoriz, enabled = free && chosen.size == 2)
                    if (chosen.size == 1) GastonButton("Voir la recette", { onOpen(proposedMealPage(proposal.proposalId, chosen[0])) }, tone = Tone.Quiet)
                    else if (chosen.isEmpty()) Text("Touchez deux repas à échanger", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                }
            }
            item {
                WeekTable(plan.week, plan.meals, LocalDate.now(), chosen.toSet(), lockPast = false) { meal, _ ->
                    chosen = if (meal.slot in chosen) chosen - meal.slot else (chosen + meal.slot).takeLast(2)
                }
            }
            articles(plan.articles)
        }
        Row(Modifier.fillMaxWidth().padding(20.dp, 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            GastonButton("Écarter", { act { reject(proposal) } }, tone = Tone.Quiet, enabled = free)
            GastonButton("Tout valider", { act { confirm(proposal) } }, Modifier.weight(1f), icon = Icons.Outlined.Check, enabled = free)
        }
    }
}

private fun LazyListScope.articles(articles: List<String>) {
    if (articles.isEmpty()) return
    item {
        SectionLabel("Courses de cette semaine")
        Column(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp))) {
            articles.forEachIndexed { index, article ->
                if (index > 0) HorizontalDivider()
                Text(article, Modifier.padding(16.dp, 12.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MealSheet(
    meal: WeekMeal, state: GastonState, onDismiss: () -> Unit, onOpen: () -> Unit, onIdea: () -> Unit, onFill: () -> Unit, onMove: () -> Unit,
) = ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
    val day = dayText(LocalDate.parse(meal.date)).lowercase()
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
        Text("${meal.mealType.replaceFirstChar(Char::uppercase)} du $day", style = MaterialTheme.typography.titleLarge)
        Text(meal.recipeName, Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        val online = !state.offline
        val book = Icons.AutoMirrored.Outlined.MenuBook
        if (meal.sheet != null) SheetRow("Voir la recette", onOpen) { Icon(book, null) }
        SheetRow("Demander une autre idée à Gaston", onIdea, online && state.meals.asking == null) { GastonMark(24.dp) }
        SheetRow("Choisir dans nos recettes", onFill, online && !state.meals.book.isNullOrEmpty()) { Icon(book, null) }
        SheetRow("Déplacer ce repas", onMove, online) { Icon(Icons.Outlined.SwapHoriz, null) }
        if (!online) Text("Changer le menu demande une connexion.", style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun SheetRow(text: String, onClick: () -> Unit, enabled: Boolean = true, icon: @Composable () -> Unit) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick).alpha(if (enabled) 1f else .5f).heightIn(min = 56.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        icon()
        Text(text, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Start)
    }
}
