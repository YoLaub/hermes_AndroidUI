package com.example.hermes.tdah.now

import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.capture.PhotoDrop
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
        // Plain sentences, as the mock-up toasts (« Marquée comme faite »), saying where the agent's answer is.
        assertEquals(Toast("Rien n’a changé. La réponse de l’agent est dans Agent."), NowToasts.afterTurn(emptyList()))
    }

    @Test
    fun aTurnThatFailedSaysSo() {
        assertEquals(Toast("L’agent n’a pas fini. Le détail est dans Agent."), NowToasts.afterTurn(emptyList(), failed = true))
    }

    @Test
    fun aReceiptUndoneFromTheAgentTabTakesItsToastAway() {
        val toast = Toast("Regroupé dans « Paperasse santé »", "g1")
        assertNull(NowToasts.afterReceiptUndone(toast, "g1"))
        assertEquals(toast, NowToasts.afterReceiptUndone(toast, "g2"))
        assertNull(NowToasts.afterReceiptUndone(null, "g1"))
    }

    @Test
    fun onlyTheTurnThatCarriesTheRequestWantsTheReceipt() {
        val asked = setOf("Regroupe « Mutuelle » avec ce qui va ensemble.")
        // A capture flushed after a failed turn, or the next message typed, is not the Regrouper turn.
        assertEquals(emptySet<String>(), NowToasts.carried("Appeler le garage", asked))
        // Queued messages leave together, joined: the Regrouper request is in that turn.
        assertEquals(asked, NowToasts.carried("Et le plombier\n\nRegroupe « Mutuelle » avec ce qui va ensemble.", asked))
    }

    @Test
    fun aDropThatDidNotLeaveLosesItsToastAndAPhotoSaysItWasNotSent() {
        assertEquals(null, NowToasts.afterUnsent(Toast(NowToasts.DROPPED)))
        assertEquals(null, NowToasts.afterUnsent(Toast(NowToasts.GROUPING)))
        assertEquals(Toast(PhotoDrop.NOT_SENT), NowToasts.afterUnsent(Toast(PhotoDrop.SENDING)))
        assertEquals(Toast("Fait", "g1"), NowToasts.afterUnsent(Toast("Fait", "g1")))
        assertEquals(null, NowToasts.afterUnsent(null))
    }

    @Test
    fun offlineAToastOffersNoUndoItCouldNotSend() {
        val toast = Toast("Prochaine action : Appeler", "g1")
        assertEquals(Toast("Prochaine action : Appeler"), NowToasts.shown(toast, offline = true))
        assertEquals(toast, NowToasts.shown(toast, offline = false))
        assertNull(NowToasts.shown(null, offline = true))
    }
}
