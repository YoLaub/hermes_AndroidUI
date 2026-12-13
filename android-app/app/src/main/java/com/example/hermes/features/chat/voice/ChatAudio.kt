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

/**
 * Cuts speech text into pieces synthesized one after another, so the voice starts
 * after the first sentence instead of after the whole reply. The first piece is a
 * single sentence; the next ones group sentences up to [maxChars].
 */
fun speechChunks(text: String, maxChars: Int = 300, firstAlone: Boolean = true): List<String> {
    val pieces = text.trim().split(Regex("""(?<=[.!?…])\s+"""))
        .filter { it.isNotBlank() }
        .flatMap { sentence -> if (sentence.length <= maxChars) listOf(sentence) else splitWords(sentence, maxChars) }
    if (pieces.isEmpty()) return emptyList()
    val chunks = if (firstAlone) mutableListOf(pieces.first()) else mutableListOf()
    var current = ""
    for (piece in if (firstAlone) pieces.drop(1) else pieces) {
        current = when {
            current.isEmpty() -> piece
            current.length + 1 + piece.length <= maxChars -> "$current $piece"
            else -> { chunks += current; piece }
        }
    }
    if (current.isNotEmpty()) chunks += current
    return chunks
}

private fun splitWords(sentence: String, maxChars: Int): List<String> {
    val out = mutableListOf<String>()
    var current = ""
    for (word in sentence.split(Regex("""\s+"""))) {
        current = when {
            current.isEmpty() -> word
            current.length + 1 + word.length <= maxChars -> "$current $word"
            else -> { out += current; word }
        }
    }
    if (current.isNotEmpty()) out += current
    return out
}

/**
 * Turns a reply that is still being written into speech pieces as soon as their
 * sentences are complete, so the voice starts while the agent keeps writing.
 * [feed] and [finish] take the whole text written so far.
 */
class SpeechStream(
    private val maxChars: Int = 300,
    private val minLater: Int = 120,
    private val minFirst: Int = 20,
) {
    private var consumed = 0
    private var started = false
    private var pending = ""

    fun feed(raw: String): List<String> {
        val end = safeEnd(raw)
        if (end <= consumed) return emptyList()
        take(raw.substring(consumed, end))
        consumed = end
        return when {
            pending.isBlank() -> emptyList()
            !started -> emit(firstAlone = true)
            pending.length >= minLater -> emit(firstAlone = false)
            else -> emptyList()
        }
    }

    fun finish(raw: String): List<String> {
        if (raw.length > consumed) take(raw.substring(consumed))
        consumed = raw.length
        return if (pending.isBlank()) emptyList() else emit(firstAlone = !started)
    }

    private fun take(segment: String) {
        val clean = speechText(segment.replace(CODE_BLOCK, " "))
        if (clean.isNotEmpty()) pending = if (pending.isEmpty()) clean else "$pending $clean"
    }

    private fun emit(firstAlone: Boolean): List<String> {
        val out = speechChunks(pending, maxChars, firstAlone)
        pending = ""
        started = true
        return out
    }

    /**
     * End of the last complete sentence that is outside an open thinking or code block.
     * Before the voice starts, a comma also ends the opening once it is [minFirst] long,
     * so the first words are spoken without waiting for the full stop.
     */
    private fun safeEnd(raw: String): Int {
        var limit = raw.length
        val think = raw.lastIndexOf("<think>")
        if (think >= 0 && raw.indexOf("</think>", think) < 0) limit = think
        val fences = FENCE.findAll(raw).map { it.range.first }.toList()
        var best = consumed
        for (m in (if (started) BOUNDARY else FIRST_BOUNDARY).findAll(raw, consumed)) {
            val end = m.range.last + 1
            if (end > limit) break
            // Outside a code block when an even number of fences opened before this point.
            if (fences.count { it < end } % 2 != 0) continue
            if (m.value.startsWith(",") && cleanLength(raw.substring(consumed, end)) < minFirst) continue
            best = end
        }
        return best
    }

    private fun cleanLength(segment: String) = speechText(segment.replace(CODE_BLOCK, " ")).length

    private companion object {
        val BOUNDARY = Regex("""[.!?…:]\s|\n""")
        val FIRST_BOUNDARY = Regex("""[.!?…:,]\s|\n""")
        val FENCE = Regex("```")
        val CODE_BLOCK = Regex("""```[\s\S]*?```""")
    }
}
