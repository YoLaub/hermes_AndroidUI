package com.example.hermes.budget.review

import com.example.hermes.budget.overview.ForecastPoint
import com.example.hermes.budget.overview.Review
import com.example.hermes.budget.overview.ReviewFigures
import com.example.hermes.budget.overview.ReviewForecast
import com.example.hermes.budget.overview.ReviewItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReviewTextTest {
    private fun review(figures: ReviewFigures = ReviewFigures(), status: String = "complete") = Review(
        id = "r", periodStart = "2026-11-26", periodEnd = "2026-12-10", status = status, headline = "Calme.",
        createdAt = "2026-12-10T08:00:00+00:00", figures = figures,
    )

    @Test
    fun theTitleGivesThePeriod() {
        assertEquals("Bilan du 26/11 au 10/12/2026", ReviewText.title(review()))
    }

    @Test
    fun theStatusSaysWhetherAStatementIsMissing() {
        assertEquals("Complet", ReviewText.status(review()))
        assertEquals("Provisoire", ReviewText.status(review(status = "provisional")))
    }

    @Test
    fun theNetIsComparedToThePreviousReviewOnlyWhenThereIsOne() {
        assertNull(ReviewText.comparison(ReviewFigures(net = 15741, previousNet = null)))
        assertEquals("−40,00 € par rapport au bilan précédent", ReviewText.comparison(ReviewFigures(net = 15741, previousNet = 19741)))
        assertEquals("Comme au bilan précédent", ReviewText.comparison(ReviewFigures(net = 100, previousNet = 100)))
    }

    @Test
    fun theForecastLineWarnsOfAnOverdraft() {
        val risky = ReviewFigures(forecast = ReviewForecast(15, ForecastPoint("2026-12-18", -2000), overdraft = true))
        val calm = ReviewFigures(forecast = ReviewForecast(15, ForecastPoint("2026-12-18", 50000), overdraft = false))
        assertEquals("Découvert possible le 18/12 : −20,00 €", ReviewText.forecast(risky))
        assertEquals("Pas de découvert prévu sur 15 jours (point bas 500,00 € le 18/12)", ReviewText.forecast(calm))
        assertNull(ReviewText.forecast(ReviewFigures()))
    }

    @Test
    fun anItemShowsItsDateBeforeItsText() {
        assertEquals("15/12 · Taxe foncière", ReviewText.item(ReviewItem("Taxe foncière", -42000, "2026-12-15")))
        assertEquals("Envoyer le relevé", ReviewText.item(ReviewItem("Envoyer le relevé")))
    }
}
