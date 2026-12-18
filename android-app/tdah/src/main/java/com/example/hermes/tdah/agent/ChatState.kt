package com.example.hermes.tdah.agent

import com.example.hermes.core.model.ChatMessage
import com.example.hermes.core.model.HermesSseEvent
import com.example.hermes.tdah.capture.PhotoDrop
import com.example.hermes.tdah.data.Change

enum class Role { User, Agent }

data class ToolLine(val name: String, val preview: String?, val status: Status) {
    enum class Status { Running, Done, Failed }
}

data class Receipt(val change: Change, val undone: Boolean = change.undone)

data class Line(val role: Role, val text: String, val tools: List<ToolLine> = emptyList(),
                val receipts: List<Receipt> = emptyList()) {
    /** The agent's reply placeholder, still with nothing in it. */
    val isEmptyReply: Boolean get() = role == Role.Agent && text.isEmpty() && tools.isEmpty() && receipts.isEmpty()
}

/** The agent is waiting for the person: a question with quick replies (clarify) or a tool approval. */
sealed interface Pending {
    data class Question(val question: String, val options: List<String>) : Pending
    data class Approval(val id: String, val description: String) : Pending {
        companion object {
            /** Mock-up « Agent »: the card's title, then its answers in order, each with whether it approves. */
            const val TITLE = "Demande de validation"
            val choices = listOf("Refuser" to false, "Valider" to true)
        }
    }
}

/**
 * What the Agent tab shows. Pure: each action or stream event gives a new state. The reply being streamed is always
 * the last line, from the agent. Derived from Budget's ChatState (no attachments or frozen writes yet).
 */
