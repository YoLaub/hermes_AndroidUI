package com.example.hermes.tdah.mission

import com.example.hermes.tdah.data.Authorisation
import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.MissionDocument
import com.example.hermes.tdah.data.PendingAction
import com.example.hermes.tdah.offline.OfflineText
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Screen 4 of spec §7, mission side: what the person reads and may decide, in plain French, never a raw key. */
class MissionDetailTest {

    private fun mission(status: String = "running", reason: String? = "Je rédige", result: String? = null,
                        verified: Boolean = false, authorisations: List<Authorisation> = emptyList(),
                        document: MissionDocument? = null, pending: List<PendingAction> = emptyList()) =
        Mission(id = "m1", projectId = "p1", goal = "Rédiger la lettre", limits = "Brouillon seulement",
            status = status, statusReason = reason, result = result, resultVerified = verified,
            authorisations = authorisations, document = document, pendingActions = pending)

    private fun grant(id: String, capability: String, valid: Boolean) =
        Authorisation(id = id, capability = capability, valid = valid)

    private fun action(id: String, tool: String = "tdah_create_item", status: String = "open",
                       title: String? = null, itemTitle: String? = null) =
        PendingAction(id = id, missionId = "m1", tool = tool, reason = "Ça dépasse mes limites", status = status,
            arguments = JsonObject(title?.let { mapOf("title" to JsonPrimitive(it)) } ?: emptyMap()),
            itemTitle = itemTitle)

    @Test
    fun everyCapabilityHasAPlainFrenchName() {
        assertEquals("Créer et modifier tes éléments", Capabilities.name("items.write"))
        assertEquals("Écrire le document de la mission", Capabilities.name("document.write"))
        assertEquals("Lire ton calendrier", Capabilities.name("calendar.read"))
        assertEquals("Écrire dans ton calendrier", Capabilities.name("calendar.write"))
        assertEquals("Une autorisation inconnue", Capabilities.name("web.post"))
    }

    @Test
    fun theFourCapabilitiesAreShownGrantedOrNot() {
        val view = MissionDetail.of(mission(authorisations = listOf(
            grant("a1", "document.write", valid = false), grant("a2", "document.write", valid = true),
            grant("a3", "items.write", valid = false))), open = emptyList(), offline = false)
        assertEquals(listOf("items.write", "document.write", "calendar.read", "calendar.write"),
            view.authorisations.map { it.key })
        assertEquals(listOf(false, true, false, false), view.authorisations.map { it.granted })
        // Revoking ends the valid row, never a revoked one.
        assertEquals("a2", view.authorisations[1].authorisationId)
        assertNull(view.authorisations[0].authorisationId)
        assertTrue(view.authorisations.none { it.title.contains(".") })
        assertTrue(view.authorisations.all { it.detail.isNotBlank() })
    }

    @Test
    fun aMissingAuthorisationReasonNamesTheCapabilityInFrench() {
        val view = MissionDetail.of(mission(status = "blocked", reason = "Autorisation manquante : document.write"),
            open = emptyList(), offline = false)
        assertEquals("Autorisation manquante : Écrire le document de la mission", view.reason)
        assertEquals("Bloquée", view.chip)
        assertEquals("blocked", view.status)
        val granted = MissionDetail.of(mission(status = "needs_decision", reason = "Autorisation accordée : items.write"),
            open = emptyList(), offline = false)
        assertEquals("Autorisation accordée : Créer et modifier tes éléments", granted.reason)
    }

    @Test
    fun anUnknownCapabilityInAReasonIsSaidNaturally() {
        assertEquals("Autorisation manquante : une autorisation inconnue (web.post)",
            Capabilities.reason("Autorisation manquante : web.post"))
    }

    @Test
    fun anyOtherReasonIsShownInFull() {
        val long = "La page de test est prête. L’agent demande ton accord pour la mettre en ligne."
        assertEquals(long, MissionDetail.of(mission(reason = long), emptyList(), offline = false).reason)
        assertNull(MissionDetail.of(mission(reason = " "), emptyList(), offline = false).reason)
    }

