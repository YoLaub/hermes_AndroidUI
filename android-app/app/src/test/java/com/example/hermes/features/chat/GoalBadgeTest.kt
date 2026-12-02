package com.example.hermes.features.chat

import com.example.hermes.core.model.GoalDecision
import com.example.hermes.core.model.GoalState
import com.example.hermes.core.model.HermesSseEvent
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GoalBadgeTest {
    private fun state(status: String, used: Int = 0, max: Int = 20, reason: String? = null) =
        GoalState(goal = "list fast food", status = status, turnsUsed = used, maxTurns = max, pausedReason = reason)

    private fun decision(status: String, cont: Boolean = false, vararg args: Any) =
        GoalDecision(status, cont, args.map { if (it is Int) JsonPrimitive(it) else JsonPrimitive(it.toString()) })

    @Test
    fun `the server's goal becomes a badge with its counter`() {
        val badge = goalBadgeOf(state("active", used = 3))!!
        assertEquals(GoalPhase.Active, badge.phase)
        assertEquals("3/20", badge.counter)
        assertEquals("list fast food", badge.goal)
    }

    @Test
    fun `no goal or a cleared one shows no badge`() {
        assertNull(goalBadgeOf(null))
        assertNull(goalBadgeOf(state("cleared")))
        assertNull(goalBadgeOf(state("")))
    }

    @Test
    fun `paused and done goals keep their phase and the pause reason`() {
        val paused = goalBadgeOf(state("paused", used = 20, reason = "turn budget exhausted"))!!
        assertEquals(GoalPhase.Paused, paused.phase)
        assertEquals("turn budget exhausted", paused.detail)
        assertEquals(GoalPhase.Done, goalBadgeOf(state("done", used = 5))!!.phase)
    }

    @Test
    fun `the judge evaluating shows on the badge`() {
        val badge = goalBadgeOf(state("active", used = 1))
        assertEquals(GoalPhase.Evaluating, badge.after(HermesSseEvent.Goal("evaluating", "Evaluating goal progress…"))!!.phase)
    }

    @Test
    fun `a continuing verdict moves the counter`() {
        val badge = goalBadgeOf(state("active", used = 1)).after(
            HermesSseEvent.Goal("continuing", "↻ Continuing toward goal (2/20): more", decision("active", true, 2, 20, "more"))
        )!!
        assertEquals(GoalPhase.Active, badge.phase)
        assertEquals("2/20", badge.counter)
        assertEquals("↻ Continuing toward goal (2/20): more", badge.detail)
    }

    @Test
    fun `achieved and paused verdicts end the loop`() {
        val start = goalBadgeOf(state("active", used = 4))
        assertEquals(GoalPhase.Done, start.after(HermesSseEvent.Goal("idle", "✓ Goal achieved", decision("done", false, "ok")))!!.phase)
        val paused = start.after(HermesSseEvent.Goal("idle", "⏸ Goal paused", decision("paused", false, 20, 20)))!!
        assertEquals(GoalPhase.Paused, paused.phase)
        assertEquals("20/20", paused.counter)
    }

    @Test
    fun `a goal set elsewhere still shows once the judge speaks`() {
        val badge = (null as GoalBadge?).after(HermesSseEvent.Goal("continuing", "↻", decision("active", true, 1, 20, "x")))!!
        assertEquals("1/20", badge.counter)
    }

    @Test
    fun `the badge reads short`() {
        assertNull(GoalBadge("g", GoalPhase.Active, 0, 0, null).counter)
    }
}
