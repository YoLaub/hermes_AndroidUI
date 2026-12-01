package com.example.hermes.budget.data

import java.net.URI

/** Where the app talks to: the WebUI (chat with Mario) and the relay (budget data, with the budget token). */
data class Connection(val webuiUrl: String, val relayUrl: String, val password: String, val budgetToken: String?)

/**
 * The setup form as typed. Addresses must be https with a host and are trimmed of spaces and trailing slashes; the
 * password is kept exactly as typed. The budget token may stay empty at first: the Agent tab only needs the WebUI.
 */
data class ConnectionForm(val webuiUrl: String, val relayUrl: String, val password: String, val budgetToken: String) {
    enum class Field { WebUi, Relay, Password }

    fun errors(): Set<Field> = buildSet {
        if (normalized(webuiUrl) == null) add(Field.WebUi)
        if (normalized(relayUrl) == null) add(Field.Relay)
        if (password.isEmpty()) add(Field.Password)
    }

    fun validate(): Result<Connection> {
        val errors = errors()
        if (errors.isNotEmpty()) return Result.failure(IllegalArgumentException("invalid fields: $errors"))
        return Result.success(
            Connection(normalized(webuiUrl)!!, normalized(relayUrl)!!, password, budgetToken.trim().ifEmpty { null })
        )
    }

    private fun normalized(raw: String): String? {
        val url = raw.trim().trimEnd('/')
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host.isNullOrBlank()) return null
        return url
    }
}