    @Test
    fun goalLimitsResultAndDocumentAreShown() {
        val view = MissionDetail.of(mission(status = "done", result = "La lettre est prête",
            document = MissionDocument("d1", "# Lettre\n\nMadame,")), emptyList(), offline = false)
        assertEquals("Rédiger la lettre", view.goal)
        assertEquals("Brouillon seulement", view.limits)
        assertEquals("La lettre est prête", view.result)
        assertEquals("# Lettre\n\nMadame,", view.document)
        assertNull(MissionDetail.of(mission(), emptyList(), offline = false).document)
    }

    @Test
    fun onlyTheOpenProposalsAreOfferedWithWhatTheyTouch() {
        val pending = listOf(action("c1", title = "Envoyer"), action("c2", status = "expired"),
            action("c3", status = "confirmed"), action("c4", tool = "tdah_update_item"),
            action("c5", tool = "tdah_write_mission_document"))
        val open = listOf(action("c1", itemTitle = "Envoyer"), action("c4", tool = "tdah_update_item", itemTitle = "Garage"),
            action("c5", tool = "tdah_write_mission_document"))
        val rows = MissionDetail.of(mission(pending = pending), open, offline = false).pending
        assertEquals(listOf("c1", "c4", "c5"), rows.map { it.id })
        assertEquals(listOf("Créer un élément", "Modifier un élément", "Écrire le document de la mission"),
            rows.map { it.action })
        assertEquals(listOf("Envoyer", "Garage", null), rows.map { it.itemTitle })
        assertEquals("Ça dépasse mes limites", rows[0].reason)
    }

    @Test
    fun aProposalNoLongerOpenOnTheRelayIsNotOffered() {
        // Expired or decided between the two reads: GET /pending no longer lists it.
        val rows = MissionDetail.of(mission(pending = listOf(action("c1"))), open = emptyList(), offline = false).pending
        assertTrue(rows.isEmpty())
    }

    @Test
    fun withoutTheOpenListAProposalKeepsItsOwnTitle() {
        val rows = MissionDetail.of(mission(pending = listOf(action("c1", title = "Envoyer"), action("c2", status = "expired"))),
            open = null, offline = false).pending
        assertEquals(listOf("c1"), rows.map { it.id })
        assertEquals("Envoyer", rows.single().itemTitle)
    }

    @Test
    fun anUnknownToolIsNeverShownRaw() {
        val rows = MissionDetail.of(mission(pending = listOf(action("c1", tool = "tdah_secret"))), open = null,
            offline = false).pending
        assertEquals("Une action de l’agent", rows.single().action)
    }

    @Test
    fun verifiedIsOfferedOnlyOnADoneMissionWithAResult() {
        assertTrue(MissionDetail.of(mission(status = "done", result = "Prête"), emptyList(), false).canVerify)
        assertFalse(MissionDetail.of(mission(status = "done", result = null), emptyList(), false).canVerify)
        assertFalse(MissionDetail.of(mission(status = "running", result = "Prête"), emptyList(), false).canVerify)
        assertTrue(MissionDetail.of(mission(status = "done", result = "Prête", verified = true), emptyList(), false).verified)
    }

    @Test
    fun offlineEverythingStaysReadableButNothingIsWritten() {
        val view = MissionDetail.of(mission(status = "running", reason = "Je rédige", result = null,
            pending = listOf(action("c1"))), open = null, offline = true)
        assertFalse(view.writable)
        assertEquals(OfflineText.GESTURES_OFF, view.offReason)
        // Spec §9: never claim a mission continues.
        assertEquals("État inconnu", view.chip)
        assertEquals("Dernier état connu : en cours · Je rédige", view.reason)
        assertEquals("Rédiger la lettre", view.goal)
        assertEquals(1, view.pending.size)
        val done = MissionDetail.of(mission(status = "done", result = "Prête"), null, offline = true)
        assertFalse(done.canVerify)
        assertTrue("the check stays readable, disabled", done.showVerify)
        assertFalse(MissionDetail.of(mission(status = "running"), null, offline = false).showVerify)
        assertTrue(MissionDetail.of(mission(), emptyList(), offline = false).writable)
        assertNull(MissionDetail.of(mission(), emptyList(), offline = false).offReason)
    }
}
