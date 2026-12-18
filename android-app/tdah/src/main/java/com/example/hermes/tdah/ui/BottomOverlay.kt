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
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/**
 * Mock-up "Maintenant": a dark toast, a green check when the change is recorded, and an amber Annuler with its icon.
 * Without a change to undo (a refusal, a pending request) it is dismissed with OK.
 */
@Composable
internal fun ToastBar(toast: Toast, onUndo: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().shadow(8.dp, RoundedCornerShape(18.dp)).background(TdahColors.Surface, RoundedCornerShape(18.dp))
            .semantics { liveRegion = LiveRegionMode.Polite }.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (toast.changeGroupId != null) Icon(Icons.Outlined.CheckCircle, null, Modifier.size(22.dp), tint = TdahColors.Green)
        Text(toast.text, style = TdahType.Body.copy(fontSize = 16.sp, lineHeight = 22.sp),
            modifier = Modifier.weight(1f).padding(vertical = 10.dp))
        val action = TdahType.Label.copy(color = TdahColors.Accent, fontSize = 16.sp)
        if (toast.changeGroupId != null) TextButton(onClick = onUndo, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.AutoMirrored.Outlined.Undo, null, Modifier.size(18.dp), tint = TdahColors.Accent)
            Text("  Annuler", style = action)
        } else TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("OK", style = action) }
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
