package com.example.hermes.budget.agent

import com.example.hermes.budget.overview.ChangeGroup
import com.example.hermes.budget.overview.PendingValidation
import com.example.hermes.core.model.ChatAttachment
import com.example.hermes.core.model.ChatMessage
import com.example.hermes.core.model.HermesSseEvent
import com.example.hermes.features.chat.stripAttachmentSuffix

enum class Role { User, Mario }

/** [pendingId]: the relay's validation this tool froze, when it did (see [ChatState.withValidations]). */
data class ToolLine(val name: String, val preview: String?, val status: Status, val pendingId: String? = null) {
    enum class Status { Running, Done, Failed, Waiting, Refused }
}

data class Receipt(val changeGroupId: String, val group: ChangeGroup, val undone: Boolean = false)

data class Line(
    val role: Role,
    val text: String,
    val tools: List<ToolLine> = emptyList(),
    val receipts: List<Receipt> = emptyList(),
    /** Names of the files the user sent with this line. */
    val files: List<String> = emptyList(),
)

/** A message typed while Mario answers, sent once he is done. */
data class Queued(val text: String, val attachments: List<ChatAttachment> = emptyList())

/** What the app sends to Mario for one turn. */
data class Outgoing(val text: String, val attachments: List<ChatAttachment>)

/** Mario is waiting for the user: a question with quick replies (clarify) or a tool approval. */
sealed interface Pending {
    data class Question(val question: String, val options: List<String>) : Pending
    data class Approval(val id: String, val description: String) : Pending
}

/**
 * What the Agent tab shows. Pure: each user action or stream event gives a new state. The reply being streamed is
 * always the last line, from Mario.
 */
