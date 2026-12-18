package com.example.hermes.tdah.project

import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.project.MapEdit.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Spec §12.5: what tapping a box of the map offers, the label rules, and the plain sentences of a refusal. */
class MapEditTest {
    private val branch = MapTarget.Branch("unknowns", "Inconnues")
    private val node = MapTarget.Node("n1", "Photos ?", "unknowns", parentId = null, children = 2)
    private val subNode = MapTarget.Node("n2", "Lesquelles ?", "unknowns", parentId = "n1")

    private fun offers(target: MapTarget, count: Int = 3, offline: Boolean = false, busy: Boolean = false) =
        MapEdit.offers(target, count, max = 30, offline = offline, busy = busy)

    @Test
    fun aNodeOffersToAddBelowRenameAndRemove() {
        assertEquals(listOf(Action.ADD, Action.RENAME, Action.REMOVE), offers(node).map { it.action })
        assertEquals(listOf("Ajouter dessous", "Renommer", "Retirer"), offers(node).map { it.action.label })
        assertEquals(listOf(true, true, true), offers(node).map { it.enabled })
    }

    @Test
    fun aSubNodeHasNoAddBelowSinceItIsTheLastLevel() {
        assertEquals(listOf(Action.RENAME, Action.REMOVE), offers(subNode).map { it.action })
    }

    @Test
    fun aBranchOffersToAddBelowAndToSeeItsFieldOnly() {
        assertEquals(listOf(Action.ADD, Action.SEE_FIELD), offers(branch).map { it.action })
        assertEquals("Voir la rubrique", offers(branch)[1].action.label)
    }

    @Test
    fun theIdeaItselfOffersNothing() {
        assertEquals(emptyList<MapEdit.Offer>(), offers(MapTarget.Idea))
    }

    @Test
    fun aFullMapTurnsAddBelowOffWithItsSentence() {
        val add = offers(branch, count = 30).first()
        assertEquals(Action.ADD, add.action)
        assertEquals(false, add.enabled)
        assertEquals("La carte est pleine : retire un nœud d’abord.", add.why)
        assertEquals(true, offers(node, count = 30).single { it.action == Action.RENAME }.enabled)
    }

    @Test
    fun offlineEveryEditIsOffWithItsReasonButTheFieldCanStillBeSeen() {
        val shown = offers(branch, offline = true)
        assertEquals(false, shown[0].enabled)
        assertEquals(OfflineText.GESTURES_OFF, shown[0].why)
        assertEquals(true, shown[1].enabled)
        offers(node, offline = true).forEach {
            assertEquals(false, it.enabled)
            assertEquals(OfflineText.GESTURES_OFF, it.why)
        }
    }

    @Test
    fun whileAWriteIsUnderWayEditsWait() {
        assertEquals(listOf(false, false, false), offers(node, busy = true).map { it.enabled })
    }

    @Test
    fun aLabelIsTrimmedAndBetweenOneAndOneHundredTwentyCharacters() {
        assertEquals("Quel budget ?", MapEdit.label("  Quel budget ?  "))
        assertNull(MapEdit.label("   "))
        assertNull(MapEdit.label(""))
        assertEquals("x".repeat(120), MapEdit.label(" " + "x".repeat(120) + " "))
        assertNull(MapEdit.label("x".repeat(121)))
    }

    @Test
    fun theCountIsSaidPlainly() {
        assertEquals("0 nœud sur 30", MapEdit.count(0, 30))
        assertEquals("1 nœud sur 30", MapEdit.count(1, 30))
        assertEquals("12 nœuds sur 30", MapEdit.count(12, 30))
    }

    @Test
    fun eachWriteSaysWhatItDidAndIsUndoableWithItsGroup() {
        assertEquals(Toast("Ajouté : « Quel budget ? »", "g1"), MapEdit.added("Quel budget ?", "g1"))
        assertEquals(Toast("Renommé : « Des photos ? »", "g2"), MapEdit.renamed("Des photos ?", "g2"))
        assertEquals(Toast("Retiré : « Lesquelles ? »", "g3"), MapEdit.removed(subNode, "g3"))
        assertEquals(Toast("Retiré : « Photos ? » et ses 2 sous-nœuds", "g4"), MapEdit.removed(node, "g4"))
        assertEquals(Toast("Retiré : « Un » et son sous-nœud", "g5"),
            MapEdit.removed(node.copy(label = "Un", children = 1), "g5"))
    }

    @Test
    fun aFullOrTooDeepRefusalIsSaidInItsOwnSentence() {
        assertEquals(Toast("La carte est pleine : retire un nœud d’abord."),
            MapEdit.refusal(TdahApi.Refused("INVALID_ARGUMENTS", "30 at most", "map_full"), "Pas ajouté"))
        assertEquals(Toast("Pas plus de deux niveaux sous une rubrique."),
            MapEdit.refusal(TdahApi.Refused("INVALID_ARGUMENTS", "too deep", "too_deep"), "Pas ajouté"))
    }

    @Test
    fun anyOtherRefusalFollowsTheUsualRules() {
        assertEquals(Toast("Pas retiré : introuvable, déjà traité ou expiré. Le relais dit : « no node »"),
            MapEdit.refusal(TdahApi.Refused("TDAH_NOT_FOUND", "no node"), "Pas retiré"))
        assertEquals(Toast("Pas renommé : le relais ne répond pas."), MapEdit.refusal(java.io.IOException(), "Pas renommé"))
    }
}
