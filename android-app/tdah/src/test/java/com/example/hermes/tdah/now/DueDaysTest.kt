package com.example.hermes.tdah.now

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Spec §12.4, « Préciser la date »: the days that fit the person's own words, relative to today, and nothing when the
 * words say no day (never invented).
 */
class DueDaysTest {
    private val thursday = LocalDate.of(2026, 12, 17)
    private val saturday = LocalDate.of(2026, 12, 19)
    private val sunday = LocalDate.of(2026, 12, 13)

    private fun days(hint: String?, today: LocalDate = thursday) = DueDays.fromWords(hint, today).map(LocalDate::toString)

    @Test
    fun earlyNextWeekIsItsMondayAndTuesday() {
        assertEquals(listOf("2026-12-21", "2026-12-22"), days("Début de semaine prochaine ?"))
        assertEquals("accents and case do not matter", listOf("2026-12-21", "2026-12-22"), days("debut de SEMAINE prochaine"))
    }

    @Test
    fun nextWeekIsItsMonday() {
        assertEquals(listOf("2026-12-21"), days("la semaine prochaine"))
        assertEquals("on a Sunday, next week starts tomorrow", listOf("2026-12-14"), days("semaine prochaine", sunday))
    }

    @Test
    fun theEndOfTheWeekIsThisFridayAndSaturday() {
        assertEquals(listOf("2026-12-18", "2026-12-19"), days("en fin de semaine"))
    }

    @Test
    fun theEndOfTheWeekOncePastIsNextWeeks() {
        val sundayAfter = LocalDate.of(2026, 12, 20)
        assertEquals(listOf("2026-12-25", "2026-12-26"), days("fin de semaine", sundayAfter))
        assertEquals("Saturday: Friday is past", listOf("2026-12-25", "2026-12-26"), days("fin de semaine", saturday))
    }

    @Test
    fun theEndOfNextWeekIsNotThisWeek() {
        assertEquals(listOf("2026-12-25", "2026-12-26"), days("fin de semaine prochaine"))
    }

    @Test
    fun aWeekdayIsItsNextDate() {
        assertEquals(listOf("2026-12-21"), days("lundi ?"))
        assertEquals("the same weekday as today is next week's", listOf("2026-12-24"), days("jeudi"))
        assertEquals(listOf("2026-12-18", "2026-12-21"), days("vendredi ou lundi"))
    }

    @Test
    fun wordsWithoutADayGiveNone() {
        assertEquals(emptyList<String>(), days("bientôt"))
        assertEquals(emptyList<String>(), days("un de ces jours"))
        assertEquals(emptyList<String>(), days(""))
        assertEquals(emptyList<String>(), days(null))
        assertEquals("a weekday inside another word is no weekday", emptyList<String>(), days("lundis gras"))
    }

    @Test
    fun theSheetOffersTodayTomorrowThenTheDaysOfTheWords() {
        val options = DueDays.options("début de semaine prochaine", thursday)
        assertEquals(listOf("2026-12-17", "2026-12-18", "2026-12-21", "2026-12-22"), options.map { it.day.toString() })
        assertEquals(listOf("Jeudi 17", "Vendredi 18", "Lundi 21", "Mardi 22"), options.map { it.label })
        assertEquals(listOf("Aujourd’hui", "Demain", "D’après tes mots", "D’après tes mots"), options.map { it.sub })
    }

    @Test
    fun aDayOfTheWordsAlreadyOfferedIsNotRepeated() {
        val options = DueDays.options("vendredi", thursday)
        assertEquals(listOf("2026-12-17", "2026-12-18"), options.map { it.day.toString() })
        assertEquals("Demain", options[1].sub)
    }

    @Test
    fun aDayInAnotherMonthNamesTheMonth() {
        val options = DueDays.options("semaine prochaine", LocalDate.of(2026, 12, 30))
        assertEquals("Lundi 4 janv.", options.last().label)
    }

    @Test
    fun theToastSaysTheDayChosen() {
        assertEquals("Date précisée : lundi 21", DueDays.chosen(LocalDate.of(2026, 12, 21), thursday))
        assertEquals("Date précisée : aujourd’hui", DueDays.chosen(thursday, thursday))
    }

    @Test
    fun theDatePickersDayIsReadInUtcAndNeverBeforeToday() {
        val monday = java.time.Instant.parse("2026-12-21T00:00:00Z").toEpochMilli()
        assertEquals(LocalDate.of(2026, 12, 21), DueDays.picked(monday))
        assertEquals(true, DueDays.pickable(monday, thursday))
        assertEquals(true, DueDays.pickable(java.time.Instant.parse("2026-12-17T00:00:00Z").toEpochMilli(), thursday))
        assertEquals(false, DueDays.pickable(java.time.Instant.parse("2026-12-16T00:00:00Z").toEpochMilli(), thursday))
    }
}