data class ChatState(
    val lines: List<Line> = emptyList(),
    val streaming: Boolean = false,
    val pending: Pending? = null,
    val error: String? = null,
    val validations: List<PendingValidation> = emptyList(),
    /** Files uploaded to the WebUI and waiting in the composer; they leave with the next message. */
    val attachments: List<ChatAttachment> = emptyList(),
    val uploading: Boolean = false,
    /** Messages typed while Mario answers; they leave together as the next turn. */
    val queued: List<Queued> = emptyList(),
) {
    fun enqueue(text: String): ChatState =
        copy(queued = queued + Queued(text, attachments), attachments = emptyList(), error = null)

    fun unqueue(index: Int): ChatState = copy(queued = queued.filterIndexed { i, _ -> i != index })

    /**
     * Once Mario is done, the queued messages leave as one turn: each shows as its own line, and Mario receives
     * their texts joined by a blank line with all their files. Null while he answers or when nothing waits.
     */
    fun flushQueue(): Pair<ChatState, Outgoing>? {
        if (streaming || queued.isEmpty()) return null
        val outgoing = Outgoing(queued.map { it.text }.filter { it.isNotBlank() }.joinToString("\n\n"),
            queued.flatMap { it.attachments })
        val userLines = queued.map { Line(Role.User, it.text, files = it.attachments.map { file -> file.filename }) }
        return copy(lines = lines + userLines + Line(Role.Mario, ""), streaming = true, pending = null, error = null,
            queued = emptyList()) to outgoing
    }

    fun uploadStarted(): ChatState = copy(uploading = true, error = null)

    fun attached(file: ChatAttachment): ChatState = copy(attachments = attachments + file, uploading = false)

    fun uploadFailed(reason: String): ChatState = copy(uploading = false, error = reason)

    fun detached(path: String): ChatState = copy(attachments = attachments.filterNot { it.path == path })

    /** Attaches Mario's change groups not shown yet to his latest reply, oldest first (the relay sends newest first). */
    fun withReceipts(groups: List<ChangeGroup>): ChatState {
        val shown = lines.flatMap { line -> line.receipts.map { it.changeGroupId } }.toSet()
        val fresh = groups.filter { it.actor == "hermes" && it.changeGroupId !in shown }.reversed()
        return if (fresh.isEmpty()) this else attach(fresh.map { Receipt(it.changeGroupId, it, it.undone) })
    }

    fun undone(changeGroupId: String): ChatState = copy(lines = lines.map { line ->
        line.copy(receipts = line.receipts.map { if (it.changeGroupId == changeGroupId) it.copy(undone = true) else it })
    })

    /**
     * The relay's list of writes waiting for the user, as is. The stream gives no tool output, so a frozen write
     * only shows as a failed tool: the latest failed tool of the same kind is linked to it and shown as waiting.
     */
    fun withValidations(pending: List<PendingValidation>): ChatState {
        var state = copy(validations = pending)
        // Newest first, so the latest failed tool is linked to the latest request.
        for (validation in pending.filter { it.actor == "hermes" }.sortedByDescending { it.createdAt }) {
            if (state.lines.any { line -> line.tools.any { it.pendingId == validation.id } }) continue
            state = state.updateLastTool({ it.status == ToolLine.Status.Failed && it.pendingId == null && sameTool(it.name, validation.tool) }) {
                it.copy(status = ToolLine.Status.Waiting, pendingId = validation.id)
            }
        }
        return state
    }

    fun rejected(pendingId: String): ChatState = copy(validations = validations.filterNot { it.id == pendingId })
        .updateLastTool({ it.pendingId == pendingId }) { it.copy(status = ToolLine.Status.Refused) }

    fun confirmed(pendingId: String, group: ChangeGroup): ChatState =
        copy(validations = validations.filterNot { it.id == pendingId })
            .updateLastTool({ it.pendingId == pendingId }) { it.copy(status = ToolLine.Status.Done) }
            .attach(listOf(Receipt(group.changeGroupId, group)))

    private fun updateLastTool(match: (ToolLine) -> Boolean, change: (ToolLine) -> ToolLine): ChatState {
        val lineIndex = lines.indexOfLast { line -> line.tools.any(match) }
        if (lineIndex < 0) return this
        val line = lines[lineIndex]
        val toolIndex = line.tools.indexOfLast(match)
        val tools = line.tools.toMutableList().apply { this[toolIndex] = change(this[toolIndex]) }
        return copy(lines = lines.toMutableList().apply { this[lineIndex] = line.copy(tools = tools) })
    }

    /** Hermes prefixes MCP tools with the server name ("mcp_budget_budget_delete_category"). */
    private fun sameTool(reported: String, tool: String) = reported == tool || reported.endsWith("_$tool")

    private fun attach(receipts: List<Receipt>): ChatState {
        val index = lines.indexOfLast { it.role == Role.Mario }
        if (index < 0) return copy(lines = lines + Line(Role.Mario, "", receipts = receipts))
        return copy(lines = lines.toMutableList().apply {
            this[index] = this[index].copy(receipts = this[index].receipts + receipts)
        })
    }

    fun send(text: String): ChatState =
        copy(lines = lines + Line(Role.User, text, files = attachments.map { it.filename }) + Line(Role.Mario, ""),
            streaming = true, pending = null, error = null, attachments = emptyList())

    fun answered(): ChatState = copy(pending = null)

    /**
     * Once the turn is over (done, end, cancel, error) its content is final: the WebUI keeps streaming the title
     * generator's tokens on the same stream after `done`, and they must not land in Mario's reply.
     */
    fun on(event: HermesSseEvent): ChatState = if (!streaming) this else when (event) {
        is HermesSseEvent.Token -> reply { it.copy(text = it.text + event.text) }
        is HermesSseEvent.ToolStarted ->
            reply { it.copy(tools = it.tools + ToolLine(event.name, event.preview, ToolLine.Status.Running)) }
        is HermesSseEvent.ToolCompleted -> reply { it.copy(tools = completed(it.tools, event)) }
        is HermesSseEvent.ClarifyRequested ->
            copy(pending = Pending.Question(event.payload.question, event.payload.options))
        is HermesSseEvent.ApprovalRequested -> copy(
            pending = Pending.Approval(
                event.payload.id,
                event.payload.description ?: event.payload.command ?: event.payload.tool.orEmpty(),
            )
        )
        is HermesSseEvent.StreamEnd, is HermesSseEvent.Done -> finished()
        is HermesSseEvent.Cancelled -> finished()
        is HermesSseEvent.Error -> finished().copy(error = event.message)
        else -> this
    }

    private fun reply(change: (Line) -> Line): ChatState {
        val last = lines.lastOrNull()
        val current = if (last?.role == Role.Mario) last else null
        val updated = change(current ?: Line(Role.Mario, ""))
        return copy(lines = (if (current != null) lines.dropLast(1) else lines) + updated)
    }

    private fun finished(): ChatState {
        val last = lines.lastOrNull()
        val emptyReply = last?.role == Role.Mario && last.text.isEmpty() && last.tools.isEmpty() && last.receipts.isEmpty()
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
        /** The user's own words: without the file suffix the app adds, or the WebUI's text for files alone. */
        private fun userText(content: String, files: List<String>): String {
            val text = stripAttachmentSuffix(content)
            return if (files.isNotEmpty() && text.startsWith("I've uploaded ")) "" else text
        }

        fun fromHistory(messages: List<ChatMessage>): ChatState = ChatState(
            lines = messages.mapNotNull { message ->
                val role = when (message.role) {
                    "user" -> Role.User
                    "assistant" -> Role.Mario
                    else -> return@mapNotNull null
                }
                val files = message.attachments.orEmpty().map { it.filename }
                val text = if (role == Role.User) userText(message.content, files) else message.content
                if (text.isBlank() && files.isEmpty()) null else Line(role, text, files = files)
            }
        )
    }
}
