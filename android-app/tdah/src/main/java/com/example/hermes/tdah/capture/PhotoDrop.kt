package com.example.hermes.tdah.capture

import com.example.hermes.features.chat.stripAttachmentSuffix

/**
 * A photo drop (issue #61, spec §12.2). The relay keeps the file and gives its file_ref; the same image goes with the
 * chat turn for the agent to look at, and the message names the file_ref on a line of its own, which the agent copies
 * into the capture (SOUL.md). The person sees « Photo déposée » and their words, never the ref.
 */
object PhotoDrop {
    const val SHOWN = "Photo déposée"
    const val WRONG_TYPE = "Format non pris en charge : JPEG, PNG ou WebP."
    const val TOO_BIG = "Photo trop lourde (10 Mo au plus)."
    const val UNREADABLE = "Photo illisible."
    const val SENDING = "Photo envoyée à l’agent. Il la lit."
    const val BUSY = "L’agent répond encore. Renvoie la photo dans un instant."
    const val NOT_SENT = "Photo pas envoyée. Réessaie quand la connexion revient."
    const val NEEDS_NETWORK = "La photo demande une connexion : elle n’est pas gardée sur le téléphone."
    const val MAX_BYTES: Long = 10L * 1024 * 1024
    private val ACCEPTED = setOf("image/jpeg", "image/png", "image/webp")
    private val MARKER = Regex("""\n\n\[Photo TDAH : file_ref=[^\]]*]\s*$""")

    fun message(note: String, fileRef: String): String =
        "${note.trim().ifEmpty { SHOWN }}\n\n[Photo TDAH : file_ref=$fileRef]"

    fun shown(message: String): String {
        val text = stripAttachmentSuffix(message)
        val marker = MARKER.find(text) ?: return text
        val note = text.substring(0, marker.range.first).trim()
        return if (note.isEmpty() || note == SHOWN) SHOWN else "$SHOWN · $note"
    }

    /** Why the picked file cannot be sent, or null when it can. */
    fun refusal(mime: String?, size: Long): String? = when {
        mime?.lowercase() !in ACCEPTED -> WRONG_TYPE
        size <= 0 -> UNREADABLE
        size > MAX_BYTES -> TOO_BIG
        else -> null
    }
}
