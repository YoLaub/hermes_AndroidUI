package com.example.hermes.nav

import com.example.hermes.features.chat.GoalBadge
import com.example.hermes.features.chat.GoalPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusStripTest {
    private fun goal(phase: GoalPhase, used: Int = 3, max: Int = 20) = GoalBadge("list", phase, used, max, null)

    @Test
    fun `nothing active shows no strip`() {
        assertTrue(statusStripItems(yolo = false, goal = null, controlStartedAt = null).isEmpty())
    }

    @Test
    fun `active states line up as yolo, goal, then phone control`() {
        val items = statusStripItems(yolo = true, goal = goal(GoalPhase.Active), controlStartedAt = 1_000L)
        assertEquals(
            listOf(StripItem.Yolo, StripItem.Goal(goal(GoalPhase.Active)), StripItem.Control(1_000L)),
            items
        )
    }

    @Test
    fun `phone control alone still shows, so its stop button is always one tap away`() {
        assertEquals(listOf(StripItem.Control(5L)), statusStripItems(yolo = false, goal = null, controlStartedAt = 5L))
    }

    @Test
    fun `the goal chip reads its phase in a few characters`() {
        assertEquals("3/20", goalChipLabel(goal(GoalPhase.Active)))
        assertEquals("3/20 …", goalChipLabel(goal(GoalPhase.Evaluating)))
        assertEquals("⏸ 3/20", goalChipLabel(goal(GoalPhase.Paused)))
        assertEquals("✓", goalChipLabel(goal(GoalPhase.Done)))
        assertEquals("Objectif", goalChipLabel(goal(GoalPhase.Active, 0, 0)))
    }
}
