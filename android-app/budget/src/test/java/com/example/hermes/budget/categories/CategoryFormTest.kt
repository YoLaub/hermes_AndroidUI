package com.example.hermes.budget.categories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryFormTest {
    @Test
    fun aBudgetTypedInEurosBecomesCents() {
        assertEquals(40000L, Euros.parse("400"))
        assertEquals(40050L, Euros.parse("400,50"))
        assertEquals(40050L, Euros.parse("400.5"))
        assertEquals(120000L, Euros.parse("1 200"))
        assertEquals(120000L, Euros.parse("1 200 €"))
    }

    @Test
    fun anEmptyBudgetMeansNoBudgetAndGarbageIsRejected() {
        assertNull(Euros.parse(""))
        assertEquals(Euros.INVALID, Euros.parse("abc"))
        assertEquals(Euros.INVALID, Euros.parse("-5"))
        assertEquals(Euros.INVALID, Euros.parse("1,234"))
    }

    @Test
    fun centsShowBackAsEurosForEditing() {
        assertEquals("400", Euros.edit(40000))
        assertEquals("400,50", Euros.edit(40050))
        assertEquals("", Euros.edit(null))
    }

    @Test
    fun theFormNeedsANameAndAValidBudget() {
        val ok = CategoryForm(name = " Santé ", color = "#2F5FA7", description = "Pharmacie", budget = "50")
        assertEquals(emptySet<CategoryForm.Field>(), ok.errors())
        assertEquals(mapOf("name" to "Santé", "color" to "#2F5FA7", "description" to "Pharmacie", "monthly_budget" to 5000L, "parent_id" to null),
            ok.payload())
        assertEquals(setOf(CategoryForm.Field.Name, CategoryForm.Field.Budget),
            CategoryForm(name = " ", color = "#2F5FA7", description = "", budget = "x").errors())
    }

    @Test
    fun noBudgetIsSentAsNull() {
        assertEquals(null, CategoryForm("Divers", "#98A2AD", "", "").payload()["monthly_budget"])
    }
}
