package com.example.hermes.budget.ui.banks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.hermes.budget.BanksState
import com.example.hermes.budget.R
import com.example.hermes.budget.bank.BankText
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

/** Linked banks (SPEC-bank-sync §3): their state, unlink, and linking a new one through the bank's own page. */
@Composable
fun BanksScreen(state: BanksState, onBack: () -> Unit, onLink: (String) -> Unit, onUnlink: (String) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    var confirmUnlink by rememberSaveable { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            Text(stringResource(R.string.banks_title), style = BudgetType.PageTitle)
        }
        state.message?.let {
            Text(it, style = BudgetType.Secondary.copy(color = BudgetColors.WarningText),
                modifier = Modifier.fillMaxWidth().background(BudgetColors.WarningBackground, RoundedCornerShape(10.dp)).padding(12.dp))
        }
        if (state.loading && state.links.isEmpty()) CircularProgressIndicator(color = BudgetColors.Accent)
        if (state.links.isEmpty() && !state.loading) {
            Text(stringResource(R.string.banks_none), style = BudgetType.Secondary)
        }
        state.links.forEach { link ->
            Card {
                Text(link.aspsp, style = BudgetType.BodyStrong)
                Text(BankText.status(link), style = BudgetType.Secondary.copy(
                    color = if (link.expired) BudgetColors.WarningText else BudgetColors.TextSecondary))
                BankText.problem(link)?.let { Text(it, style = BudgetType.Small.copy(color = BudgetColors.WarningText)) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (link.expired) TextButton(onClick = { onLink(link.aspsp) }, enabled = !state.busy) {
                        Text(stringResource(R.string.banks_relink))
                    }
                    if (confirmUnlink == link.id) {
                        TextButton(onClick = { onUnlink(link.id); confirmUnlink = null }, enabled = !state.busy) {
                            Text(stringResource(R.string.banks_unlink_confirm), color = BudgetColors.Negative)
                        }
                        TextButton(onClick = { confirmUnlink = null }) { Text(stringResource(R.string.banks_cancel)) }
                    } else {
                        TextButton(onClick = { confirmUnlink = link.id }, enabled = !state.busy) {
                            Text(stringResource(R.string.banks_unlink))
                        }
                    }
                }
            }
        }
        Card {
            Text(stringResource(R.string.banks_link_title), style = BudgetType.BodyStrong)
            Text(stringResource(R.string.banks_link_help), style = BudgetType.Secondary)
            OutlinedTextField(typed, { typed = it }, label = { Text(stringResource(R.string.banks_search)) },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            BankText.matching(state.banks, typed).take(8).forEach { name ->
                Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = !state.busy) { onLink(name) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = BudgetType.Body, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.banks_link), style = BudgetType.BodyStrong.copy(color = BudgetColors.Accent))
                }
            }
            if (state.busy) CircularProgressIndicator(color = BudgetColors.Accent)
        }
        OutlinedButton(onClick = onBack, shape = RoundedCornerShape(10.dp), modifier = Modifier.heightIn(min = 44.dp)) {
            Text(stringResource(R.string.back))
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(BudgetColors.Surface, RoundedCornerShape(12.dp))
        .border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
