@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
package com.example.hermes.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.*

// ── Auth Models ─────────────────────────────────────────────────────────────

@Serializable
data class AuthStatusResponse(
    @SerialName("auth_enabled") val authEnabled: Boolean = false,
    @SerialName("logged_in") val loggedIn: Boolean = false
)

@Serializable
data class LoginRequest(
    val password: String
)

@Serializable
data class LoginResponse(
    val ok: Boolean = false,
    val message: String? = null,
    val error: String? = null
)

// ── Resilient Serializers ───────────────────────────────────────────────────

object FlexibleStringSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("FlexibleString", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String {
        return if (decoder is JsonDecoder) {
            when (val element = decoder.decodeJsonElement()) {
                is JsonNull -> ""
                is JsonPrimitive -> element.content
                is JsonArray -> {
                    element.joinToString("\n") { item ->
                        if (item is JsonObject && item.containsKey("text")) {
                            (item["text"] as? JsonPrimitive)?.content ?: item.toString()
                        } else if (item is JsonPrimitive) {
                            item.content
                        } else {
                            item.toString()
                        }
                    }
                }
                is JsonObject -> {
                    (element["text"] as? JsonPrimitive)?.content ?: element.toString()
                }
            }
        } else {
            decoder.decodeString()
        }
    }

    override fun serialize(encoder: Encoder, value: String) {
        encoder.encodeString(value)
    }
}

object FlexibleNullableStringSerializer : KSerializer<String?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("FlexibleNullableString", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): String? {
        return if (decoder is JsonDecoder) {
            when (val element = decoder.decodeJsonElement()) {
                is JsonNull -> null
                is JsonPrimitive -> element.content
                is JsonArray -> element.toString()
                is JsonObject -> {
                    (element["text"] as? JsonPrimitive)?.content
                        ?: (element["message"] as? JsonPrimitive)?.content
                        ?: (element["output"] as? JsonPrimitive)?.content
                        ?: element.toString()
                }
            }
        } else {
            try { decoder.decodeString() } catch (_: Exception) { null }
        }
    }

    override fun serialize(encoder: Encoder, value: String?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value)
    }
}

object FlexibleStringListSerializer : KSerializer<List<String>> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("FlexibleStringList", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): List<String> {
        return if (decoder is JsonDecoder) {
            when (val element = decoder.decodeJsonElement()) {
                is JsonArray -> {
                    element.mapNotNull { item ->
                        when (item) {
                            is JsonPrimitive -> item.content
                            is JsonObject -> {
                                (item["id"] as? JsonPrimitive)?.content
                                    ?: (item["label"] as? JsonPrimitive)?.content
                                    ?: (item["name"] as? JsonPrimitive)?.content
                                    ?: item.toString()
                            }
                            else -> null
                        }
                    }
                }
                is JsonPrimitive -> listOf(element.content)
                else -> emptyList()
            }
        } else {
            emptyList()
        }
    }

    override fun serialize(encoder: Encoder, value: List<String>) {
        val array = buildJsonArray {
            value.forEach { add(JsonPrimitive(it)) }
        }
        if (encoder is JsonEncoder) {
            encoder.encodeJsonElement(array)
        } else {
            encoder.encodeString(value.joinToString(","))
        }
    }
}

private fun parseDateStringToEpoch(str: String): Double? {
    val s = str.trim()
    if (s.isEmpty() || s == "null") return null
    return try {
        // Try parsing ISO-8601 (e.g. 2026-09-30T07:12:00Z)
        java.time.Instant.parse(s).toEpochMilli() / 1000.0
    } catch (_: Exception) {
        try {
            // Try standard SQL datetime (e.g. 2026-09-30 07:12:00)
            val formatter = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            val ldt = java.time.LocalDateTime.parse(s.take(19), formatter)
            ldt.toEpochSecond(java.time.ZoneOffset.UTC).toDouble()
        } catch (_: Exception) {
            try {
                // Try epoch number as string (e.g. "1727679800" or "1727679800000")
                val num = s.toDoubleOrNull()
                if (num != null && num > 1e11) num / 1000.0 else num
            } catch (_: Exception) {
                null
            }
        }
    }
}

