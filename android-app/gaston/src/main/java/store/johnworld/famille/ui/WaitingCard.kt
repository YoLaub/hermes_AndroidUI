package store.johnworld.famille.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import store.johnworld.famille.Waiting
import store.johnworld.famille.cancelWaiting
import store.johnworld.famille.expiryText
import store.johnworld.famille.parisNow
import store.johnworld.famille.waitingText

/** A whole shop ticked without a network must not push the list off the screen. */
private const val SHOWN = 3

/** What the relay has not received yet, the latest first. */
@Composable
fun WaitingCard(waiting: List<Waiting>, act: Act) {
    var all by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val rows = waiting.asReversed().let { if (all) it else it.take(SHOWN) }
    Column(Modifier.padding(top = 16.dp).fillMaxWidth().inset(RoundedCornerShape(24.dp)).padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 8.dp)) {
        Text("En attente d’envoi · ${waiting.size}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        rows.forEachIndexed { index, gesture ->
            if (index > 0) HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(waitingText(gesture), style = MaterialTheme.typography.bodyMedium)
                    Text(expiryText(gesture, parisNow()), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                }
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { act { cancelWaiting(gesture.key) } }, Alignment.Center) {
                    Icon(Icons.Outlined.Close, "Annuler : ${waitingText(gesture)}")
                }
            }
        }
        val more = waiting.size - SHOWN
        if (more > 0) GastonButton(if (all) "Réduire" else "Voir tout", { all = !all }, tone = Tone.Quiet)
    }
}

@Composable
fun OfflineHelp() = Row(Modifier.padding(top = 16.dp), Arrangement.spacedBy(12.dp)) {
    Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text("Hors ligne, vous pouvez ajouter, signaler ce qui manque ou cocher. Tout est envoyé au retour du réseau.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}
