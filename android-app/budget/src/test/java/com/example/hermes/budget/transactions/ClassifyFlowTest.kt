package com.example.hermes.budget.transactions

import com.example.hermes.budget.TransactionsState
import com.example.hermes.budget.TransactionsState.Step
import com.example.hermes.budget.overview.Category
import com.example.hermes.budget.overview.Month
import com.example.hermes.budget.overview.Scope
import com.example.hermes.budget.overview.Txn
import com.example.hermes.budget.overview.TxnFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Non classé -> opération -> choix de catégorie (ou création) -> retour à la liste. */
class ClassifyFlowTest {
    private val pharmacie = Txn("t1", "2026-11-09", -200, "Pharmacie", status = "to_review")
    private val pain = Txn("t2", "2026-11-10", -150, "Pain")
    private val list = TransactionsState(TxnFilter.Unclassified, "Non classé", Month(2026, 11), Scope.All,
        loading = false, items = listOf(pharmacie, pain))

    @Test
    fun aMovedTransactionLeavesItsOldCategoryButStaysInTheWholeMonth() {
        val inSante = list.copy(filter = TxnFilter.Category("c1")).classified("t1", "c2")
        assertEquals(listOf("t2"), inSante.items.map { it.id })
        val sameCategory = list.copy(filter = TxnFilter.Category("c2")).classified("t1", "c2")
        assertEquals(listOf("t1", "t2"), sameCategory.items.map { it.id })
        val month = list.copy(filter = TxnFilter.All).classified("t1", "c2")
        assertEquals("c2", month.items.first { it.id == "t1" }.categoryId)
        assertEquals("ok", month.items.first { it.id == "t1" }.status)
    }

    @Test
    fun backGoesFromCreationToTheChoiceThenToTheList() {
        val creating = list.choosing(pharmacie).creating()
        assertEquals(Step.Create(pharmacie), creating.step)
        assertEquals(Step.Choose(pharmacie), creating.back()!!.step)
        assertEquals(Step.List, creating.back()!!.back()!!.step)
        assertNull(list.back())
    }

    @Test
    fun aClassifiedTransactionLeavesTheUnclassifiedList() {
        val done = list.choosing(pharmacie).copy(busy = true).classified("t1", "c2")
        assertEquals(Step.List, done.step)
        assertEquals(listOf("t2"), done.items.map { it.id })
        assertEquals(false, done.busy)
    }

    @Test
    fun theChoiceOffersActiveCategoriesByName() {
        val offered = TransactionsState.choices(listOf(Category("c1", "Santé", "#2F5FA7"),
            Category("c2", "Ancienne", "#5F6B78", archivedFlag = 1), Category("c3", "Courses", "#0E6B68")))
        assertEquals(listOf("Courses", "Santé"), offered.map { it.name })
    }

    @Test
    fun aTransferBetweenOwnAccountsLeavesCategoryListsButStaysInTheMonth() {
        val choosing = list.choosing(pharmacie)
        assertEquals(listOf("t2"), choosing.transferred("t1").items.map { it.id })
        assertEquals(Step.List, choosing.transferred("t1").step)
        val month = list.copy(filter = TxnFilter.All).transferred("t1").items.first { it.id == "t1" }
        assertEquals(Triple("internal_transfer", "ok", null as String?), Triple(month.kind, month.status, month.categoryId))
    }
}
