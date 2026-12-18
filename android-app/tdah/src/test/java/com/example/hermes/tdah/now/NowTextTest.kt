package com.example.hermes.tdah.now

import com.example.hermes.tdah.data.Item
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** The words of the Now screen: dates said plainly, and the postpone choices turned into a day. */
class NowTextTest {
    private val sunday = LocalDate.of(2026, 12, 13)

    private fun item(dueAt: String? = null, uncertain: Boolean = false, hint: String? = null) =
        Item(id = "i", kind = "task", title = "t", dueAt = dueAt, dueUncertainFlag = if (uncertain) 1 else 0, dueHint = hint)

    @Test
    fun theDateOfTheDay() {
        assertEquals("Dimanche 13 décembre", NowText.today(sunday))
    }

    @Test
    fun aDeadlineIsSaidPlainly() {
        assertEquals("Sans échéance", NowText.due(item(), sunday))
        assertEquals("Date incertaine", NowText.due(item(uncertain = true, hint = "lundi ?"), sunday))
        assertEquals("En retard", NowText.due(item("2026-12-11"), sunday))
        assertEquals("Aujourd’hui", NowText.due(item("2026-12-13"), sunday))
        assertEquals("Demain", NowText.due(item("2026-12-14T18:00"), sunday))
        assertEquals("Avant jeudi", NowText.due(item("2026-12-17"), sunday))
        assertEquals("Avant le 31 déc.", NowText.due(item("2026-12-31"), sunday))
    }

    @Test
    fun aDayInTheOverview() {
        assertEquals("Jeudi 17", NowText.day("2026-12-17", sunday))
        assertEquals("Jeudi 7 janv.", NowText.day("2027-01-07", sunday))
    }

    @Test
    fun delegatingNeedsSomeoneNamed() {
        assertEquals(null, NowText.delegatee("   "))
        assertEquals("Léa", NowText.delegatee("  Léa "))
        // Mock-up « Maintenant »: « Confiée à l’agent… »; same verb as the Overview row (#65 W4).
        assertEquals("Confiée à Léa", NowText.delegated("Léa"))
    }

    @Test
    fun postponeChoicesBecomeADay() {
        assertEquals("2026-12-13", Postpone.Tonight.date(sunday))
        assertEquals("2026-12-14", Postpone.Tomorrow.date(sunday))
        assertEquals("2026-12-14", Postpone.NextWeek.date(sunday)) // next Monday
        assertEquals("2026-12-21", Postpone.NextWeek.date(LocalDate.of(2026, 12, 14)))
    }

    @Test
    fun aDayInAListSaysTodayAndTomorrowPlainly() {
        assertEquals("Aujourd’hui", NowText.day("2026-12-13", sunday))
        assertEquals("Demain", NowText.day("2026-12-14", sunday))
        assertEquals("Mardi 15", NowText.day("2026-12-15", sunday))
    }

    @Test
    fun withoutANextActionNowSaysWhetherThingsAreStillToDo() {
        fun open(kind: String, state: String = "open") = Item(id = kind, kind = kind, title = kind, state = state)
        assertEquals(false, NowText.stillToDo(emptyList()))
        assertEquals(false, NowText.stillToDo(listOf(open("idea"), open("task", "done"))))
        assertEquals(true, NowText.stillToDo(listOf(open("idea"), open("task"))))
    }

    @Test
    fun theGroupGestureAsksTheAgentNamingTheItem() {
        assertEquals("Regroupe « Changer les pneus » avec ce qui va ensemble.",
            NowText.groupRequest(item().copy(title = "Changer les pneus")))
    }

    @Test
    fun aDurationIsShownOnlyWhenSet() {
        assertEquals("5 min", NowText.duration(Item(id = "i", kind = "task", title = "t", durationMin = 5)))
        assertEquals(null, NowText.duration(Item(id = "i", kind = "task", title = "t")))
    }
}
