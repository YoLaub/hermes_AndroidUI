package com.example.hermes.budget.categories

import com.example.hermes.budget.overview.Category

/** Category groups, one level deep (spec §4): a group is a top-level category that others point to. */
object CategoryGroups {
    /** Each group then its categories, by name; a category whose group is gone shows at the top; archived last. */
    fun ordered(categories: List<Category>): List<Category> {
        val ids = categories.map { it.id }.toSet()
        fun top(c: Category) = c.parentId == null || c.parentId !in ids
        val byName = compareBy<Category> { it.name.lowercase() }
        val children = categories.filterNot(::top).groupBy { it.parentId }
        return categories.filter(::top).sortedWith(compareBy<Category> { it.archived }.then(byName))
            .flatMap { group -> listOf(group) + children[group.id].orEmpty().sortedWith(byName) }
    }

    /** Where [editing] (null for a new category) can go: an active top-level category other than itself, none if it
     *  is a group already. */
    fun groupChoices(categories: List<Category>, editing: Category?): List<Category> {
        if (editing != null && categories.any { it.parentId == editing.id }) return emptyList()
        return categories.filter { it.parentId == null && !it.archived && it.id != editing?.id }
            .sortedBy { it.name.lowercase() }
    }
}
