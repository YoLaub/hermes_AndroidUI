package com.example.hermes.budget.ui.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.hermes.budget.OverviewState
import com.example.hermes.budget.R
import com.example.hermes.budget.ReviewState
import com.example.hermes.budget.overview.Review
import com.example.hermes.budget.overview.ReviewItem
import com.example.hermes.budget.review.ReviewText
import com.example.hermes.budget.ui.Money
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

/** Mario's fortnightly review: the relay's figures first, then his comments, then the earlier reviews. */
@Composable
fun ReviewScreen(
    state: ReviewState,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    onShow: (String) -> Unit,
    onOpenOverview: () -> Unit,
    onAskMario: () -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val review = state.shown
        when {
            state.problem != null -> Card {
                val (message, action) = when (state.problem) {
                    OverviewState.Problem.NoToken -> R.string.overview_no_token to R.string.overview_open_settings
                    OverviewState.Problem.TokenRejected -> R.string.overview_token_rejected to R.string.overview_open_settings
                    OverviewState.Problem.Network -> R.string.overview_network to R.string.overview_retry
                }
                Text(stringResource(message), style = BudgetType.Body)
                TextButton(onClick = if (state.problem == OverviewState.Problem.Network) onRetry else onSettings) {
                    Text(stringResource(action))
                }
            }
            review == null && !state.loaded -> Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                CircularProgressIndicator(color = BudgetColors.Accent)
            }
            review == null -> Card { Text(stringResource(R.string.review_empty), style = BudgetType.Body) }
            else -> {
                Content(review, onOpenOverview, onAskMario)
                val others = state.reviews.filter { it.id != review.id }
                if (others.isNotEmpty()) Card {
                    Text(stringResource(R.string.review_history), style = BudgetType.BodyStrong)
                    others.forEach { other ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { onShow(other.id) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(ReviewText.title(other), style = BudgetType.Body, modifier = Modifier.weight(1f))
                            Text(ReviewText.status(other), style = BudgetType.Small)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Content(review: Review, onOpenOverview: () -> Unit, onAskMario: () -> Unit) {
    val figures = review.figures
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(ReviewText.title(review), style = BudgetType.PageTitle)
        Pill(ReviewText.status(review), warn = review.provisional)
        Text(review.headline, style = BudgetType.Body)
    }
    Card {
        Text(stringResource(R.string.review_balances, ReviewText.short(review.periodEnd)), style = BudgetType.BodyStrong)
        figures.balances.forEach { Line(it.name, Money.format(it.balance, signed = false)) }
        Text(stringResource(R.string.review_period), style = BudgetType.BodyStrong, modifier = Modifier.padding(top = 4.dp))
        Line(stringResource(R.string.review_income), Money.format(figures.income), BudgetColors.Positive)
        Line(stringResource(R.string.review_expenses), Money.format(figures.expenses), BudgetColors.Negative)
        Line(stringResource(R.string.review_net), Money.format(figures.net),
            if (figures.net < 0) BudgetColors.Negative else BudgetColors.Positive, strong = true)
        ReviewText.comparison(figures)?.let { Text(it, style = BudgetType.Small) }
    }
    val overdraft = figures.forecast?.overdraft == true
    if (review.watch.isNotEmpty() || overdraft) Section(stringResource(R.string.review_watch)) {
        if (overdraft) Pill(ReviewText.forecast(figures)!!, warn = true)
        review.watch.forEach { Item(it) }
    }
    if (review.todo.isNotEmpty() || figures.toReview > 0) Section(stringResource(R.string.review_todo)) {
        if (figures.toReview > 0) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (figures.toReview == 1) stringResource(R.string.review_to_review_one)
                else stringResource(R.string.review_to_review, figures.toReview),
                style = BudgetType.Body, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenOverview) { Text(stringResource(R.string.review_see)) }
        }
        review.todo.forEach { Item(it) }
    }
    Section(stringResource(R.string.review_upcoming)) {
        if (!overdraft) ReviewText.forecast(figures)?.let { Text(it, style = BudgetType.Secondary) }
        review.upcoming.forEach { Item(it) }
    }
    if (review.pending.isNotEmpty()) Section(stringResource(R.string.review_pending)) { review.pending.forEach { Item(it) } }
    Button(onClick = onAskMario, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp), shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(containerColor = BudgetColors.Accent)) {
        Text(stringResource(R.string.review_ask_mario))
    }
}

@Composable
private fun Line(label: String, value: String, color: Color = BudgetColors.Text, strong: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = BudgetType.Body, modifier = Modifier.weight(1f))
        Text(value, style = (if (strong) BudgetType.BodyStrong else BudgetType.Body).copy(color = color))
    }
}

@Composable
private fun Item(item: ReviewItem) {
    Row(verticalAlignment = Alignment.Top) {
        Text("•", style = BudgetType.Body, modifier = Modifier.padding(end = 8.dp))
        Text(ReviewText.item(item), style = BudgetType.Body, modifier = Modifier.weight(1f))
        item.amount?.let {
            Text(Money.format(it), style = BudgetType.BodyStrong.copy(
                color = if (it < 0) BudgetColors.Negative else BudgetColors.Positive), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun Pill(text: String, warn: Boolean) {
    Text(text, style = BudgetType.Small.copy(color = if (warn) BudgetColors.WarningText else BudgetColors.Positive),
        modifier = Modifier.background(if (warn) BudgetColors.WarningBackground else BudgetColors.Background,
            RoundedCornerShape(999.dp)).padding(horizontal = 10.dp, vertical = 4.dp))
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card {
        Text(title, style = BudgetType.BodyStrong)
        content()
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(BudgetColors.Surface, RoundedCornerShape(12.dp))
        .border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
