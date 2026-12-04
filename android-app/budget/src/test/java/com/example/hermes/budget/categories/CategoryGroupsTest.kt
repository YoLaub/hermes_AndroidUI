package com.example.hermes.budget.categories

import com.example.hermes.budget.overview.Category
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryGroupsTest {
    private fun cat(id: String, name: String, parent: String? = null, archived: Boolean = false) =
        Category(id, name, "#0E6B68", parentId = parent, archivedFlag = if (archived) 1 else 0)

    private val courses = cat("g", "Courses")
    private val food = cat("f", "Alimentaire", parent = "g")
    private val clothes = cat("v", "Vêtements", parent = "g")
    private val health = cat("s", "Santé")
    private val old = cat("o", "Ancienne", archived = true)
    private val all = listOf(clothes, health, old, food, courses)

    @Test
    fun eachGroupComesBeforeItsCategoriesAndArchivedOnesLast() {
        assertEquals(listOf("Courses", "Alimentaire", "Vêtements", "Santé", "Ancienne"),
            CategoryGroups.ordered(all).map { it.name })
    }

    @Test
    fun aCategoryWhoseGroupIsGoneShowsAtTheTop() {
        assertEquals(listOf("Alimentaire", "Santé"), CategoryGroups.ordered(listOf(health, food)).map { it.name })
    }

    @Test
    fun theGroupChoicesAreActiveTopLevelCategoriesOtherThanItself() {
        assertEquals(listOf("Courses", "Santé"), CategoryGroups.groupChoices(all, editing = null).map { it.name })
        assertEquals(listOf("Courses"), CategoryGroups.groupChoices(all, editing = health).map { it.name })
        assertEquals(listOf("Courses", "Santé"), CategoryGroups.groupChoices(all, editing = food).map { it.name })
    }

    @Test
    fun aGroupCannotBePutInAnotherGroup() {
        assertEquals(emptyList<Category>(), CategoryGroups.groupChoices(all, editing = courses))
    }

    @Test
    fun theFormSendsTheGroupOrNullToTakeItOut() {
        val form = CategoryForm(name = "Alimentaire", color = "#0E6B68", description = "", budget = "", parentId = "g")
        assertEquals("g", form.payload()["parent_id"])
        assertEquals(true, form.copy(parentId = null).payload().containsKey("parent_id"))
        assertEquals(null, form.copy(parentId = null).payload()["parent_id"])
    }
}
