package com.example.hermes.tdah.now

import com.example.hermes.tdah.Toast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The toast of Now and Vue d’ensemble after the person's own action (mock-up "Maintenant", decision D3). */
class NowToastsTest {
    @Test
    fun anUndoThatWorkedClearsTheToast() {
        assertNull(NowToasts.afterUndo(failure = null))
    }

    @Test
    fun anUndoThatFailedSaysWhyAndCanBeDismissed() {
        assertEquals(Toast("Annulation impossible : le relais ne répond pas."),
            NowToasts.afterUndo("Annulation impossible : le relais ne répond pas."))
    }
}
