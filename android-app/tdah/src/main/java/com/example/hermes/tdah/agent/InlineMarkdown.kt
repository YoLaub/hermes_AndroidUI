package com.example.hermes.tdah.agent

/**
 * The inline Markdown the agent writes (Telegram style): **bold** or *bold*, and `code`. A marker without its closing
 * pair, or a star followed by a space (as in "3 * 4"), stays as text. Lines, lists and links are left as written.
 */
object InlineMarkdown {
    enum class Style { Plain, Bold, Code }

    data class Span(val text: String, val style: Style)

    fun parse(text: String): List<Span> {
        val spans = mutableListOf<Span>()
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) spans += Span(plain.toString(), Style.Plain)
            plain.clear()
        }
        var i = 0
        while (i < text.length) {
            val marker = when {
                text.startsWith("`", i) -> "`"
                text.startsWith("**", i) -> "**"
                text.startsWith("*", i) -> "*"
                else -> null
            }
            val close = marker?.let { closing(text, i, it) }
            if (marker == null || close == null) {
                plain.append(text[i])
                i++
                continue
            }
            flush()
            spans += Span(text.substring(i + marker.length, close), if (marker == "`") Style.Code else Style.Bold)
            i = close + marker.length
        }
        flush()
        return spans
    }

    /** Index of the closing marker, or null when the marker does not open a span here. */
    private fun closing(text: String, open: Int, marker: String): Int? {
        val start = open + marker.length
        if (start >= text.length || (marker != "`" && text[start].isWhitespace())) return null
        val end = text.indexOf(marker, start)
        if (end <= start) return null
        if (marker != "`" && text[end - 1].isWhitespace()) return null
        if (text.substring(start, end).contains('\n')) return null
        return end
    }
}
