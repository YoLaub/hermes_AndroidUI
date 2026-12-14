package com.example.hermes.tdah.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType
import java.time.ZoneId

/** The calm unavailable banner of the `*-hors-ligne` mock-ups: what is down, what stays readable, since when. */
@Composable
fun OfflineBanner(title: String, body: String, syncedAt: Long?, onRetry: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(TdahColors.CoralTint, RoundedCornerShape(18.dp))
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 16.dp, top = 14.dp, bottom = 6.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Outlined.WifiOff, null, tint = TdahColors.Coral)
        Column(Modifier.weight(1f)) {
            Text(title, style = TdahType.BodyStrong)
            Text(body, style = TdahType.Secondary)
            syncedAt?.let {
                Text(OfflineText.lastSync(it, System.currentTimeMillis(), ZoneId.systemDefault()), style = TdahType.Secondary)
            }
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Réessayer", color = TdahColors.Accent)
            }
        }
    }
}

/** Under a gesture turned off offline: why, so it never looks broken. */
@Composable
fun OfflineReason(text: String = OfflineText.GESTURES_OFF) {
    Text(text, style = TdahType.Secondary, modifier = Modifier.padding(horizontal = 4.dp))
}
