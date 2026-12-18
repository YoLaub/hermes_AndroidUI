package com.example.hermes.tdah.remind

import com.example.hermes.tdah.data.Item
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of spec §8.1: which reminders go out at a given moment. */
class ReminderPlannerTest {
    private val today = LocalDate.of(2026, 12, 17)
    private fun at(hour: Int, minute: Int = 0, day: LocalDate = today) = LocalDateTime.of(day, LocalTime.of(hour, minute))

    private fun item(id: String, title: String = "Tâche $id", state: String = "open", dueAt: String? = null,
                     uncertain: Boolean = false, remindAt: String? = null) =
        Item(id = id, kind = "task", title = title, state = state, dueAt = dueAt,
            dueUncertainFlag = if (uncertain) 1 else 0, remindAt = remindAt)

    private fun plan(now: LocalDateTime, items: List<Item> = emptyList(), nextAction: Item? = null,
                     lastOpened: LocalDateTime? = null, settings: ReminderSettings = ReminderSettings(),
                     memory: ReminderMemory = ReminderMemory()) =
        ReminderPlanner.plan(now, items, nextAction, lastOpened, settings, memory)

    // ── Chosen time ──────────────────────────────────────────────────────────

    @Test
    fun aChosenTimeFiresOnceItIsReached() {
        val call = item("i1", "Appeler le garage", remindAt = "2026-12-17T15:00")
        assertTrue(plan(at(14, 59), listOf(call)).isEmpty())
        val sent = plan(at(15, 0), listOf(call)).single()
        assertEquals(Reminder("i1", "Appeler le garage", Trigger.Chosen), sent)
        assertEquals("Tu m’as demandé de te le rappeler.", sent.text)
    }

    @Test
    fun aChosenTimeAlreadySentIsNotSentAgain() {
        val call = item("i1", remindAt = "2026-12-17T15:00")
        val memory = ReminderMemory().withSent(today, Reminder("i1", "x", Trigger.Chosen))
        assertTrue(plan(at(18, 0), listOf(call), memory = memory).isEmpty())
    }

    @Test
    fun aChosenTimeFromAnEarlierDayIsNotSentLate() {
        val call = item("i1", remindAt = "2026-12-16T15:00")
        assertTrue(plan(at(10, 0), listOf(call)).isEmpty())
    }

    @Test
    fun aChosenTimeInTheEveningQuietHoursWaitsForTheirEndNextMorning() {
        val call = item("i1", remindAt = "2026-12-16T22:30")
        assertTrue(plan(at(23, 0, today.minusDays(1)), listOf(call)).isEmpty())
        assertTrue(plan(at(8, 59), listOf(call)).isEmpty())
        assertEquals(Trigger.Chosen, plan(at(9, 0), listOf(call)).single().trigger)
    }

    @Test
    fun aChosenTimeInTheEarlyMorningWaitsForTheEndOfTheQuietHoursThatDay() {
        val call = item("i1", remindAt = "2026-12-17T02:00")
        assertTrue(plan(at(2, 0), listOf(call)).isEmpty())
        assertEquals("i1", plan(at(9, 5), listOf(call)).single().itemId)
    }

    @Test
    fun aChosenTimeOnAnItemNoLongerOpenIsNotSent() {
        val call = item("i1", state = "done", remindAt = "2026-12-17T15:00")
        assertTrue(plan(at(15, 0), listOf(call)).isEmpty())
    }

    @Test
    fun anUnreadableChosenTimeIsIgnored() {
        assertTrue(plan(at(15, 0), listOf(item("i1", remindAt = "demain"))).isEmpty())
    }

    // ── Deadline day ─────────────────────────────────────────────────────────