object FlexibleTimestampSerializer : KSerializer<Double?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("FlexibleTimestamp", PrimitiveKind.DOUBLE)

    override fun deserialize(decoder: Decoder): Double? {
        if (decoder !is JsonDecoder) {
            return try { decoder.decodeDouble() } catch (_: Exception) { null }
        }
        return when (val element = decoder.decodeJsonElement()) {
            is JsonNull -> null
            is JsonPrimitive -> {
                val d = element.doubleOrNull
                if (d != null) {
                    if (d > 1e11) d / 1000.0 else d
                } else {
                    parseDateStringToEpoch(element.content)
                }
            }
            is JsonObject -> {
                element["timestamp"]?.jsonPrimitive?.doubleOrNull
                    ?: element["created_at"]?.jsonPrimitive?.doubleOrNull
                    ?: element["time"]?.jsonPrimitive?.doubleOrNull
            }
            else -> null
        }
    }

    override fun serialize(encoder: Encoder, value: Double?) {
        if (value == null) encoder.encodeNull() else encoder.encodeDouble(value)
    }
}

object FlexibleRequiredTimestampSerializer : KSerializer<Double> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("FlexibleRequiredTimestamp", PrimitiveKind.DOUBLE)

    override fun deserialize(decoder: Decoder): Double {
        if (decoder !is JsonDecoder) {
            return try { decoder.decodeDouble() } catch (_: Exception) { 0.0 }
        }
        return when (val element = decoder.decodeJsonElement()) {
            is JsonNull -> 0.0
            is JsonPrimitive -> {
                val d = element.doubleOrNull
                if (d != null) {
                    if (d > 1e11) d / 1000.0 else d
                } else {
                    parseDateStringToEpoch(element.content) ?: 0.0
                }
            }
            is JsonObject -> {
                element["timestamp"]?.jsonPrimitive?.doubleOrNull
                    ?: element["created_at"]?.jsonPrimitive?.doubleOrNull
                    ?: 0.0
            }
            else -> 0.0
        }
    }

    override fun serialize(encoder: Encoder, value: Double) {
        encoder.encodeDouble(value)
    }
}

object FlexibleAgeSecondsSerializer : KSerializer<Double?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("FlexibleAgeSeconds", PrimitiveKind.DOUBLE)

    override fun deserialize(decoder: Decoder): Double? {
        if (decoder !is JsonDecoder) return null
        return when (val element = decoder.decodeJsonElement()) {
            is JsonNull -> null
            is JsonPrimitive -> {
                element.doubleOrNull ?: element.content.toDoubleOrNull()
            }
            is JsonObject -> {
                // Backend can send: {"created_age_sec": 123.4, ...}
                element["created_age_sec"]?.jsonPrimitive?.doubleOrNull
                    ?: element["created_age_seconds"]?.jsonPrimitive?.doubleOrNull
                    ?: element["age"]?.jsonPrimitive?.doubleOrNull
                    ?: element["seconds"]?.jsonPrimitive?.doubleOrNull
                    ?: element.values.firstNotNullOfOrNull {
                        (it as? JsonPrimitive)?.doubleOrNull ?: (it as? JsonPrimitive)?.content?.toDoubleOrNull()
                    }
            }
            else -> null
        }
    }

    override fun serialize(encoder: Encoder, value: Double?) {
        if (value == null) encoder.encodeNull() else encoder.encodeDouble(value)
    }
}

// ── Session Models ──────────────────────────────────────────────────────────

@Serializable
data class SessionSummary(
    @SerialName("session_id") val sessionId: String,
    val title: String = "New Chat",
    val workspace: String? = null,
    val model: String? = null,
    @SerialName("model_provider") val modelProvider: String? = null,
    @SerialName("message_count") val messageCount: Int = 0,
    @Serializable(with = FlexibleRequiredTimestampSerializer::class)
    @SerialName("created_at") val createdAt: Double = 0.0,
    @Serializable(with = FlexibleRequiredTimestampSerializer::class)
    @SerialName("updated_at") val updatedAt: Double = 0.0,
    @Serializable(with = FlexibleTimestampSerializer::class)
    @SerialName("last_message_at") val lastMessageAt: Double? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val profile: String? = null,
    val attention: SessionAttention? = null
)

