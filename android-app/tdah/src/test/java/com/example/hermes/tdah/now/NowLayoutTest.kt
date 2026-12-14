package com.example.hermes.tdah.now

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scroll tail of Now and Vue d’ensemble: the last row can always be scrolled above the floating overlay. */
class NowLayoutTest {
    @Test
    fun theTailIsTheOverlayHeightPlusAGap() {
        assertEquals(16.dp, NowLayout.scrollTail(0.dp))
        assertEquals(196.dp, NowLayout.scrollTail(180.dp))
    }

    @Test
    fun theTailGrowsWhenTheToastAndTheWaitingChipShow() {
        val atRest = NowLayout.scrollTail(72.dp)
        val withToast = NowLayout.scrollTail(72.dp + 66.dp + 46.dp)
        assertTrue(withToast - atRest == 112.dp)
    }
}
