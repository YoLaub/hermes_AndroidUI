package com.example.hermes.tdah.now

import java.text.Normalizer
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/** One day offered by « Préciser la date »: [label] names it, [sub] says why it is offered. */
data class DayOption(val day: LocalDate, val label: String, val sub: String)

/**
 * Spec §12.4, « Préciser la date » (screen 8): the days offered for an uncertain date. Today, tomorrow, then the days
 * that fit the person's own words (`due_hint`), read from a few French phrasings. Words that name no day give none:
 * a day is never invented. Next week starts on the Monday after today, as « Semaine prochaine » when postponing.
 */
object DueDays {
    const val TODAY = "Aujourd’hui"
    const val TOMORROW = "Demain"
    const val FROM_WORDS = "D’après tes mots"

    private val weekdays = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")

    fun options(hint: String?, today: LocalDate): List<DayOption> {
        val tomorrow = today.plusDays(1)
        val fixed = listOf(DayOption(today, NowText.weekday(today, today), TODAY),
            DayOption(tomorrow, NowText.weekday(tomorrow, today), TOMORROW))
        val words = fromWords(hint, today).filter { it > tomorrow }
            .map { DayOption(it, NowText.weekday(it, today), FROM_WORDS) }
        return fixed + words
    }

    /** The toast once a day is set: « Date précisée : lundi 21 ». */
    fun chosen(day: LocalDate, today: LocalDate): String =
        "Date précisée : ${NowText.day(day.toString(), today).replaceFirstChar(Char::lowercase)}"

    /** « Un autre jour »: the Material date picker gives the day at midnight UTC. */
    fun picked(utcMillis: Long): LocalDate = Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()

    /** A past day is not offered by the picker. */
    fun pickable(utcMillis: Long, today: LocalDate): Boolean = picked(utcMillis) >= today

    /** The days the words name, in order, none before today; empty when they name none. */
    fun fromWords(hint: String?, today: LocalDate): List<LocalDate> {
        val words = plain(hint ?: return emptyList())
        val nextMonday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
        val days = when {
            "debut de semaine prochaine" in words -> listOf(nextMonday, nextMonday.plusDays(1))
            "fin de semaine prochaine" in words -> listOf(nextMonday.plusDays(4), nextMonday.plusDays(5))
            "fin de semaine" in words -> {
                val friday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.FRIDAY))
                    .let { if (today.dayOfWeek > DayOfWeek.FRIDAY) nextMonday.plusDays(4) else it }
                listOf(friday, friday.plusDays(1))
            }
            "semaine prochaine" in words -> listOf(nextMonday)
            else -> weekdays.withIndex()
                .filter { (_, name) -> Regex("\\b$name\\b").containsMatchIn(words) }
                .map { (index, _) -> today.with(TemporalAdjusters.next(DayOfWeek.of(index + 1))) }
        }
        return days.distinct().sorted()
    }

    /** Lower case, accents dropped, so « Début » and « debut » read the same. */
    private fun plain(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
}
