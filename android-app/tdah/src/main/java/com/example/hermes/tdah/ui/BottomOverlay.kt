package com.example.hermes.tdah.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.now.NowLayout
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.ui.theme.TdahColors
import com.example.hermes.tdah.ui.theme.TdahType

/** The height of the floating overlay, measured, so the content above can always scroll clear of it. */
class OverlayTail {
    var height by mutableStateOf(0.dp)
    val tail: Dp get() = NowLayout.scrollTail(height)
}

@Composable
fun rememberOverlayTail() = remember { OverlayTail() }

/**
 * The bottom of Now and Vue d’ensemble (mock-up "Maintenant"): the toast above, the waiting chip, then the light
 * Déposer button anchored right, 16 dp above the bar. It floats over the content; [tail] gets its height.
 */
@Composable
fun BoxScope.BottomOverlay(
    toast: Toast?, waiting: Int, tail: OverlayTail,
    onUndo: () -> Unit, onDismissToast: () -> Unit, onCapture: () -> Unit,
) {
    val density = LocalDensity.current
    Column(
        Modifier.align(Alignment.BottomEnd).fillMaxWidth().padding(16.dp)
            .onSizeChanged { tail.height = with(density) { it.height.toDp() } },
        horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        toast?.let { ToastBar(it, onUndo, onDismissToast) }
        OfflineText.waitingCount(waiting)?.let { WaitingChip(it) }
        CaptureButton(onCapture)
    }
}

@Composable
private fun ToastBar(toast: Toast, onUndo: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(TdahColors.Text, RoundedCornerShape(16.dp)).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(toast.text, style = TdahType.Body.copy(color = TdahColors.Deep), modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        if (toast.changeGroupId != null) TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("Annuler", style = TdahType.Label.copy(color = TdahColors.Deep, fontSize = TdahType.Body.fontSize))
        } else TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
            Text("OK", style = TdahType.Label.copy(color = TdahColors.Deep, fontSize = TdahType.Body.fontSize))
        }
    }
}

/** Mock-up "Maintenant": a light 56 dp button, dark text, so it reads as the one way in, without the bar's width. */
@Composable
fun CaptureButton(onCapture: () -> Unit) {
    Button(
        onClick = onCapture, shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(containerColor = TdahColors.Text, contentColor = TdahColors.Deep),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
        contentPadding = PaddingValues(start = 18.dp, end = 22.dp), modifier = Modifier.height(56.dp),
    ) {
        Icon(Icons.Outlined.Add, null, Modifier.size(24.dp), tint = TdahColors.Deep)
        Text("  Déposer", style = TdahType.BodyStrong.copy(color = TdahColors.Deep))
    }
}
