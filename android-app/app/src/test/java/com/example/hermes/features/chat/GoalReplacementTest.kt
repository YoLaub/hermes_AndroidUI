package com.example.hermes.features.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoalReplacementTest {
    private fun badge(phase: GoalPhase) = GoalBadge("finish the 50 records", phase, 4, 20, null)

    @Test
    fun `a new text over a running or paused goal asks first`() {
        for (phase in listOf(GoalPhase.Active, GoalPhase.Evaluating, GoalPhase.Paused)) {
            assertEquals("finish the 50 records", goalBeingReplaced("continue", badge(phase)))
        }
    }

    @Test
    fun `subcommands and a bare goal never ask`() {
        for (args in listOf("", "status", "pause", "RESUME", "clear")) {
            assertNull(goalBeingReplaced(args, badge(GoalPhase.Active)))
        }
    }

    @Test
    fun `no goal or a finished one is simply replaced`() {
        assertNull(goalBeingReplaced("continue", null))
        assertNull(goalBeingReplaced("continue", badge(GoalPhase.Done)))
    }
}