/** Its agent waits for the user: [kind] is "approval" or "clarify". */
@Serializable
data class SessionAttention(val kind: String = "", val count: Int = 0)

@Serializable
data class PendingApprovalResponse(val pending: ApprovalPayload? = null)

@Serializable
data class PendingClarifyResponse(val pending: ClarifyPayload? = null)

@Serializable
data class SessionsResponse(
    val sessions: List<SessionSummary> = emptyList(),
    @SerialName("other_profile_count") val otherProfileCount: Int = 0
)

@Serializable
data class ToolCall(
    val id: String? = null,
    val name: String = "",
    val args: JsonElement? = null,
    @Serializable(with = FlexibleNullableStringSerializer::class)
    val output: String? = null,
    @Serializable(with = FlexibleAgeSecondsSerializer::class)
    val duration: Double? = null,
    @SerialName("is_error") val isError: Boolean = false,
    /** OpenAI-style shape used by the server's raw history: {"function": {"name", "arguments"}}. */
    val function: ToolFunction? = null
)

@Serializable
data class ToolFunction(
    val name: String = "",
    val arguments: String? = null
)

/**
 * Saved history lists attachments as plain file names, and some server objects use `name`
 * instead of `filename`. Normalize both into the {filename, path} shape before decoding.
 */
object FlexibleAttachmentListSerializer : JsonTransformingSerializer<List<ChatAttachment>>(
    ListSerializer(ChatAttachment.serializer())
) {
    override fun transformDeserialize(element: JsonElement): JsonElement {
        if (element !is JsonArray) return JsonArray(emptyList())
        return JsonArray(element.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    JsonObject(mapOf("filename" to JsonPrimitive(it), "path" to JsonPrimitive("")))
                }
                is JsonObject -> {
                    val name = (item["filename"] ?: item["name"])?.jsonPrimitive?.contentOrNull.orEmpty()
                    val path = item["path"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    JsonObject(item + mapOf("filename" to JsonPrimitive(name.ifBlank { path }), "path" to JsonPrimitive(path)))
                }
                else -> null
            }
        })
    }
}

@Serializable
data class ChatAttachment(
    val filename: String,
    val path: String,
    val mime: String? = null,
    val size: Long? = null,
    @SerialName("is_image") val isImage: Boolean = false
)

@Serializable
data class UploadResponse(
    val filename: String,
    val path: String,
    val size: Long = 0,
    val mime: String = "application/octet-stream",
    @SerialName("is_image") val isImage: Boolean = false
)

@Serializable
data class ChatMessage(
    val role: String = "assistant", // "user", "assistant", "system"
    @Serializable(with = FlexibleStringSerializer::class)
    val content: String = "",
    @Serializable(with = FlexibleTimestampSerializer::class)
    val timestamp: Double? = null,
    @Serializable(with = FlexibleTimestampSerializer::class)
    @SerialName("created_at") val createdAt: Double? = null,
    @Serializable(with = FlexibleTimestampSerializer::class)
    @SerialName("_ts") val ts: Double? = null,
    @SerialName("tool_calls") val toolCalls: List<ToolCall>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @Serializable(with = FlexibleAttachmentListSerializer::class)
    val attachments: List<ChatAttachment>? = null,
    @Serializable(with = FlexibleNullableStringSerializer::class)
    val reasoning: String? = null
)

@Serializable
data class SessionDetail(
    @SerialName("session_id") val sessionId: String,
    val title: String = "Untitled",
    val workspace: String? = null,
    val model: String? = null,
    @SerialName("model_provider") val modelProvider: String? = null,
    val profile: String? = null,
    @Serializable(with = FlexibleRequiredTimestampSerializer::class)
    @SerialName("created_at") val createdAt: Double = 0.0,
    @Serializable(with = FlexibleRequiredTimestampSerializer::class)
    @SerialName("updated_at") val updatedAt: Double = 0.0,
    val messages: List<ChatMessage> = emptyList(),
    val pinned: Boolean = false,
    val archived: Boolean = false,
    /** The answer being written, if any. */
    @SerialName("active_stream_id") val activeStreamId: String? = null
)