    @Test
    fun aFirmDeadlineTodayIsRemindedAtTheEndOfTheQuietHours() {
        val due = item("i1", "Payer la cantine", dueAt = "2026-12-17")
        assertTrue(plan(at(8, 59), listOf(due)).isEmpty())
        val sent = plan(at(9, 0), listOf(due)).single()
        assertEquals(Trigger.DeadlineDay, sent.trigger)
        assertEquals("C’est le jour prévu.", sent.text)
        assertEquals("i1", plan(at(16, 0), listOf(due)).single().itemId)
    }

    @Test
    fun aDeadlineWithATimeCountsByItsDay() {
        assertEquals(1, plan(at(10, 0), listOf(item("i1", dueAt = "2026-12-17T18:00"))).size)
    }

    @Test
    fun anUncertainOrOtherDayDeadlineIsNotReminded() {
        val items = listOf(item("i1", dueAt = "2026-12-17", uncertain = true), item("i2", dueAt = "2026-12-18"),
            item("i3", dueAt = "2026-12-16"))
        assertTrue(plan(at(10, 0), items).isEmpty())
    }

    @Test
    fun aDeadlineAlreadyRemindedTodayIsNotRemindedAgain() {
        val memory = ReminderMemory().withSent(today, Reminder("i1", "x", Trigger.DeadlineDay))
        assertTrue(plan(at(15, 0), listOf(item("i1", dueAt = "2026-12-17")), memory = memory).isEmpty())
    }

    // ── Forgotten next action ────────────────────────────────────────────────

    @Test
    fun theNextActionIsRemindedWhenTheAppWasNotOpenedForFourHours() {
        val next = item("i1", "Trier le courrier")
        assertTrue(plan(at(13, 59), nextAction = next, lastOpened = at(10, 0)).isEmpty())
        val sent = plan(at(14, 0), nextAction = next, lastOpened = at(10, 0)).single()
        assertEquals(Reminder("i1", "Trier le courrier", Trigger.NextAction), sent)
        assertEquals("Ta prochaine action, quand tu veux.", sent.text)
    }

    @Test
    fun theNextActionIsRemindedAtMostOnceADayWhateverItsItem() {
        val memory = ReminderMemory().withSent(today, Reminder("i9", "x", Trigger.NextAction))
        assertTrue(plan(at(18, 0), nextAction = item("i1"), lastOpened = at(10, 0), memory = memory).isEmpty())
    }

    @Test
    fun noNextActionReminderWithoutAKnownLastOpening() {
        assertTrue(plan(at(18, 0), nextAction = item("i1"), lastOpened = null).isEmpty())
    }

    @Test
    fun aNextActionDoneMeanwhileIsNotReminded() {
        val next = item("i1")
        val items = listOf(item("i1", state = "done"))
        assertTrue(plan(at(18, 0), items, nextAction = next, lastOpened = at(10, 0)).isEmpty())
        assertTrue(plan(at(18, 0), nextAction = item("i1", state = "postponed"), lastOpened = at(10, 0)).isEmpty())
    }

    // ── Cap, priority, one item per reminder ─────────────────────────────────

    @Test
    fun atMostThreeRemindersADayAndTheHigherTriggerWins() {
        val items = listOf(item("d1", dueAt = "2026-12-17"), item("d2", dueAt = "2026-12-17"),
            item("d3", dueAt = "2026-12-17"), item("c1", remindAt = "2026-12-17T09:30"))
        val sent = plan(at(10, 0), items, nextAction = item("n1"), lastOpened = at(5, 0))
        assertEquals(3, sent.size)
        assertEquals(Reminder("c1", "Tâche c1", Trigger.Chosen), sent.first())
        assertEquals(listOf(Trigger.DeadlineDay, Trigger.DeadlineDay), sent.drop(1).map { it.trigger })
    }

    @Test
    fun theCapCountsWhatWasAlreadySentToday() {
        val memory = ReminderMemory().withSent(today, Reminder("a", "x", Trigger.Chosen))
            .withSent(today, Reminder("b", "x", Trigger.DeadlineDay))
        val items = listOf(item("d1", dueAt = "2026-12-17"), item("d2", dueAt = "2026-12-17"))
        assertEquals(1, plan(at(10, 0), items, memory = memory).size)
        val full = memory.withSent(today, Reminder("c", "x", Trigger.DeadlineDay))
        assertTrue(plan(at(10, 0), listOf(item("c1", remindAt = "2026-12-17T10:00")), memory = full).isEmpty())
    }

