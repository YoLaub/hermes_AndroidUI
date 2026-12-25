package store.johnworld.famille.ui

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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import store.johnworld.famille.count

@Composable
fun SettingsScreen(waiting: Int, onBack: () -> Unit, onSignOut: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(pagePadding), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RoundButton(Icons.AutoMirrored.Outlined.ArrowBack, "Retour", onBack)
            Text("Réglages", style = MaterialTheme.typography.titleLarge)
        }
        SectionLabel("Connexion")
        Row(Modifier.fillMaxWidth().raised(RoundedCornerShape(24.dp)).padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(Icons.Outlined.CheckCircle, null, tint = colors.primary)
            Column {
                Text("Connecté", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text("Jeton enregistré sur ce téléphone", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        val shape = RoundedCornerShape(28.dp)
        Row(Modifier.padding(top = 12.dp).fillMaxWidth().clip(shape).border(2.dp, colors.error, shape).clickable(role = Role.Button, onClick = onSignOut)
            .heightIn(min = 56.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Outlined.Logout, null, tint = colors.error)
            Text("Se déconnecter", color = colors.error, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        Text("Vous devrez coller votre jeton de nouveau." + if (waiting > 0) " ${count(waiting, "changement")} pas encore ${if (waiting > 1) "envoyés seront perdus" else "envoyé sera perdu"}." else "", Modifier.fillMaxWidth(), color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
    }
}