@Serializable
data class SessionDetailResponse(
    val session: SessionDetail
)

@Serializable
data class NewSessionRequest(
    val workspace: String? = null,
    val model: String? = null,
    @SerialName("model_provider") val modelProvider: String? = null,
    val profile: String? = null
)

@Serializable
data class NewSessionResponse(
    @SerialName("session_id") val rawSessionId: String? = null,
    val session: SessionDetail? = null
) {
    val sessionId: String
        get() = rawSessionId ?: session?.sessionId ?: ""
}

// ── Streaming & Turn Models ─────────────────────────────────────────────────

@Serializable
data class ChatStartRequest(
    @SerialName("session_id") val sessionId: String,
    val message: String,
    val workspace: String? = null,
    val model: String? = null,
    @SerialName("model_provider") val modelProvider: String? = null,
    val profile: String? = null,
    val attachments: List<ChatAttachment> = emptyList()
)

@Serializable
data class ChatStartResponse(
    @SerialName("stream_id") val streamId: String? = null,
    @SerialName("session_id") val sessionId: String? = null,
    val title: String? = null,
    val error: String? = null,
    @SerialName("active_stream_id") val activeStreamId: String? = null
)

@Serializable
data class SteerStreamRequest(
    @SerialName("stream_id") val streamId: String,
    val message: String
)

/** The server reads only [choice], and takes an answer without it as a refusal. */
@Serializable
data class ApprovalRespondRequest(
    @SerialName("session_id") val sessionId: String,
    @SerialName("approval_id") val approvalId: String,
    val choice: String
) {
    /** "once": the yes covers this single action, never the next ones. */
    constructor(sessionId: String, approvalId: String, approved: Boolean) :
        this(sessionId, approvalId, if (approved) "once" else "deny")
}

/** [accepted] is false when the request had already expired or been answered elsewhere. */
@Serializable
data class ApprovalRespondResponse(
    val ok: Boolean = true,
    @SerialName("stale_cleared") val staleCleared: Boolean = false
) {
    val accepted: Boolean get() = ok && !staleCleared
}

@Serializable
data class ClarifyRespondRequest(
    @SerialName("session_id") val sessionId: String,
    val answer: String
)

// ── SSE Event Payloads ──────────────────────────────────────────────────────

@Serializable
data class TokenPayload(
    val text: String = ""
)

@Serializable
data class ReasoningPayload(
    val text: String = ""
)

@Serializable
data class ToolEventPayload(
    @SerialName("event_type") val eventType: String? = "tool.started",
    val name: String,
    val preview: String? = null,
    val args: JsonElement? = null
)

@Serializable
data class ToolCompletePayload(
    @SerialName("event_type") val eventType: String? = "tool.completed",
    val name: String? = null,
    val preview: String? = null,
    val args: JsonElement? = null,
    val duration: Double? = null,
    @SerialName("is_error") val isError: Boolean = false
)

@Serializable
data class ApprovalPayload(
    @JsonNames("approval_id") val id: String = "",
    val tool: String? = null,
    val command: String? = null,
    val description: String? = null
)

@Serializable
data class ClarifyPayload(
    val question: String = "",
    @JsonNames("choices_offered") val options: List<String> = emptyList()
)

@Serializable
data class MeteringPayload(
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("tokens_in") val tokensIn: Long? = null,
    @SerialName("tokens_out") val tokensOut: Long? = null,
    @SerialName("total_tokens") val totalTokens: Long? = null,
    @SerialName("cost_usd") val costUsd: Double? = null
)

@Serializable
data class CompressingPayload(
    @SerialName("session_id") val sessionId: String? = null,
    val message: String = ""
)

@Serializable
data class WarningPayload(
    val type: String? = null,
    val message: String = ""
)

