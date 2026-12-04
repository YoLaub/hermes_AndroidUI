package com.example.hermes.budget.categories

/** Euro amounts typed by the user ("400", "400,50", "1 200 €") to integer cents, and back for editing. */
object Euros {
    const val INVALID = -1L
    private val pattern = Regex("""^(\d+)(?:[.,](\d{1,2}))?$""")

    /** Cents, null for an empty field (no budget), or [INVALID]. Negative amounts are invalid. */
    fun parse(text: String): Long? {
        val compact = text.replace("€", "").filterNot { it.isWhitespace() || it == ' ' || it == ' ' }
        if (compact.isEmpty()) return null
        val match = pattern.matchEntire(compact) ?: return INVALID
        val euros = match.groupValues[1].toLongOrNull() ?: return INVALID
        val cents = match.groupValues[2].padEnd(2, '0').ifEmpty { "00" }.toLong()
        return euros * 100 + cents
    }

    fun edit(cents: Long?): String {
        if (cents == null) return ""
        val rest = cents % 100
        return if (rest == 0L) "${cents / 100}" else "${cents / 100},${rest.toString().padStart(2, '0')}"
    }
}

/** The category being edited or created in the Categories screen (spec §7.6). */
data class CategoryForm(
    val name: String,
    val color: String,
    val description: String,
    val budget: String,
    val parentId: String? = null,
) {
    enum class Field { Name, Budget }

    fun errors(): Set<Field> = buildSet {
        if (name.isBlank()) add(Field.Name)
        if (Euros.parse(budget) == Euros.INVALID) add(Field.Budget)
    }

    /** The JSON fields of POST /categories and PATCH /categories/:id. */
    fun payload(): Map<String, Any?> = mapOf(
        "name" to name.trim(), "color" to color, "description" to description.trim(),
        "monthly_budget" to Euros.parse(budget), "parent_id" to parentId,
    )
}
