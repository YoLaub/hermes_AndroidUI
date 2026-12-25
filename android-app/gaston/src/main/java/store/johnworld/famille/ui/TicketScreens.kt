package store.johnworld.famille.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import store.johnworld.famille.GastonState
import store.johnworld.famille.TicketLine
import store.johnworld.famille.TicketReading
import store.johnworld.famille.count
import store.johnworld.famille.leaveTicket
import store.johnworld.famille.relay.Proposal
import store.johnworld.famille.sureLines
import store.johnworld.famille.ticketLines

/** The other ways to add: what the "⋮" beside the field opens. */
class OtherWays(val photo: () -> Unit, val file: () -> Unit, val barcode: ((String) -> Unit) -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OtherWaysSheet(offline: Boolean, onDismiss: () -> Unit, onBarcode: () -> Unit, onPhoto: () -> Unit, onFile: () -> Unit, onList: () -> Unit) =
    ModalBottomSheet(onDismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
            Text("Ajouter autrement", Modifier.padding(bottom = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (offline) Text("Tout ceci demande une connexion.", Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.bodyMedium)
            SheetRow("Scanner un code-barres", onBarcode, !offline) { Icon(Icons.Outlined.QrCodeScanner, null) }
            SheetRow("Photographier un ticket de caisse", onPhoto, !offline) { Icon(Icons.Outlined.PhotoCamera, null) }
            SheetRow("Importer un ticket (PDF ou photo)", onFile, !offline) { Icon(Icons.Outlined.PictureAsPdf, null) }
            SheetRow("Gaston, fais ma liste", onList, !offline) { GastonMark(24.dp) }
            Text("Gaston propose, vous validez.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TicketSheet(reading: TicketReading, act: Act, onPhoto: () -> Unit, onFile: () -> Unit) {
    val leave = { act { leaveTicket() } }
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(leave, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
            Text("Lecture du ticket", Modifier.fillMaxWidth().semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            when (reading) {
                is TicketReading.Problem -> {
                    Row(Modifier.fillMaxWidth().background(colors.errorContainer, RoundedCornerShape(20.dp)).padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        Arrangement.spacedBy(14.dp)) {
                        Icon(Icons.Outlined.ErrorOutline, null, tint = colors.onErrorContainer)
                        Text(startingWith(reading.title, reading.text), color = colors.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (reading.fromCamera) {
                        Text("Prenez la photo à plat, bien éclairée, avec le ticket en entier.", Modifier.fillMaxWidth(), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        GastonButton("Reprendre la photo", onPhoto, Modifier.fillMaxWidth(), icon = Icons.Outlined.PhotoCamera)
                    } else GastonButton("Choisir un autre fichier", onFile, Modifier.fillMaxWidth(), icon = Icons.Outlined.PictureAsPdf)
                }
                else -> {
                    GastonMark(104.dp, mood = Mood.Thinking)
                    Text("Gaston lit votre ticket", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.titleLarge)
                    Text("Vous pourrez tout vérifier avant l’ajout au stock.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            GastonButton("Annuler", leave, tone = Tone.Quiet)
        }
    }
}

private fun startingWith(strong: String, rest: String) = buildAnnotatedString {
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(strong) }
    append(" $rest")
}

fun ticketAt(page: String?, state: GastonState): Proposal? =
    state.proposals.firstOrNull { proposalPage(it.proposalId) == page && ticketLines(it) != null }

/** Every line Gaston recognized, the doubtful ones left for the parent to tick. */
@Composable
fun TicketScreen(proposal: Proposal, state: GastonState, act: Act, onBack: () -> Unit) {
    val lines = ticketLines(proposal).orEmpty()
    var kept by rememberSaveable(proposal.proposalId) { mutableStateOf(sureLines(lines).toList()) }
    val doubtful = lines.count { it.doubtful }
    val free = state.deciding == null && !state.offline
    fun leaveOnceDecided(gone: Boolean) { if (gone) onBack() }
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f), contentPadding = pagePadding) {
            item { BackTitle("Vérifier le ticket", onBack, Icons.Outlined.Close) }
            item {
                ProposalFrame(Modifier.padding(vertical = 12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        GastonMark(28.dp)
                        Text(startingWith("Gaston a reconnu ${count(lines.size, "article")}.", "Rien n’est ajouté au stock avant votre accord." + when (doubtful) {
                            0 -> ""
                            1 -> " Vérifiez celui qui est signalé."
                            else -> " Vérifiez les $doubtful signalés."
                        }), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            itemsIndexed(lines) { index, line ->
                if (index > 0) HorizontalDivider()
                LineRow(line, index in kept) { kept = if (it) kept + index else kept - index }
            }
        }
        if (state.offline) Text("Valider demande une connexion.", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.padding(20.dp, 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            GastonButton("Écarter", { act { reject(proposal); leaveOnceDecided(this.state.value.proposals.none { it.proposalId == proposal.proposalId }) } }, tone = Tone.Quiet, enabled = free)
            GastonButton(if (kept.isEmpty()) "Cochez un article" else "Ajouter ${count(kept.size, "article")}",
                { act { confirm(proposal, kept = kept.toSet()); leaveOnceDecided(this.state.value.proposals.none { it.proposalId == proposal.proposalId }) } },
                Modifier.weight(1f), icon = Icons.Outlined.Check, enabled = free && kept.isNotEmpty())
        }
    }
}

@Composable
private fun LineRow(line: TicketLine, kept: Boolean, onKeep: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(kept, role = Role.Checkbox, onValueChange = onKeep).heightIn(min = 64.dp).padding(vertical = 8.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(listOfNotNull(line.label, line.quantity).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        if (line.doubtful) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Info, null, Modifier.size(18.dp))
            Text("À vérifier", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
        }
    }
    CheckMark(kept)
}