data class ChatState(
    val lines: List<Line> = emptyList(),
    val streaming: Boolean = false,
    val pending: Pending? = null,
    val error: String? = null,
    /** Messages typed while the agent answers; they leave together as the next turn. */
    val queued: List<String> = emptyList(),
    /** Which conversation this is: receipts read for an earlier one (a turn cancelled by a reset) are not its own. */
    val conversation: Int = 0,
    /** Change groups of earlier conversations: each turn reads « since start − 2 min », which can reach back into them. */
    val earlier: Set<String> = emptySet(),
    /** A message that could not reach the agent, handed back to the field once (then [unsentTaken]). */
    val unsent: String? = null,
) {
    fun send(text: String): ChatState = copy(lines = lines + Line(Role.User, text) + Line(Role.Agent, ""),
        streaming = true, pending = null, error = null)

    fun enqueue(text: String): ChatState = copy(queued = queued + text, error = null)

    fun unqueue(index: Int): ChatState = copy(queued = queued.filterIndexed { i, _ -> i != index })

    /** Once the agent is done, the queued messages leave as one turn, joined by a blank line. */
    fun flushQueue(): Pair<ChatState, String>? {
        if (streaming || queued.isEmpty()) return null
        val outgoing = queued.filter { it.isNotBlank() }.joinToString("\n\n")
        return copy(lines = lines + queued.map { Line(Role.User, it) } + Line(Role.Agent, ""), streaming = true,
            pending = null, error = null, queued = emptyList()) to outgoing
    }

    fun answered(): ChatState = copy(pending = null)

    /** A quick reply chosen: the question stays in the conversation, the reply shows as the person's own (gap A5). */
    fun answered(reply: String): ChatState {
        val question = (pending as? Pending.Question)?.question ?: return answered()
        val kept = if (lines.lastOrNull()?.isEmptyReply == true) lines.dropLast(1) else lines
        return copy(lines = kept + Line(Role.Agent, question) + Line(Role.User, reply) + Line(Role.Agent, ""), pending = null)
    }

    /** The agent's [changes] from before this launch: like an earlier conversation's, never this one's receipts. */
    fun setAside(changes: List<Change>): ChatState =
        copy(earlier = earlier + changes.filter { it.actor == "agent" }.map { it.changeGroupId })

    /** « Nouvelle conversation »: an empty conversation that remembers the receipts the previous one owns. */
    fun newConversation(): ChatState = ChatState(conversation = conversation + 1, earlier = earlier + shownReceipts())

    private fun shownReceipts(): Set<String> = lines.flatMap { line -> line.receipts.map { it.change.changeGroupId } }.toSet()

    /** A capture sent from the outbox did not reach the agent: its line and the empty reply go; it waits elsewhere. */
    /**
     * The agent could not be reached, so the message never left: it leaves the conversation (no answer will come)
     * and goes back to the field, said plainly. Nothing is sent later without the person.
     */
    fun notSent(text: String): ChatState = withdrawn(text).copy(unsent = text, error = NOT_SENT)

    fun unsentTaken(): ChatState = copy(unsent = null)

    fun withdrawn(text: String): ChatState {
        var kept = lines
        val last = kept.lastOrNull()
        if (last?.isEmptyReply == true) kept = kept.dropLast(1)
        val mine = kept.lastOrNull()
        if (mine?.role != Role.User || mine.text != text) return copy(streaming = false, pending = null)
        return copy(lines = kept.dropLast(1), streaming = false, pending = null, error = null)
    }

    /**
     * The agent's change groups not shown yet, oldest first (the relay sends newest first). [conversation]: the one
     * the changes were read for; for an earlier one, nothing is fresh. Groups of earlier conversations never are.
     */
    fun fresh(changes: List<Change>, conversation: Int = this.conversation): List<Change> {
        if (conversation != this.conversation) return emptyList()
        val shown = shownReceipts() + earlier
        return changes.filter { it.actor == "agent" && it.changeGroupId !in shown }.reversed()
    }

    /**
     * Attaches the [fresh] change groups to the agent's latest reply. [conversation]: the one the changes were read
     * for; if it is an earlier one, they are only set aside.
     */
    fun withReceipts(changes: List<Change>, conversation: Int = this.conversation): ChatState {
        if (conversation != this.conversation) {
            return copy(earlier = earlier + changes.filter { it.actor == "agent" }.map { it.changeGroupId })
        }
        val fresh = fresh(changes, conversation)
        if (fresh.isEmpty()) return this
        val index = lines.indexOfLast { it.role == Role.Agent }
        val receipts = fresh.map { Receipt(it) }
        if (index < 0) return copy(lines = lines + Line(Role.Agent, "", receipts = receipts))
        return copy(lines = lines.toMutableList().apply {
            this[index] = this[index].copy(receipts = this[index].receipts + receipts)
        })
    }

    /** Tool progress rows (decision D4): only on the reply being streamed; once the turn is done the receipts say it. */
    fun showsTools(index: Int): Boolean = streaming && index == lines.lastIndex

    /** A bubble for words, or for the reply being streamed (its tool rows or the typing mark). */
    fun showsBubble(index: Int): Boolean = lines.getOrNull(index)?.text?.isNotEmpty() == true || showsTools(index)

    fun undone(changeGroupId: String): ChatState = copy(lines = lines.map { line ->
        line.copy(receipts = line.receipts.map { if (it.change.changeGroupId == changeGroupId) it.copy(undone = true) else it })
    })

    /**
     * Once the turn is over (done, end, cancel, error) its content is final: the WebUI keeps streaming the title
     * generator's tokens on the same stream after `done`, and they must not land in the reply.
     */
    fun on(event: HermesSseEvent): ChatState = if (!streaming) this else when (event) {
        is HermesSseEvent.Token -> reply { it.copy(text = (it.text + event.text).trimStart()) }
        is HermesSseEvent.ToolStarted ->
            reply { it.copy(tools = it.tools + ToolLine(event.name, event.preview, ToolLine.Status.Running)) }
        is HermesSseEvent.ToolCompleted -> reply { it.copy(tools = completed(it.tools, event)) }
        is HermesSseEvent.ClarifyRequested -> copy(pending = Pending.Question(event.payload.question, event.payload.options))
        is HermesSseEvent.ApprovalRequested -> copy(pending = Pending.Approval(event.payload.id,
            event.payload.description ?: event.payload.command ?: event.payload.tool.orEmpty()))
        is HermesSseEvent.StreamEnd, is HermesSseEvent.Done, is HermesSseEvent.Cancelled -> finished()
        is HermesSseEvent.Error -> finished().copy(error = event.message)
        else -> this
    }

    private fun reply(change: (Line) -> Line): ChatState {
        val last = lines.lastOrNull()
        val current = if (last?.role == Role.Agent) last else null
        val updated = change(current ?: Line(Role.Agent, ""))
        return copy(lines = (if (current != null) lines.dropLast(1) else lines) + updated)
    }

    private fun finished(): ChatState {
        val emptyReply = lines.lastOrNull()?.isEmptyReply == true
        return copy(lines = if (emptyReply) lines.dropLast(1) else lines, streaming = false, pending = null)
    }

    private fun completed(tools: List<ToolLine>, event: HermesSseEvent.ToolCompleted): List<ToolLine> {
        val index = tools.indexOfLast { it.status == ToolLine.Status.Running && (event.name == null || it.name == event.name) }
        if (index < 0) return tools
        val status = if (event.isError) ToolLine.Status.Failed else ToolLine.Status.Done
        return tools.toMutableList().apply {
            this[index] = this[index].copy(status = status, preview = event.preview ?: this[index].preview)
        }
    }

    companion object {
        const val NOT_SENT = "l’agent est injoignable, ton message n’est pas parti. Il est revenu dans le champ."

        /** The message handed back goes first; anything typed since stays after it. */
        fun refilled(draft: String, unsent: String): String = if (draft.isBlank()) unsent else "$unsent\n\n$draft"

        fun fromHistory(messages: List<ChatMessage>): ChatState = ChatState(
            lines = messages.mapNotNull { message ->
                val role = when (message.role) {
                    "user" -> Role.User
                    "assistant" -> Role.Agent
                    else -> return@mapNotNull null
                }
                val text = if (role == Role.User) PhotoDrop.shown(message.content) else message.content.trimStart()
                if (text.isBlank()) null else Line(role, text)
            }
        )
    }
}
