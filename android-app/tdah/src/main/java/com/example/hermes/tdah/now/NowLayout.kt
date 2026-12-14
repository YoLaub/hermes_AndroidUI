package com.example.hermes.tdah.now

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Now and Vue d’ensemble share a floating overlay at the bottom: the toast, the waiting chip and the Déposer button.
 * The content scrolls under it, so its tail must follow the overlay's real height, or the last row (Regrouper,
 * Abandonner, « En choisir une autre ») can never be scrolled into view.
 */
object NowLayout {
    /** Between the last row and the top of the overlay. */
    val Gap: Dp = 16.dp

    fun scrollTail(overlayHeight: Dp): Dp = overlayHeight + Gap
}
