package com.example.hermes.tdah.now

import com.example.hermes.tdah.agent.ChatState
import com.example.hermes.tdah.agent.Role

/**
 * Issue #56, decided 2026-12-14: after Faire, Déléguer, Reporter or Abandonner succeed, the app asks the agent for a new next
 * action by itself, so the stored reason stays true. Same request as the « Pas encore choisie » card.
 */
object NextActionAsk {
    const val REQUEST = "Choisis ma prochaine action."

    private val asking = setOf("done", "delegated", "postponed", "abandoned")

    /**
     * [state]: the state the person's gesture just set. [agentOff]: the agent gestures are off (offline or agent
     * down), so nothing is asked. A request already running or queued is not asked again; another turn running is
     * no reason to skip it, the request then leaves after it.
     */
    fun afterGesture(state: String, agentOff: Boolean, chat: ChatState): Boolean =
        state in asking && !agentOff && !inFlight(chat)

    private fun inFlight(chat: ChatState): Boolean =
        REQUEST in chat.queued || (chat.streaming && chat.lines.lastOrNull { it.role == Role.User }?.text == REQUEST)
}
