package com.example.hermes.budget.ui.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hermes.budget.OverviewState
import com.example.hermes.budget.R
import com.example.hermes.budget.overview.CategorySpend
import com.example.hermes.budget.overview.Goal
import com.example.hermes.budget.overview.Month
import com.example.hermes.budget.overview.Point
import com.example.hermes.budget.overview.Ring
import com.example.hermes.budget.overview.Scope
import com.example.hermes.budget.overview.Summary
import com.example.hermes.budget.overview.Txn
import com.example.hermes.budget.overview.TxnFilter
import com.example.hermes.budget.ui.Money
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

/** Screens 1–3 of spec §7: the month's balance, flows, categories and latest transactions, per scope. */
@Composable
fun OverviewScreen(
    state: OverviewState,
    onMonth: (Month) -> Unit,
    onScope: (Scope) -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    onManageCategories: () -> Unit,
    onOpenTransactions: (TxnFilter, String) -> Unit,
    onManageBanks: () -> Unit = {},
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MonthBar(state.month, onMonth)
        ScopeFilter(state.scope, onScope)
        when {
            state.problem != null -> ProblemCard(state.problem, onRetry, onSettings)
            state.summary == null -> Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                CircularProgressIndicator(color = BudgetColors.Accent)
            }
            else -> Content(state.summary, onManageCategories, onOpenTransactions)
        }
        androidx.compose.material3.TextButton(onClick = onManageBanks, modifier = Modifier.heightIn(min = 44.dp)) {
            Text(stringResource(R.string.banks_open))
        }
    }
}

@Composable
private fun MonthBar(month: Month, onMonth: (Month) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onMonth(month.plus(-1)) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.overview_previous_month))
        }
        Text(month.label(), style = BudgetType.PageTitle, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
        IconButton(onClick = { onMonth(month.plus(1)) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.overview_next_month))
        }
    }
}

@Composable
private fun ScopeFilter(scope: Scope, onScope: (Scope) -> Unit) {
    val labels = mapOf(Scope.All to R.string.scope_all, Scope.Checking to R.string.scope_checking,
        Scope.Savings to R.string.scope_savings)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Scope.entries.forEach { entry ->
            val selected = entry == scope
            Text(
                stringResource(labels.getValue(entry)),
                style = BudgetType.BodyStrong.copy(color = if (selected) BudgetColors.Surface else BudgetColors.Accent),
                modifier = Modifier.heightIn(min = 44.dp)
                    .background(if (selected) BudgetColors.Accent else Color.Transparent, RoundedCornerShape(999.dp))
                    .border(1.dp, BudgetColors.Accent, RoundedCornerShape(999.dp))
                    .clickable { onScope(entry) }
                    .padding(horizontal = 16.dp, vertical = 11.dp),
            )
        }
    }
}

@Composable
private fun Content(summary: Summary, onManageCategories: () -> Unit, onOpen: (TxnFilter, String) -> Unit) {
    Card {
        Text(stringResource(R.string.overview_balance), style = BudgetType.Secondary)
        Text(Money.format(summary.balance, signed = false), style = BudgetType.KeyFigure)
        if (summary.scope == Scope.Savings.wire) {
            Flows(listOf(R.string.overview_deposits to (summary.deposits ?: 0), R.string.overview_withdrawals to
                (summary.withdrawals ?: 0), R.string.overview_interest to (summary.interest ?: 0)))
        } else {
            Flows(listOf(R.string.overview_income to summary.income, R.string.overview_expenses to summary.expenses,
                R.string.overview_net to summary.net))
        }
        if (summary.scope == Scope.Checking.wire && summary.internalTransfers != 0L) {
            Text(stringResource(R.string.overview_internal_transfers, Money.format(summary.internalTransfers)),
                style = BudgetType.Small)
        }
    }
    summary.categories?.let { Categories(it, onManageCategories, onOpen) }
    summary.balanceCurve?.let { Curve(it) }
    summary.goals?.takeIf { it.isNotEmpty() }?.let { Goals(it) }
    val allTitle = stringResource(R.string.transactions_all)
    Latest(summary.latest.take(if (summary.scope == Scope.Savings.wire) 2 else 3), summary.transactionCount,
        onSeeAll = { onOpen(TxnFilter.All, allTitle) })
}

@Composable
private fun Flows(items: List<Pair<Int, Long>>) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        items.forEach { (label, amount) ->
            Column(Modifier.weight(1f)) {
                Text(stringResource(label), style = BudgetType.Small)
                Text(Money.format(amount), style = BudgetType.BodyStrong.copy(color = amountColor(amount)),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Categories(spending: List<CategorySpend>, onManage: () -> Unit, onOpen: (TxnFilter, String) -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.overview_categories), style = BudgetType.BodyStrong, modifier = Modifier.weight(1f))
            TextButton(onClick = onManage) { Text(stringResource(R.string.overview_manage)) }
        }
        if (spending.isEmpty()) {
            Text(stringResource(R.string.overview_no_spending), style = BudgetType.Secondary)
            return@Card
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            val segments = Ring.segments(spending)
            Canvas(Modifier.size(112.dp)) {
                var start = -90f
                val stroke = 18.dp.toPx()
                segments.forEach { segment ->
                    val sweep = segment.fraction * 360f
                    drawArc(parse(segment.color), start, sweep - 1.5f, useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                        style = Stroke(stroke))
                    start += sweep
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val unclassified = stringResource(R.string.overview_unclassified)
                var open by rememberSaveable { mutableStateOf(setOf<String>()) }
                spending.forEach { category ->
                    val name = category.name ?: unclassified
                    val groupId = category.categoryId?.takeIf { category.children.isNotEmpty() }
                    if (groupId != null) {
                        val expanded = groupId in open
                        SpendRow(name, category.color, category.amount, expanded = expanded) {
                            open = if (expanded) open - groupId else open + groupId
                        }
                        if (expanded) category.children.forEach { child ->
                            val childName = child.name ?: unclassified
                            SpendRow(childName, child.color, child.amount, indent = true) {
                                onOpen(child.categoryId?.let { TxnFilter.Category(it) } ?: TxnFilter.Unclassified, childName)
                            }
                        }
                    } else {
                        SpendRow(name, category.color, category.amount) {
                            onOpen(category.categoryId?.let { TxnFilter.Category(it) } ?: TxnFilter.Unclassified, name)
                        }
                    }
                }
            }
        }
    }
}

