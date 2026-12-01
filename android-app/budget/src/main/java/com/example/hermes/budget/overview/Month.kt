package com.example.hermes.budget.overview

import java.time.LocalDate

/** A calendar month, written YYYY-MM for the relay and "Novembre 2026" on screen. */
data class Month(val year: Int, val month: Int) {
    fun plus(months: Int): Month {
        val index = year * 12 + (month - 1) + months
        return Month(Math.floorDiv(index, 12), Math.floorMod(index, 12) + 1)
    }

    fun label(): String = "${NAMES[month - 1]} $year"

    override fun toString(): String = "%04d-%02d".format(year, month)

    companion object {
        private val NAMES = listOf("Janvier", "Février", "Mars", "Avril", "Mai", "Juin", "Juillet", "Août",
            "Septembre", "Octobre", "Novembre", "Décembre")

        fun parse(text: String): Month = Month(text.substring(0, 4).toInt(), text.substring(5, 7).toInt())

        fun of(date: LocalDate): Month = Month(date.year, date.monthValue)
    }
}