@Serializable
data class StreamEndPayload(
    @SerialName("session_id") val sessionId: String? = null
)

@Serializable
data class ErrorPayload(
    val message: String? = null,
    val error: String? = null
)

/** POST /api/goal: a /goal command for a session (`args` is everything after "/goal"). */
@Serializable
data class GoalRequest(
    @SerialName("session_id") val sessionId: String,
    val args: String,
    val profile: String? = null
)

/** Answer to /api/goal; `stream_id` is set when setting the goal started its first turn. */
@Serializable
data class GoalResponse(
    val ok: Boolean = true,
    val message: String? = null,
    val error: String? = null,
    @SerialName("stream_id") val streamId: String? = null,
    val goal: GoalState? = null
)

/** The goal as the server holds it: `status` is active, paused, done or cleared. */
@Serializable
data class GoalState(
    val goal: String = "",
    val status: String = "",
    @SerialName("turns_used") val turnsUsed: Int = 0,
    @SerialName("max_turns") val maxTurns: Int = 0,
    @SerialName("paused_reason") val pausedReason: String? = null
)

/** The judge's verdict after a turn; `message_args` starts with turns used and budget when it continues or pauses. */
@Serializable
data class GoalDecision(
    val status: String? = null,
    @SerialName("should_continue") val shouldContinue: Boolean = false,
    @SerialName("message_args") val messageArgs: List<JsonElement> = emptyList()
) {
    val turns: Pair<Int, Int>?
        get() {
            val used = (messageArgs.getOrNull(0) as? JsonPrimitive)?.intOrNull ?: return null
            val max = (messageArgs.getOrNull(1) as? JsonPrimitive)?.intOrNull ?: return null
            return used to max
        }
}

/** SSE `goal`: the judge's progress ("evaluating", "continuing", "idle") and its message. */
@Serializable
data class GoalPayload(
    val state: String? = null,
    val message: String? = null,
    val decision: GoalDecision? = null
)

/** SSE `goal_continue`: the prompt the client sends as the next turn once this one is done. */
@Serializable
data class GoalContinuePayload(
    @SerialName("continuation_prompt") val continuationPrompt: String? = null,
    val text: String? = null,
    val message: String? = null
) {
    val prompt: String get() = continuationPrompt?.takeIf { it.isNotBlank() } ?: text.orEmpty()
}

// Sealed representation of SSE events
sealed class HermesSseEvent {
    data class Token(val text: String) : HermesSseEvent()
    data class Reasoning(val text: String) : HermesSseEvent()
    data class ToolStarted(val name: String, val preview: String?, val args: JsonElement?) : HermesSseEvent()
    data class ToolCompleted(val name: String?, val preview: String?, val duration: Double?, val isError: Boolean) : HermesSseEvent()
    data class ApprovalRequested(val payload: ApprovalPayload) : HermesSseEvent()
    data class ClarifyRequested(val payload: ClarifyPayload) : HermesSseEvent()
    data class Metering(val payload: MeteringPayload) : HermesSseEvent()
    data class Compressing(val message: String) : HermesSseEvent()
    data class Warning(val message: String) : HermesSseEvent()
    data class Goal(val state: String?, val message: String?, val decision: GoalDecision? = null) : HermesSseEvent()
    data class GoalContinue(val prompt: String) : HermesSseEvent()
    data class Done(val session: SessionDetail?) : HermesSseEvent()
    data class StreamEnd(val sessionId: String?) : HermesSseEvent()
    data class Cancelled(val message: String) : HermesSseEvent()
    data class Error(val message: String) : HermesSseEvent()
    data object Heartbeat : HermesSseEvent()
}

// ── Health Model ────────────────────────────────────────────────────────────

@Serializable
data class HealthResponse(
    val status: String = "unknown",
    val sessions: Int = 0,
    @SerialName("active_streams") val activeStreams: Int = 0,
    @SerialName("active_runs") val activeRuns: Int = 0,
    @SerialName("uptime_seconds") val uptimeSeconds: Double = 0.0
)