/** One legend line; a group's line ([expanded] not null) folds its categories open or shut instead of opening a list. */
@Composable
private fun SpendRow(name: String, color: String?, amount: Long, indent: Boolean = false, expanded: Boolean? = null,
                     onClick: () -> Unit) {
    Row(Modifier.heightIn(min = 32.dp).clickable(onClick = onClick).padding(start = if (indent) 18.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(if (indent) 8.dp else 10.dp).background(parse(color ?: Ring.UNCLASSIFIED_COLOR), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(name, style = if (indent) BudgetType.Small else BudgetType.Body,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(Money.formatWhole(amount), style = if (indent) BudgetType.Small else BudgetType.Body)
        Icon(when (expanded) {
            null -> Icons.AutoMirrored.Filled.KeyboardArrowRight
            true -> Icons.Filled.KeyboardArrowUp
            false -> Icons.Filled.KeyboardArrowDown
        }, contentDescription = expanded?.let { stringResource(if (it) R.string.overview_group_fold else R.string.overview_group_unfold) },
            tint = BudgetColors.TextSecondary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Curve(points: List<Point>) {
    Card {
        Text(stringResource(R.string.overview_curve), style = BudgetType.BodyStrong)
        val values = points.map { it.balance.toFloat() }
        val low = values.minOrNull() ?: 0f
        val high = values.maxOrNull() ?: 0f
        Canvas(Modifier.fillMaxWidth().height(96.dp)) {
            if (values.size < 2) return@Canvas
            val range = (high - low).takeIf { it > 0f } ?: 1f
            val path = Path()
            values.forEachIndexed { i, v ->
                val x = size.width * i / (values.size - 1)
                val y = size.height - (v - low) / range * size.height * 0.85f - size.height * 0.075f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, BudgetColors.Accent, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(Month.parse(points.first().month).label(), style = BudgetType.Small)
            Text(Month.parse(points.last().month).label(), style = BudgetType.Small)
        }
    }
}

@Composable
private fun Goals(goals: List<Goal>) {
    Card {
        Text(stringResource(R.string.overview_goals), style = BudgetType.BodyStrong)
        goals.forEach { goal ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row {
                    Text(goal.name, style = BudgetType.Body, modifier = Modifier.weight(1f))
                    Text("${Money.format(goal.savedAmount, signed = false)} / ${Money.format(goal.targetAmount, signed = false)}",
                        style = BudgetType.Small)
                }
                LinearProgressIndicator(
                    progress = { (goal.savedAmount.toFloat() / goal.targetAmount.coerceAtLeast(1)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp), color = BudgetColors.Accent,
                    trackColor = BudgetColors.Rule,
                )
            }
        }
    }
}

@Composable
private fun Latest(transactions: List<Txn>, count: Int, onSeeAll: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.overview_latest), style = BudgetType.BodyStrong)
                Text(stringResource(R.string.overview_count, count), style = BudgetType.Small)
            }
            if (count > 0) TextButton(onClick = onSeeAll) { Text(stringResource(R.string.overview_see_all)) }
        }
        if (transactions.isEmpty()) Text(stringResource(R.string.overview_no_transaction), style = BudgetType.Secondary)
        transactions.forEach { TxnRow(it) }
    }
}

/** One transaction: label, date, "À vérifier" badge and hint, signed amount. */
@Composable
internal fun TxnRow(txn: Txn) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(txn.label, style = BudgetType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(txn.date.split("-").reversed().joinToString("/"), style = BudgetType.Small)
                if (txn.status == "to_review") ReviewBadge()
            }
            if (txn.status == "to_review" && !txn.reviewHint.isNullOrBlank()) {
                Text(txn.reviewHint, style = BudgetType.Small, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(Money.format(txn.amount), style = BudgetType.BodyStrong.copy(color = amountColor(txn.amount)))
    }
}

@Composable
private fun ReviewBadge() {
    Text(stringResource(R.string.overview_to_review), style = BudgetType.Small.copy(color = BudgetColors.WarningText),
        modifier = Modifier.background(BudgetColors.WarningBackground, RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp))
}

@Composable
internal fun ProblemCard(problem: OverviewState.Problem, onRetry: () -> Unit, onSettings: () -> Unit) {
    Card {
        val (message, action) = when (problem) {
            OverviewState.Problem.NoToken -> R.string.overview_no_token to R.string.overview_open_settings
            OverviewState.Problem.TokenRejected -> R.string.overview_token_rejected to R.string.overview_open_settings
            OverviewState.Problem.Network -> R.string.overview_network to R.string.overview_retry
        }
        Text(stringResource(message), style = BudgetType.Body)
        TextButton(onClick = if (problem == OverviewState.Problem.Network) onRetry else onSettings) {
            Text(stringResource(action))
        }
    }
}

@Composable
internal fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(BudgetColors.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

private fun amountColor(cents: Long): Color = when {
    cents > 0 -> BudgetColors.Positive
    cents < 0 -> BudgetColors.Negative
    else -> BudgetColors.Text
}

private fun parse(hex: String): Color = Color(android.graphics.Color.parseColor(hex))
