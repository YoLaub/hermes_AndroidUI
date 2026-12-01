package com.example.hermes.budget.agent

import com.example.hermes.budget.overview.ChangeGroup
import com.example.hermes.budget.overview.Impact
import org.junit.Assert.assertEquals
import org.junit.Test

class ReceiptsTest {
    private fun group(counts: Map<String, Map<String, Int>>, amount: Long = 0) =
        ChangeGroup("g", "hermes", "2026-12-02T10:00:00+00:00", undone = false, counts = counts, amount = amount)

    @Test
    fun describesWhatChangedInFrenchWithAmount() {
        assertEquals("2 opérations ajoutées · −3,00 €",
            Receipts.describe(group(mapOf("transactions" to mapOf("insert" to 2)), amount = -300)))
    }

    @Test
    fun singularAndSeveralKinds() {
        assertEquals("1 catégorie créée, 3 opérations modifiées",
            Receipts.describe(group(mapOf("category" to mapOf("insert" to 1), "transactions" to mapOf("update" to 3)))))
    }

    @Test
    fun deletionsAndOtherEntities() {
        assertEquals("1 catégorie supprimée, 1 règle supprimée",
            Receipts.describe(group(mapOf("category" to mapOf("delete" to 1), "category_rule" to mapOf("delete" to 1)))))
        assertEquals("1 compte créé", Receipts.describe(group(mapOf("account" to mapOf("insert" to 1)))))
    }

    @Test
    fun impactOfAValidation() {
        assertEquals("11 opérations · du 01/11/2026 au 11/11/2026 · −66,00 €",
            Receipts.impact(Impact(rows = 11, from = "2026-11-01", to = "2026-11-11", amount = -6600)))
        assertEquals("0 opération", Receipts.impact(Impact(rows = 0, from = null, to = null, amount = 0)))
        assertEquals("1 opération · le 01/11/2026 · −1,00 €",
            Receipts.impact(Impact(rows = 1, from = "2026-11-01", to = "2026-11-01", amount = -100)))
    }
}