    @Test
    fun aChosenTimeLaterTodayKeepsItsPlaceUnderTheCap() {
        val items = listOf(item("d1", dueAt = "2026-12-17"), item("d2", dueAt = "2026-12-17"),
            item("d3", dueAt = "2026-12-17"), item("c1", remindAt = "2026-12-17T15:00"))
        assertEquals(2, plan(at(9, 0), items).size)
        val memory = plan(at(9, 0), items).fold(ReminderMemory()) { m, r -> m.withSent(today, r) }
        assertEquals("c1", plan(at(15, 0), items, memory = memory).single().itemId)
    }

    @Test
    fun anItemDueForTwoTriggersAtOnceGetsOneReminder() {
        val both = item("i1", dueAt = "2026-12-17", remindAt = "2026-12-17T09:00")
        val sent = plan(at(10, 0), listOf(both), nextAction = both, lastOpened = at(5, 0))
        assertEquals(listOf(Reminder("i1", "Tâche i1", Trigger.Chosen)), sent)
    }

    @Test
    fun anItemAlreadyRemindedTodayIsNotRemindedAgainByALowerTrigger() {
        val both = item("i1", dueAt = "2026-12-17", remindAt = "2026-12-17T09:00")
        val first = plan(at(10, 0), listOf(both), nextAction = both, lastOpened = at(5, 0))
        val memory = first.fold(ReminderMemory()) { m, r -> m.withSent(today, r) }
        assertEquals(emptyList<Reminder>(),
            plan(at(10, 15), listOf(both), nextAction = both, lastOpened = at(5, 0), memory = memory))
    }

    @Test
    fun yesterdaysRemindersDoNotCountToday() {
        val yesterday = today.minusDays(1)
        val memory = listOf("a", "b", "c").fold(ReminderMemory()) { m, id ->
            m.withSent(yesterday, Reminder(id, "x", Trigger.DeadlineDay))
        }
        assertEquals(1, plan(at(10, 0), listOf(item("a", dueAt = "2026-12-17")), memory = memory).size)
    }

    // ── Switch, pause, quiet hours ───────────────────────────────────────────

    @Test
    fun nothingWhenTheSwitchIsOff() {
        val settings = ReminderSettings(enabled = false)
        assertTrue(plan(at(10, 0), listOf(item("i1", dueAt = "2026-12-17")), settings = settings).isEmpty())
    }

    @Test
    fun pasAujourdhuiStopsEveryReminderUntilTheNextDay() {
        val paused = ReminderMemory().pause(today)
        val items = listOf(item("i1", dueAt = "2026-12-17"), item("i2", dueAt = "2026-12-18"))
        assertTrue(plan(at(10, 0), items, memory = paused).isEmpty())
        assertTrue(plan(at(23, 59), items, nextAction = item("n"), lastOpened = at(10, 0), memory = paused).isEmpty())
        assertEquals("i2", plan(at(9, 0, today.plusDays(1)), items, memory = paused).single().itemId)
    }

    @Test
    fun nothingInsideTheQuietHours() {
        assertTrue(plan(at(21, 0), nextAction = item("n"), lastOpened = at(10, 0)).isEmpty())
        assertTrue(plan(at(0, 30), nextAction = item("n"), lastOpened = at(10, 0, today.minusDays(1))).isEmpty())
    }

