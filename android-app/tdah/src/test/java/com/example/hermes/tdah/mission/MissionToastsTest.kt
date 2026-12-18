package com.example.hermes.tdah.mission

import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.data.TdahApi
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The relay's answer to each of the person's mission decisions, told as it is: undo when it wrote, its refusal else. */
class MissionToastsTest {

    private fun receipt(group: String?) = TdahApi.WriteReceipt(changeGroupId = group, rows = if (group == null) 0 else 1)

    @Test
    fun aGrantIsUndoableAndNamesTheCapability() {
        assertEquals(Toast("Autorisation accordée : Lire ton calendrier", "g1"),
            MissionToasts.granted("calendar.read", receipt("g1")))
    }

    @Test
    fun aGrantThatWroteNothingSaysSoWithoutUndo() {
        assertEquals(Toast("Déjà accordée : Lire ton calendrier"), MissionToasts.granted("calendar.read", receipt(null)))
    }

    @Test
    fun aRevocationIsUndoable() {
        assertEquals(Toast("Autorisation retirée : Créer et modifier tes éléments", "g2"),
            MissionToasts.revoked("items.write", receipt("g2")))
        assertEquals(Toast("Déjà retirée : Créer et modifier tes éléments"), MissionToasts.revoked("items.write", receipt(null)))
    }

    @Test
    fun theVerifiedCheckIsUndoable() {
        assertEquals(Toast("Résultat vérifié", "g3"), MissionToasts.verified(true, receipt("g3")))
        assertEquals(Toast("Vérification retirée", "g4"), MissionToasts.verified(false, receipt("g4")))
    }

    @Test
    fun aConfirmationRunsTheActionUndoably() {
        assertEquals(Toast("Action confirmée : l’agent l’a faite", "g5"), MissionToasts.confirmed(receipt("g5")))
    }

    @Test
    fun aRejectionWritesNothingToUndo() {
        assertNull(MissionToasts.rejected().changeGroupId)
        assertEquals("Action refusée : rien n’a été fait", MissionToasts.rejected().text)
    }

    @Test
    fun aRefusalGivesTheRelaysMessageNeverASuccess() {
        val toast = MissionToasts.refusal(TdahApi.Refused("TDAH_NOT_FOUND",
            "confirmation unknown, already used, rejected or expired"), "Pas confirmé")
        assertNull(toast.changeGroupId)
        assertEquals("Pas confirmé : introuvable, déjà traité ou expiré. " +
            "Le relais dit : « confirmation unknown, already used, rejected or expired »", toast.text)
    }

    @Test
    fun eachRelayCodeIsExplained() {
        fun text(code: String) = MissionToasts.refusal(TdahApi.Refused(code, "m"), "Pas fait").text
        assertTrue(text("INVALID_ARGUMENTS").startsWith("Pas fait : le relais refuse cette demande."))
        assertTrue(text("TDAH_NOT_AUTHORISED").startsWith("Pas fait : autorisation manquante."))
        assertTrue(text("TDAH_UNDO_REFUSED").startsWith("Pas fait : une modification plus récente en dépend"))
        assertTrue(text("SOMETHING_NEW").startsWith("Pas fait : refusé par le relais."))
    }

    @Test
    fun aRelayOutOfReachOrATokenRefusedIsTold() {
        assertEquals("Pas fait : le relais ne répond pas.", MissionToasts.refusal(IOException("x"), "Pas fait").text)
        assertEquals("Pas fait : le relais refuse le jeton.",
            MissionToasts.refusal(TdahApi.TokenRejected(), "Pas fait").text)
    }

    @Test
    fun aTimeoutSaysTheAnswerIsUnknownNotThatNothingHappened() {
        val text = MissionToasts.refusal(java.net.SocketTimeoutException("timeout"), "Pas accordée").text
        assertEquals(MissionToasts.UNKNOWN_ANSWER, text)
        assertTrue(!text.startsWith("Pas accordée"))
    }

    // ── Appointments (mock-ups 12a and 12b) ──────────────────────────────────

    @Test
    fun grantingTheCalendarSaysNothingIsCreatedWithoutConfirmation() {
        assertEquals(Toast("Accès accordé — Je ne crée toujours rien sans ta confirmation.", "g5"),
            MissionToasts.granted("calendar.write", receipt("g5")))
        assertEquals(Toast("Déjà accordée : Écrire dans ton calendrier"), MissionToasts.granted("calendar.write", receipt(null)))
    }

    @Test
    fun refusingAnAppointmentSaysNothingWasCreated() {
        assertEquals(Toast("Refusé — Rien n’a été créé."), MissionToasts.appointmentRejected())
    }

    @Test
    fun androidsRefusalIsToldWithNothingSent() {
        assertEquals("Android n’a pas donné l’accès au calendrier : rien n’a été créé. " +
            "Tu peux l’accorder dans les réglages du téléphone.", MissionToasts.calendarDenied(cancelling = false).text)
        assertEquals("Android n’a pas donné l’accès au calendrier : rien n’a été supprimé. " +
            "Tu peux l’accorder dans les réglages du téléphone.", MissionToasts.calendarDenied(cancelling = true).text)
    }
}
