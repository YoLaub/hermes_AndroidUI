package com.example.hermes.tdah.agent

import com.example.hermes.tdah.data.Change
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Receipts in French, from the relay's own record of what changed (never from the agent's text). Two lines, as in the
 * Agent mock-up (gap A8 of issue #65): the outcome in bold, then the items it touched.
 */
class ReceiptsTest {
    private fun change(counts: Map<String, Map<String, Int>>, titles: List<String> = emptyList(),
                       groups: List<String> = emptyList()) =
        Change("g", "agent", "t", false, counts, titles, groups)

    @Test
    fun aCaptureAndTheItemsMadeFromIt() {
        val text = Receipts.describe(change(
            mapOf("capture" to mapOf("insert" to 1), "item" to mapOf("insert" to 2)), listOf("Garage", "Semis")))
        assertEquals(Receipts.Text("Dépôt enregistré · 2 éléments créés", "Garage, Semis"), text)
    }

    @Test
    fun aDropStoredAndTriagedInOneGroupReadsAsOneReceipt() {
        val sorted = mapOf("capture" to mapOf("insert" to 1, "update" to 1), "item" to mapOf("insert" to 1))
        assertEquals(Receipts.Text("Dépôt trié · Élément créé", "Appeler le garage"),
            Receipts.describe(change(sorted, listOf("Appeler le garage"))))
        assertEquals(Receipts.Text("Dépôt trié", null),
            Receipts.describe(change(mapOf("capture" to mapOf("insert" to 1, "update" to 1)))))
    }

    @Test
    fun anItemChangedTheNextActionAndAGroup() {
        assertEquals(Receipts.Text("Élément modifié", "Garage"),
            Receipts.describe(change(mapOf("item" to mapOf("update" to 1)), listOf("Garage"))))
        assertEquals(Receipts.Text("Prochaine action choisie", null),
            Receipts.describe(change(mapOf("next_action" to mapOf("insert" to 1)))))
        assertEquals(Receipts.Text("Groupe créé · 2 éléments modifiés", "A, B"), Receipts.describe(change(
            mapOf("item_group" to mapOf("insert" to 1), "item" to mapOf("update" to 2)), listOf("A", "B"))))
        assertEquals(Receipts.Text("Dépôt trié", null), Receipts.describe(change(mapOf("capture" to mapOf("update" to 1)))))
    }

    @Test
    fun aGroupingNamesTheGroupNewOrExisting() {
        assertEquals(Receipts.Text("Regroupé dans « Garage »", "Pneus"), Receipts.describe(change(
            mapOf("item" to mapOf("update" to 1)), listOf("Pneus"), listOf("Garage"))))
        assertEquals(Receipts.Text("Nouveau groupe « Garage »", "Pneus, Vidange"), Receipts.describe(change(
            mapOf("item_group" to mapOf("insert" to 1), "item" to mapOf("update" to 2)), listOf("Pneus", "Vidange"),
            listOf("Garage"))))
    }

    @Test
    fun aChangeWithNothingKnownStillSaysItWasSaved() {
        assertEquals(Receipts.Text("Modification enregistrée", null), Receipts.describe(change(emptyMap())))
    }
}
