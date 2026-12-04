package com.example.hermes.budget.ui.transactions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hermes.budget.R
import com.example.hermes.budget.TransactionsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import com.example.hermes.budget.overview.Category
import com.example.hermes.budget.overview.Txn
import com.example.hermes.budget.ui.Money
import com.example.hermes.budget.ui.categories.CategoryEditor
import com.example.hermes.budget.ui.categories.Swatch
import com.example.hermes.budget.ui.overview.Card
import com.example.hermes.budget.ui.overview.ProblemCard
import com.example.hermes.budget.ui.overview.TxnRow
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

/**
 * Every transaction of the month for "Tout voir", or one category's (Non classé included), most recent first.
 * Any operation opens the choice of its category (to file it or fix Mario's), which can open the creation of a new one.
 */
@Composable
fun TransactionsScreen(
    state: TransactionsState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSettings: () -> Unit,
    onPick: (Txn) -> Unit,
    onChoose: (Category) -> Unit,
    onNewCategory: () -> Unit,
    onCreate: (Map<String, Any?>) -> Unit,
    onInternalTransfer: () -> Unit,
) {
    when (val step = state.step) {
        is TransactionsState.Step.Choose -> Choose(state, step.txn, onBack, onChoose, onNewCategory, onInternalTransfer)
        is TransactionsState.Step.Create -> Create(state, step.txn, onBack, onCreate)
        TransactionsState.Step.List -> TransactionList(state, onBack, onRetry, onSettings, onPick)
    }
}

@Composable
private fun Header(title: String, subtitle: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = BudgetType.PageTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = BudgetType.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Message(text: String?) {
    text ?: return
    Text(text, style = BudgetType.Secondary.copy(color = BudgetColors.WarningText),
        modifier = Modifier.fillMaxWidth().background(BudgetColors.WarningBackground, RoundedCornerShape(10.dp)).padding(12.dp))
}

@Composable
private fun Choose(state: TransactionsState, txn: Txn, onBack: () -> Unit, onChoose: (Category) -> Unit, onNew: () -> Unit,
                   onInternalTransfer: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(stringResource(R.string.classify_title), txn.label, onBack)
        Card { TxnRow(txn) }
        Message(state.message)
        OutlinedButton(onClick = onNew, enabled = !state.busy, shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.classify_new)) }
        if (txn.kind != "internal_transfer") {
            OutlinedButton(onClick = onInternalTransfer, enabled = !state.busy, shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.classify_transfer)) }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = BudgetColors.Accent)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.categories, key = { it.id }) { category ->
                val inGroup = category.parentId != null && state.categories.any { it.id == category.parentId }
                Row(Modifier.fillMaxWidth().padding(start = if (inGroup) 24.dp else 0.dp).heightIn(min = 52.dp)
                    .background(BudgetColors.Surface, RoundedCornerShape(12.dp))
                    .border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp))
                    .clickable(enabled = !state.busy) { onChoose(category) }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Swatch(category.color)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(category.name, style = BudgetType.BodyStrong)
                        if (category.description.isNotBlank()) {
                            Text(category.description, style = BudgetType.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Create(state: TransactionsState, txn: Txn, onBack: () -> Unit, onCreate: (Map<String, Any?>) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(stringResource(R.string.categories_new), txn.label, onBack)
        Message(state.message)
        CategoryEditor(null, state.busy, state.categories, onCancel = onBack, onSave = onCreate)
    }
}

@Composable
private fun TransactionList(state: TransactionsState, onBack: () -> Unit, onRetry: () -> Unit, onSettings: () -> Unit,
                            onPick: (Txn) -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Header(state.title, state.month.label(), onBack)
        when {
            state.problem != null -> ProblemCard(state.problem, onRetry, onSettings)
            state.loading -> Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                CircularProgressIndicator(color = BudgetColors.Accent)
            }
            state.items.isEmpty() -> Card { Text(stringResource(R.string.transactions_empty), style = BudgetType.Secondary) }
            else -> {
                Text(stringResource(R.string.transactions_total, state.items.size, Money.format(state.items.sumOf { it.amount })),
                    style = BudgetType.Secondary)
                Text(stringResource(R.string.classify_hint), style = BudgetType.Small)
                Card {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.items, key = { it.id }) { txn ->
                            Box(Modifier.clickable { onPick(txn) }) { TxnRow(txn) }
                            if (txn != state.items.last()) HorizontalDivider(Modifier.padding(top = 10.dp), color = BudgetColors.Rule)
                        }
                    }
                }
            }
        }
    }
}
