package com.example.hermes.atelier.data

import java.net.URI

/** Where the app talks to: the relay, with the token that opens /api/story only. */
data class Connection(val relayUrl: String, val token: String)

/** The setup form as typed, or null if it cannot be used. Plain http is for the phone itself (tests over USB). */
fun connectionFrom(url: String, token: String): Connection? {
    val cleanUrl = url.trim().trimEnd('/')
    val uri = runCatching { URI(cleanUrl) }.getOrNull() ?: return null
    val host = uri.host.orEmpty()
    val allowed = host.isNotBlank() && (uri.scheme == "https" || (uri.scheme == "http" && host == "localhost"))
    val cleanToken = token.trim()
    if (!allowed || cleanToken.isEmpty() || cleanToken.any { it.isWhitespace() }) return null
    return Connection(cleanUrl, cleanToken)
}
