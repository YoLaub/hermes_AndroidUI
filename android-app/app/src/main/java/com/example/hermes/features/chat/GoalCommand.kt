package com.example.hermes.features.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// /goal is a WebUI command, not a chat message: the app sends it to /api/goal, as the browser does.

private val GOAL_COMMAND = Regex("""^/goal(?:\s+([\s\S]*))?$""", RegexOption.IGNORE_CASE)

/** The arguments of a "/goal" command ("" for a bare "/goal"), or null when the text is not one. */
fun goalCommandArgs(text: String): String? =
    GOAL_COMMAND.matchEntire(text.trim())?.let { it.groupValues[1].trim() }

private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** What the user reads when /api/goal refuses: the server's own message when its body carries one. */
fun goalFailureText(raw: String?): String {
    if (raw.isNullOrBlank()) return "Échec de la commande /goal"
    val body = raw.substringAfter(": ", "").trim()
    val message = runCatching {
        lenientJson.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.content
    }.getOrNull()
    return message?.takeIf { it.isNotBlank() } ?: raw
}

/** The goal's next turn waits behind the messages the user already queued: the user always goes first. */
fun List<QueuedMessage>.withGoalContinuation(prompt: String): List<QueuedMessage> =
    if (prompt.isBlank()) this else this + QueuedMessage(prompt, emptyList())
