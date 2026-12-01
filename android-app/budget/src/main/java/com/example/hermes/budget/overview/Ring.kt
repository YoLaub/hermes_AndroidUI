package com.example.hermes.budget.overview

/** The category ring of the overview: each category's share of the month's spending. */
object Ring {
    /** Unclassified spending uses the last, neutral design color. */
    const val UNCLASSIFIED_COLOR = "#98A2AD"

    data class Segment(val fraction: Float, val color: String)

    fun segments(spending: List<CategorySpend>): List<Segment> {
        val total = spending.sumOf { -it.amount }.toFloat()
        if (total <= 0f) return emptyList()
        return spending.filter { it.amount < 0 }
            .map { Segment(-it.amount / total, it.color ?: UNCLASSIFIED_COLOR) }
    }
}
