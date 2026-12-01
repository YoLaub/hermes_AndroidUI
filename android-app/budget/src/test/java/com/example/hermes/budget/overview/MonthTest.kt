package com.example.hermes.budget.overview

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class MonthTest {
    @Test
    fun shiftsAcrossYears() {
        assertEquals(Month(2027, 1), Month(2026, 12).plus(1))
        assertEquals(Month(2025, 12), Month(2026, 1).plus(-1))
        assertEquals(Month(2026, 6), Month(2026, 11).plus(-5))
    }

    @Test
    fun printsAsTheApiExpects() {
        assertEquals("2026-03", Month(2026, 3).toString())
        assertEquals(Month(2026, 3), Month.parse("2026-03"))
    }

    @Test
    fun readsInFrench() {
        assertEquals("Novembre 2026", Month(2026, 11).label())
        assertEquals("Août 2026", Month(2026, 8).label())
    }

    @Test
    fun theCurrentMonthComesFromToday() {
        assertEquals(Month(2026, 12), Month.of(LocalDate.of(2026, 12, 2)))
    }
}
