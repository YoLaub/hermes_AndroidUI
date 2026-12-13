package com.example.hermes.features.chat

import com.example.hermes.core.model.GoalState
import com.example.hermes.core.model.HermesSseEvent

enum class GoalPhase { Active, Evaluating, Paused, Done }

/** The standing goal as the status strip shows it: phase, turns used out of the budget, last word from the judge. */
data class GoalBadge(
    val goal: String,
    val phase: GoalPhase,
    val turnsUsed: Int,
    val maxTurns: Int,
    val detail: String?,
) {
    val counter: String? get() = if (maxTurns > 0) "$turnsUsed/$maxTurns" else null
}

/** The goal the server holds (from /api/goal); none, or a cleared one, shows no badge. */
fun goalBadgeOf(state: GoalState?, message: String? = null): GoalBadge? {
    val phase = when (state?.status) {
        "active" -> GoalPhase.Active
        "paused" -> GoalPhase.Paused
        "done" -> GoalPhase.Done
        else -> return null
    }
    val detail = state.pausedReason?.takeIf { phase == GoalPhase.Paused && it.isNotBlank() } ?: message
    return GoalBadge(state.goal, phase, state.turnsUsed, state.maxTurns, detail)
}

/** The badge after the judge's event in the chat stream. */
fun GoalBadge?.after(event: HermesSseEvent.Goal): GoalBadge? {
    val base = this ?: GoalBadge(goal = "", phase = GoalPhase.Active, turnsUsed = 0, maxTurns = 0, detail = null)
    if (event.state == "evaluating") return this?.copy(phase = GoalPhase.Evaluating)
    val decision = event.decision ?: return this?.copy(detail = event.message ?: detail)
    val phase = when {
        decision.status == "done" -> GoalPhase.Done
        decision.status == "paused" -> GoalPhase.Paused
        decision.shouldContinue -> GoalPhase.Active
        else -> base.phase
    }
    val (used, max) = decision.turns ?: (base.turnsUsed to base.maxTurns)
    return base.copy(phase = phase, turnsUsed = used, maxTurns = max, detail = event.message ?: base.detail)
}

private val GOAL_SUBCOMMANDS = setOf("status", "pause", "resume", "clear")

/**
 * The running or paused goal that "/goal [args]" would replace, or null when nothing would be lost.
 * "/goal continue" sets a new goal named "continue" instead of resuming the current one.
 */
fun goalBeingReplaced(args: String, badge: GoalBadge?): String? {
    val text = args.trim()
    if (text.isEmpty() || text.lowercase() in GOAL_SUBCOMMANDS) return null
    if (badge == null || badge.phase == GoalPhase.Done) return null
    return badge.goal
}

/** A "/goal" command waiting for the user to choose between resuming [currentGoal] and replacing it. */
data class GoalReplace(val text: String, val args: String, val currentGoal: String)
