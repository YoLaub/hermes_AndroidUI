package com.example.hermes.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.example.hermes.R

/** "HH:mm:ss" since the start; hours keep counting past a day. */
fun formatElapsed(elapsedMs: Long): String {
    val total = maxOf(0L, elapsedMs) / 1000
    return "%02d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
}

/** Short stop confirmation: Arrêter is the default action, two taps at most from anywhere. */
@Composable
fun StopControlDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ConfirmDialog(
        title = stringResource(R.string.session_stop_title),
        message = stringResource(R.string.session_stop_message),
        confirmLabel = stringResource(R.string.session_stop),
        destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