    @Test
    fun quietHoursMayBeSetWithinOneDayOrSwitchedOff() {
        val lunch = ReminderSettings(quiet = QuietHours(LocalTime.of(12, 0), LocalTime.of(14, 0)))
        assertTrue(plan(at(13, 0), nextAction = item("n"), lastOpened = at(6, 0), settings = lunch).isEmpty())
        assertEquals(1, plan(at(22, 0), nextAction = item("n"), lastOpened = at(6, 0), settings = lunch).size)
        val none = ReminderSettings(quiet = QuietHours(LocalTime.of(9, 0), LocalTime.of(9, 0)))
        assertEquals(1, plan(at(3, 0), listOf(item("i1", dueAt = "2026-12-17")), settings = none).size)
    }

    @Test
    fun theDeadlineDayReminderWaitsForTheEndOfQuietHoursSetWithinOneDay() {
        val lunch = ReminderSettings(quiet = QuietHours(LocalTime.of(12, 0), LocalTime.of(14, 0)))
        val due = listOf(item("i1", dueAt = "2026-12-17"))
        assertTrue(plan(at(11, 0), due, settings = lunch).isEmpty())
        assertEquals(1, plan(at(14, 0), due, settings = lunch).size)
    }

    @Test
    fun quietHoursSpanningMidnight() {
        val quiet = QuietHours.Default
        assertTrue(quiet.contains(LocalTime.of(21, 0)))
        assertTrue(quiet.contains(LocalTime.of(23, 59)))
        assertTrue(quiet.contains(LocalTime.of(0, 0)))
        assertTrue(quiet.contains(LocalTime.of(8, 59)))
        assertFalse(quiet.contains(LocalTime.of(9, 0)))
        assertFalse(quiet.contains(LocalTime.of(20, 59)))
        assertEquals(at(9, 0, today.plusDays(1)), quiet.release(at(22, 0)))
        assertEquals(at(9, 0), quiet.release(at(3, 0)))
        assertEquals(at(15, 0), quiet.release(at(15, 0)))
    }

    // ── When to wake for a chosen time ───────────────────────────────────────

    @Test
    fun theNextChosenTimeIsTheEarliestStillToCome() {
        val items = listOf(item("a", remindAt = "2026-12-17T18:00"), item("b", remindAt = "2026-12-17T15:00"),
            item("c", remindAt = "2026-12-17T08:00"), item("d", state = "done", remindAt = "2026-12-17T12:00"),
            item("e", remindAt = "2026-12-17T22:00"))
        assertEquals(at(15, 0), ReminderPlanner.nextChosenTime(at(10, 0), items, ReminderSettings(), ReminderMemory()))
        assertEquals(at(9, 0, today.plusDays(1)),
            ReminderPlanner.nextChosenTime(at(19, 0), items, ReminderSettings(), ReminderMemory()))
    }

    @Test
    fun noWakeWhenSwitchedOffOrNothingIsChosen() {
        val items = listOf(item("a", remindAt = "2026-12-17T18:00"))
        assertNull(ReminderPlanner.nextChosenTime(at(10, 0), items, ReminderSettings(enabled = false), ReminderMemory()))
        assertNull(ReminderPlanner.nextChosenTime(at(10, 0), listOf(item("b")), ReminderSettings(), ReminderMemory()))
    }

    @Test
    fun aPausedDaysChosenTimeIsNotWokenFor() {
        val items = listOf(item("a", remindAt = "2026-12-17T18:00"), item("b", remindAt = "2026-12-18T10:00"))
        assertEquals(at(10, 0, today.plusDays(1)),
            ReminderPlanner.nextChosenTime(at(10, 0), items, ReminderSettings(), ReminderMemory().pause(today)))
    }

    // ── Reading the relay's time ─────────────────────────────────────────────

    @Test
    fun aChosenTimeIsReadTolerantly() {
        assertEquals(at(15, 0), ReminderPlanner.parseLocal("2026-12-17T15:00"))
        assertEquals(at(15, 0), ReminderPlanner.parseLocal("2026-12-17T15:00:00"))
        assertNull(ReminderPlanner.parseLocal(null))
        assertNull(ReminderPlanner.parseLocal(""))
        assertNull(ReminderPlanner.parseLocal("15 h"))
    }
}
