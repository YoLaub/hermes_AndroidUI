package com.example.hermes.budget.overview

import org.junit.Assert.assertEquals
import org.junit.Test

class RingTest {
    private fun spend(name: String?, amount: Long, color: String? = "#0E6B68") =
        CategorySpend(categoryId = name, name = name, color = color, amount = amount)

    @Test
    fun segmentsAreSharesOfTotalSpending() {
        val segments = Ring.segments(listOf(spend("Logement", -75000), spend("Courses", -25000)))
        assertEquals(listOf(0.75f, 0.25f), segments.map { it.fraction })
    }

    @Test
    fun unclassifiedIsKeptWithTheNeutralColor() {
        val segments = Ring.segments(listOf(spend(null, -100, color = null)))
        assertEquals(Ring.UNCLASSIFIED_COLOR, segments.single().color)
    }

    @Test
    fun noSpendingGivesNoSegment() {
        assertEquals(emptyList<Ring.Segment>(), Ring.segments(emptyList()))
        assertEquals(emptyList<Ring.Segment>(), Ring.segments(listOf(spend("X", 0))))
    }
}
