package com.example.hermes.features.chat.voice

/** A reply split into its text and the audio files Hermes attached with `MEDIA:<path>` tags. */
data class AudioSplit(val text: String, val audioPaths: List<String>)

private val MEDIA_TAG = Regex("""MEDIA:([^\s)\]]+)""")
private val AUDIO_EXT = Regex("""\.(mp3|ogg|oga|wav|opus|flac|m4a|aac)$""", RegexOption.IGNORE_CASE)
private const val VOICE_MARKER = "[[audio_as_voice]]"

/** Takes audio `MEDIA:` tags out of [content]; other tags (images…) stay in the text. */
fun splitAudioMedia(content: String): AudioSplit {
    val paths = mutableListOf<String>()
    val text = MEDIA_TAG.replace(content) { match ->
        val path = match.groupValues[1]
        if (AUDIO_EXT.containsMatchIn(path)) {
            paths += path
            ""
        } else {
            match.value
        }
    }
    if (paths.isEmpty()) return AudioSplit(content, emptyList())
    return AudioSplit(text.replace(VOICE_MARKER, "").trim(), paths)
}

/** The words of a reply worth reading aloud: no markdown, code, links' URLs, media tags or thinking. */
fun speechText(content: String): String = content
    .replace(Regex("""<think>[\s\S]*?</think>"""), " ")
    .replace(Regex("""(^|\n)[ ]{0,3}```[\s\S]*?```"""), " ")
    .replace(Regex("""`[^`]+`"""), " ")
    .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
    .replace(Regex("""\*(.+?)\*"""), "$1")
    .replace(Regex("""__(.+?)__"""), "$1")
    .replace(Regex("""\b_(.+?)_\b"""), "$1")
    .replace(Regex("""(?m)^#{1,6}\s+"""), "")
    .replace(Regex("""\[([^\]]+)\]\([^)]+\)"""), "$1")
    .replace(MEDIA_TAG, " ")
    .replace(VOICE_MARKER, " ")
    .replace(Regex("""<[^>]+>"""), " ")
    .replace(Regex("""\s+"""), " ")
    .replace(Regex("""\s+([.,;:!?])"""), "$1")
    .trim()
