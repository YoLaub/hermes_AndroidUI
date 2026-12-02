package com.example.hermes.budget.upcoming

import com.example.hermes.budget.overview.Forecast
import com.example.hermes.budget.overview.ForecastPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class ForecastTextTest {
    private fun forecast(low: Long, lowDate: String = "2026-12-01") = Forecast(
        scope = "checking", today = "2026-11-20", days = 30,
        series = listOf(ForecastPoint("2026-11-20", 100000), ForecastPoint("2026-12-20", 90000)),
        endBalance = 90000, lowPoint = ForecastPoint(lowDate, low), overdraft = low < 0, dailyVariableSpend = 2400,
    )

    @Test
    fun noOverdraft() {
        assertEquals("Aucun découvert prévu", ForecastText.alert(forecast(low = 1000)))
    }

    @Test
    fun anOverdraftGivesItsFirstDayAndDepth() {
        assertEquals("Découvert prévu le 01/12/2026 : −500,00 €", ForecastText.alert(forecast(low = -50000)))
    }

    @Test
    fun theEndDateReadsInFrench() {
        assertEquals("Solde prévu au 20/12/2026", ForecastText.endLabel(forecast(low = 1000)))
    }

    @Test
    fun theVariableSpendingAssumptionIsShown() {
        assertEquals("Dépenses courantes estimées : 24,00 € par jour", ForecastText.assumption(forecast(low = 1000)))
    }
}
