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
import com.example.hermes.budget.ui.Money
import com.example.hermes.budget.ui.overview.Card
import com.example.hermes.budget.ui.overview.ProblemCard
import com.example.hermes.budget.ui.overview.TxnRow
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

/** Every transaction of the month for "Tout voir", or one category's (Non classé included), most recent first. */
@Composable
fun TransactionsScreen(state: TransactionsState, onBack: () -> Unit, onRetry: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            Column(Modifier.weight(1f)) {
                Text(state.title, style = BudgetType.PageTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state.month.label(), style = BudgetType.Small)
            }
        }
        when {
            state.problem != null -> ProblemCard(state.problem, onRetry, onSettings)
            state.loading -> Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                CircularProgressIndicator(color = BudgetColors.Accent)
            }
            state.items.isEmpty() -> Card { Text(stringResource(R.string.transactions_empty), style = BudgetType.Secondary) }
            else -> {
                Text(stringResource(R.string.transactions_total, state.items.size, Money.format(state.items.sumOf { it.amount })),
                    style = BudgetType.Secondary)
                Card {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(state.items, key = { it.id }) { txn ->
                            TxnRow(txn)
                            if (txn != state.items.last()) HorizontalDivider(Modifier.padding(top = 10.dp), color = BudgetColors.Rule)
                        }
                    }
                }
            }
        }
    }
}
