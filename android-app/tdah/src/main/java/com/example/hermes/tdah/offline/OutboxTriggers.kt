package com.example.hermes.tdah.offline

/** What follows a turn: the messages the person queued meanwhile, the next waiting capture, or nothing. */
enum class AfterTurn { Queued, Capture, Nothing }

/**
 * Spec §9: when the waiting captures leave, as plain rules the ViewModel wires to its triggers. App start,
 * Réessayer and a new capture try a flush ([canFlush]); the end of a turn decides with [afterTurn].
 */
object OutboxTriggers {
    /** One turn at a time: a capture leaves only once set up and when no turn is running. */
    fun canFlush(connected: Boolean, streaming: Boolean): Boolean = connected && !streaming

    /**
     * A turn the agent accepted is followed by the person's queued messages (unless it ended in error, which keeps
     * them for the person to see), else by the next waiting capture. A turn never accepted sends nothing more: the
     * agent is likely down, and the next trigger tries again.
     */
    fun afterTurn(accepted: Boolean, failed: Boolean, queued: Boolean): AfterTurn = when {
        !accepted -> AfterTurn.Nothing
        !failed && queued -> AfterTurn.Queued
        else -> AfterTurn.Capture
    }
}
