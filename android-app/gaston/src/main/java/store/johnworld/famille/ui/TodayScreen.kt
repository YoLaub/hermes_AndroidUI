package store.johnworld.famille.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AcUnit
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import store.johnworld.famille.GastonState
import store.johnworld.famille.count
import store.johnworld.famille.dayText
import store.johnworld.famille.drawing.DrawnShape
import store.johnworld.famille.durationText
import store.johnworld.famille.nextMeal
import store.johnworld.famille.relay.WeekMeal
import store.johnworld.famille.slot

/** Room for the last item to scroll above the notice bar. */
val pagePadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 96.dp)

@Composable
fun TodayScreen(
    state: GastonState, onSettings: () -> Unit, onRetry: () -> Unit, act: Act, onOpen: (String) -> Unit, onReview: (LocalDate) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { PageTitle("Aujourd’hui", onSettings) }
        if (state.offline) item { OfflineBanner(state, onRetry) }
        val today = state.today
        if (today == null) {
            if (!state.offline) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            return@LazyColumn
        }
        val meal = nextMeal(today.weekMeals, LocalDateTime.now())
        item {
            if (meal != null) MealCard(meal, state.drawings[meal.drawingId].orEmpty()) { onOpen(mealPage(meal.slot)) }
            else EmptyPage(Icons.Outlined.Restaurant, "Rien de prévu", "Aucun repas n’est au menu pour le reste de la journée.")
        }
        if (state.proposals.isNotEmpty()) {
            item {
                Text(if (state.proposals.size == 1) "À valider" else "À valider · ${state.proposals.size}",
                    Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleLarge)
            }
            items(state.proposals, key = { it.proposalId }) { ProposalCard(it, state, act, onOpen, onReview) }
        }
        val notes = today.tasks.map { Icons.Outlined.AcUnit to it } + today.alerts.map { Icons.Outlined.Schedule to it }
        if (notes.isNotEmpty()) item {
            SectionLabel("Pour aujourd’hui")
            notes.forEachIndexed { index, (icon, text) ->
                if (index > 0) HorizontalDivider()
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun MealCard(meal: WeekMeal, drawing: List<DrawnShape>, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().raised(RoundedCornerShape(28.dp))
        .clickable(enabled = meal.sheet != null, onClickLabel = "Voir la recette", onClick = onOpen).padding(24.dp), Arrangement.spacedBy(16.dp)) {
        Text("${dayText(LocalDate.parse(meal.date))} · ${meal.mealType}", style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(meal.recipeName, Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            if (drawing.isNotEmpty()) DishPicture(drawing, Modifier.size(100.dp))
            else Icon(Icons.Outlined.Restaurant, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            meal.sheet?.durationTotal?.let(::durationText)?.takeIf(String::isNotEmpty)?.let { Fact(Icons.Outlined.Schedule, it) }
            meal.sheet?.portions?.let { Fact(Icons.Outlined.Group, count(it, "portion")) }
        }
        if (meal.sheet?.preparation?.any(String::isNotBlank) == true) GastonButton("Cuisiner", onOpen, Modifier.fillMaxWidth(), icon = Icons.Outlined.Restaurant)
    }
}

@Composable
fun Fact(icon: ImageVector, text: String) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}
