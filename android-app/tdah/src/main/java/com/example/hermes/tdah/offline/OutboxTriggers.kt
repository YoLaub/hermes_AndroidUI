package com.example.hermes.tdah.offline

/** What follows a turn: the messages the person queued meanwhile, the next waiting capture, or nothing. */
enum class AfterTurn { Queued, Capture, Nothing }

/**
 * Spec §9: when the waiting captures leave, as plain rules the ViewModel wires to its triggers. App start,
 * Réessayer and a new capture try a flush ([canFlush]); the end of a turn decides with [afterTurn]; the network
 * coming back while the app is open, with [onNetworkBack].
 */
object OutboxTriggers {
    /**
     * One turn at a time: a capture leaves only once set up and when no turn is running. [startedUp]: at launch, the
     * history is loaded and the earlier changes set aside first, so a drop's own change is never taken for an earlier
     * one (its toast would say nothing changed) and its line is not replaced by the history. App start flushes next.
     */
    fun canFlush(connected: Boolean, streaming: Boolean, startedUp: Boolean): Boolean =
        connected && !streaming && startedUp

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

    /**
     * The phone's default network became available (again): read the relay and try the agent, which flushes the
     * outbox, only if a capture waits or the relay or the agent was down. A flapping network then costs nothing once
     * all is sent and reachable; while it flaps with something waiting, each return retries, and the outbox's single
     * capture in flight keeps two retries from sending the same capture twice.
     */
    fun onNetworkBack(ready: Boolean, waiting: Int, relayDown: Boolean, agentDown: Boolean): Boolean =
        ready && (waiting > 0 || relayDown || agentDown)
}
