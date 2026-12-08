package com.example.hermes.budget.review

import com.example.hermes.budget.overview.Review
import com.example.hermes.budget.overview.ReviewFigures
import com.example.hermes.budget.overview.ReviewItem
import com.example.hermes.budget.ui.Money
import com.example.hermes.budget.upcoming.ForecastText

/** The Bilan screen's sentences, from a review Mario published and the figures the relay computed. */
object ReviewText {
    fun title(review: Review): String = "Bilan du ${short(review.periodStart)} au ${ForecastText.date(review.periodEnd)}"

    fun status(review: Review): String = if (review.provisional) "Provisoire" else "Complet"

    /** The period's net against the previous review's, or null for the first review. */
    fun comparison(figures: ReviewFigures): String? {
        val previous = figures.previousNet ?: return null
        val delta = figures.net - previous
        return if (delta == 0L) "Comme au bilan précédent" else "${Money.format(delta)} par rapport au bilan précédent"
    }

    fun forecast(figures: ReviewFigures): String? {
        val forecast = figures.forecast ?: return null
        val low = forecast.lowPoint
        return if (forecast.overdraft) "Découvert possible le ${short(low.date)} : ${Money.format(low.balance)}"
        else "Pas de découvert prévu sur ${forecast.days} jours " +
            "(point bas ${Money.format(low.balance, signed = false)} le ${short(low.date)})"
    }

    fun item(item: ReviewItem): String = item.date?.let { "${short(it)} · ${item.text}" } ?: item.text

    /** DD/MM from YYYY-MM-DD. */
    fun short(iso: String): String = ForecastText.date(iso).substringBeforeLast("/")
}
