package com.example.hermes.budget.upcoming

import com.example.hermes.budget.overview.Forecast
import com.example.hermes.budget.ui.Money

/** The À venir screen's sentences, from the relay's forecast. */
object ForecastText {
    fun alert(forecast: Forecast): String =
        if (!forecast.overdraft) "Aucun découvert prévu"
        else "Découvert prévu le ${date(forecast.lowPoint.date)} : ${Money.format(forecast.lowPoint.balance)}"

    fun endLabel(forecast: Forecast): String = "Solde prévu au ${date(forecast.series.last().date)}"

    fun assumption(forecast: Forecast): String =
        "Dépenses courantes estimées : ${Money.format(forecast.dailyVariableSpend, signed = false)} par jour"

    fun date(iso: String): String = iso.split("-").reversed().joinToString("/")
}
