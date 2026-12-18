package com.example.hermes.tdah.now

import com.example.hermes.tdah.data.Item
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** The postpone choices of the Now screen, each turned into a day. */
enum class Postpone(val label: String) {
    Tonight("Ce soir"), Tomorrow("Demain"), NextWeek("Semaine prochaine");

    fun date(today: LocalDate): String = when (this) {
        Tonight -> today
        Tomorrow -> today.plusDays(1)
        NextWeek -> today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
    }.toString()
}

/** Dates said plainly, in French, as in the mock-ups. */
object NowText {
    private val days = listOf("Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi", "Dimanche")
    private val months = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre",
        "octobre", "novembre", "décembre")
    private val shortMonths = listOf("janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.",
        "nov.", "déc.")

    val SnoozeReasons = listOf("Pas le moment", "Il me manque une info", "Trop long pour l’instant")
    val DropReasons = listOf("Plus utile", "Déjà fait", "Pas pour moi")
    val DelegateReasons = listOf("Pas le temps", "Quelqu’un de mieux placé", "C’est son rôle")

    /** Who takes a delegated item, as typed; nobody when nothing but spaces was typed. */
    fun delegatee(typed: String): String? = typed.trim().ifEmpty { null }

    fun delegated(to: String): String = "Confiée à $to"

    fun today(today: LocalDate): String =
        "${days[today.dayOfWeek.value - 1]} ${today.dayOfMonth} ${months[today.monthValue - 1]}"

    /** The deadline of an item, relative to today. An uncertain date is never turned into a day. */
    fun due(item: Item, today: LocalDate): String {
        if (item.dueUncertain) return "Date incertaine"
        val due = parse(item.dueAt) ?: return "Sans échéance"
        val inDays = ChronoUnit.DAYS.between(today, due)
        return when {
            inDays < 0 -> "En retard"
            inDays == 0L -> "Aujourd’hui"
            inDays == 1L -> "Demain"
            inDays < 7 -> "Avant ${days[due.dayOfWeek.value - 1].lowercase()}"
            else -> "Avant le ${due.dayOfMonth} ${shortMonths[due.monthValue - 1]}"
        }
    }

    /** « 5 min » next to the date, only when the item's duration is set (spec §12.4). */
    fun duration(item: Item): String? = item.durationMin?.let { "$it min" }

    /** A day in a list: "Aujourd’hui", "Demain", else "Jeudi 17", with the month when it is not this month. */
    fun day(iso: String, today: LocalDate): String {
        val date = parse(iso) ?: return iso
        if (date == today) return "Aujourd’hui"
        if (date == today.plusDays(1)) return "Demain"
        return weekday(date, today)
    }

    /** "Jeudi 17", with the month when it is not this month: a day named, never relative. */
    fun weekday(date: LocalDate, today: LocalDate): String {
        val base = "${days[date.dayOfWeek.value - 1]} ${date.dayOfMonth}"
        return if (date.monthValue == today.monthValue && date.year == today.year) base
        else "$base ${shortMonths[date.monthValue - 1]}"
    }

    /** The "group" gesture (spec §4): the agent picks or creates the group, so the app only asks it, naming the item. */
    fun groupRequest(item: Item): String = "Regroupe « ${item.title} » avec ce qui va ensemble."

    /** Without a next action, whether something is still to do (an open item that is not an idea). */
    fun stillToDo(items: List<Item>): Boolean = items.any { it.state == "open" && it.kind != "idea" }

    private fun parse(iso: String?): LocalDate? = iso?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
