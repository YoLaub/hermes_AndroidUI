package store.johnworld.famille.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import store.johnworld.famille.GastonState
import store.johnworld.famille.decidableHere
import store.johnworld.famille.dishOf
import store.johnworld.famille.proposalText
import store.johnworld.famille.proposalTitle
import store.johnworld.famille.relay.Proposal
import store.johnworld.famille.ticketLines
import store.johnworld.famille.weekPlan

@Composable
fun ProposalHeader() = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    GastonMark(20.dp)
    Text("Proposition de Gaston", Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    Text("Pas encore appliquée", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Normal)
}

@Composable
fun ProposalCard(proposal: Proposal, state: GastonState, act: Act, onOpen: (String) -> Unit, onReview: (LocalDate) -> Unit) = ProposalFrame {
    val colors = MaterialTheme.colorScheme
    ProposalHeader()
    Text(proposalTitle(proposal), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    proposalText(proposal)?.let { Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
    val plan = weekPlan(proposal)
    val here = decidableHere(proposal)
    val dish = dishOf(proposal)
    var choosing by remember { mutableStateOf(false) }
    when {
        state.offline -> "Valider demande une connexion."
        !here && plan == null && dish != null -> "Choisissez le jour pour valider."
        !here && plan == null -> "À relire en détail avant de valider."
        else -> null
    }?.let { Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
    val free = state.deciding == null && !state.offline
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp, Alignment.End)) {
        if (dish != null) GastonButton("Voir", { onOpen(proposalPage(proposal.proposalId)) }, tone = Tone.Quiet)
        GastonButton("Écarter", { act { reject(proposal) } }, tone = Tone.Quiet, enabled = free)
        if (ticketLines(proposal) != null) GastonButton("Vérifier", { onOpen(proposalPage(proposal.proposalId)) }, tone = Tone.Soft)
        else if (plan != null) GastonButton("Relire", { onReview(plan.week) }, tone = Tone.Soft)
        else if (here) GastonButton("Valider", { act { confirm(proposal) } }, tone = Tone.Soft, icon = Icons.Outlined.Check, enabled = free)
        else if (dish != null) GastonButton("Choisir le jour", { choosing = true }, tone = Tone.Soft, enabled = free)
    }
    if (choosing) DaySheet(proposalTitle(proposal), state, onDismiss = { choosing = false }) { choosing = false; act { confirm(proposal, it) } }
}
