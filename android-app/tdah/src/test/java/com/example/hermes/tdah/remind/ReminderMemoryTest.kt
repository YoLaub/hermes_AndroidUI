package com.example.hermes.tdah.remind

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the phone keeps between checks survives a restart; an unreadable copy is no memory, never a crash. */
class ReminderMemoryTest {
    private val today = LocalDate.of(2026, 12, 17)

    @Test
    fun theMemoryIsKeptAsText() {
        val memory = ReminderMemory().withSent(today, Reminder("i1", "Appeler", Trigger.Chosen))
            .withSent(today, Reminder("i2", "Payer", Trigger.DeadlineDay)).pause(today)
        assertEquals(memory, ReminderMemory.decode(ReminderMemory.encode(memory)))
    }

    @Test
    fun nothingStoredOrUnreadableIsAnEmptyMemory() {
        assertEquals(ReminderMemory(), ReminderMemory.decode(null))
        assertEquals(ReminderMemory(), ReminderMemory.decode("{pas du json"))
    }

    @Test
    fun anUnknownTriggerIsDroppedNotTheWholeMemory() {
        val text = """{"day":"2026-12-17","sent":[{"item":"i1","trigger":"Chosen"},{"item":"i2","trigger":"Later"}],
            "paused_on":null}"""
        assertEquals(ReminderMemory(today, listOf(ReminderMemory.Sent("i1", Trigger.Chosen))), ReminderMemory.decode(text))
    }

    @Test
    fun turningTheSwitchBackOnLiftsTodaysPause() {
        val paused = ReminderMemory().withSent(today, Reminder("i1", "Appeler", Trigger.Chosen)).pause(today)
        val lifted = paused.afterSwitch(wasOn = false, isOn = true)
        assertEquals(false, lifted.pausedOn(today))
        assertEquals(paused.sentOn(today), lifted.sentOn(today))
    }

    @Test
    fun onlyTurningTheSwitchBackOnLiftsThePause() {
        val paused = ReminderMemory().pause(today)
        assertEquals(paused, paused.afterSwitch(wasOn = true, isOn = true))
        assertEquals(paused, paused.afterSwitch(wasOn = true, isOn = false))
        assertEquals(paused, paused.afterSwitch(wasOn = false, isOn = false))
    }
}
