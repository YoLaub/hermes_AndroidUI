package com.example.hermes.tdah.now

import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.data.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The toast of Now and Vue d’ensemble after the person's own action (mock-up "Maintenant", decision D3). */
class NowToastsTest {
    private fun change(id: String, counts: Map<String, Map<String, Int>>, titles: List<String> = emptyList(),
                       groups: List<String> = emptyList()) = Change(id, "agent", "t", false, counts, titles, groups)

    @Test
    fun anUndoThatWorkedClearsTheToast() {
        assertNull(NowToasts.afterUndo(failure = null))
    }

    @Test
    fun anUndoThatFailedSaysWhyAndCanBeDismissed() {
        assertEquals(Toast("Annulation impossible : le relais ne répond pas."),
            NowToasts.afterUndo("Annulation impossible : le relais ne répond pas."))
    }

    @Test
    fun aTurnAskedFromNowEndsOnTheReceiptOfItsFirstChangeUndoable() {
        val grouped = change("g1", mapOf("item" to mapOf("update" to 1)), listOf("Mutuelle"), listOf("Paperasse santé"))
        val chosen = change("g2", mapOf("next_action" to mapOf("insert" to 1)))
        assertEquals(Toast("Regroupé dans « Paperasse santé » : Mutuelle", "g1"), NowToasts.afterTurn(listOf(grouped, chosen)))
    }

    @Test
    fun aNextActionAloneIsNotTheReceiptWhenSomethingElseChanged() {
        val chosen = change("g1", mapOf("next_action" to mapOf("insert" to 1)))
        val sorted = change("g2", mapOf("capture" to mapOf("update" to 1), "item" to mapOf("insert" to 1)), listOf("Garage"))
        assertEquals("g2", NowToasts.afterTurn(listOf(chosen, sorted)).changeGroupId)
        assertEquals("g1", NowToasts.afterTurn(listOf(chosen)).changeGroupId)
    }

    @Test
    fun aTurnWithoutChangeSaysSoWithoutUndo() {
        assertEquals(Toast(NowToasts.NOTHING_CHANGED), NowToasts.afterTurn(emptyList()))
    }

    @Test
    fun aTurnThatFailedSaysSo() {
        assertEquals(Toast(NowToasts.NOT_FINISHED), NowToasts.afterTurn(emptyList(), failed = true))
    }
}
