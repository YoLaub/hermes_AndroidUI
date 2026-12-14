package com.example.hermes.tdah.agent

import com.example.hermes.tdah.data.Change
import org.junit.Assert.assertEquals
import org.junit.Test

/** Receipts in French, from the relay's own record of what changed (never from the agent's text). */
class ReceiptsTest {
    private fun change(counts: Map<String, Map<String, Int>>, titles: List<String> = emptyList(),
                       groups: List<String> = emptyList()) =
        Change("g", "agent", "t", false, counts, titles, groups)

    @Test
    fun aCaptureAndTheItemsMadeFromIt() {
        val text = Receipts.describe(change(
            mapOf("capture" to mapOf("insert" to 1), "item" to mapOf("insert" to 2)), listOf("Garage", "Semis")))
        assertEquals("Dépôt enregistré · Créé : Garage, Semis", text)
    }

    @Test
    fun aDropStoredAndTriagedInOneGroupReadsAsOneLine() {
        val sorted = mapOf("capture" to mapOf("insert" to 1, "update" to 1), "item" to mapOf("insert" to 2))
        assertEquals("Dépôt trié · Créé : A, B", Receipts.describe(change(sorted, listOf("A", "B"))))
        assertEquals("Dépôt trié", Receipts.describe(change(mapOf("capture" to mapOf("insert" to 1, "update" to 1)))))
    }

    @Test
    fun anItemChangedTheNextActionAndAGroup() {
        assertEquals("Modifié : Garage", Receipts.describe(change(mapOf("item" to mapOf("update" to 1)), listOf("Garage"))))
        assertEquals("Prochaine action choisie", Receipts.describe(change(mapOf("next_action" to mapOf("insert" to 1)))))
        assertEquals("Groupe créé · Modifié : A, B", Receipts.describe(change(
            mapOf("item_group" to mapOf("insert" to 1), "item" to mapOf("update" to 2)), listOf("A", "B"))))
        assertEquals("Dépôt trié", Receipts.describe(change(mapOf("capture" to mapOf("update" to 1)))))
    }

    @Test
    fun aGroupingNamesTheGroupNewOrExisting() {
        assertEquals("Regroupé dans « Garage » : Pneus", Receipts.describe(change(
            mapOf("item" to mapOf("update" to 1)), listOf("Pneus"), listOf("Garage"))))
        assertEquals("Nouveau groupe « Garage » : Pneus, Vidange", Receipts.describe(change(
            mapOf("item_group" to mapOf("insert" to 1), "item" to mapOf("update" to 2)), listOf("Pneus", "Vidange"),
            listOf("Garage"))))
    }
}
