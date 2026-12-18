package com.example.hermes.tdah.mission

import com.example.hermes.tdah.agent.InlineMarkdown
import com.example.hermes.tdah.agent.InlineMarkdown.Span

/**
 * The basic Markdown of a mission document (#118): headings `#` to `###`, bullet lists (`-`, `*`), numbered lists
 * (`1.`), paragraphs separated by blank lines, and ``` fenced code kept verbatim (an unclosed fence runs to the end).
 * Inline styles come from [InlineMarkdown]. Anything else (tables, links, HTML, quotes) stays as paragraph text, as
 * written: nothing is dropped.
 */
object DocumentMarkdown {
    sealed interface Block {
        data class Heading(val level: Int, val spans: List<Span>) : Block
        data class Paragraph(val spans: List<Span>) : Block
        /** The lines between ``` fences, verbatim: no block nor inline parsing. */
        data class Code(val text: String) : Block
        data class Bullets(val items: List<List<Span>>) : Block
        data class Numbered(val items: List<Item>) : Block {
            /** [number] as written, such as "3.". */
            data class Item(val number: String, val spans: List<Span>)
        }
    }

    private val heading = Regex("^(#{1,3})[ \t]+(.*\\S.*)$")
    private val bullet = Regex("^[ \t]*[-*][ \t]+(.*)$")
    private val numbered = Regex("^[ \t]*(\\d{1,9}\\.)[ \t]+(.*)$")

    fun parse(text: String): List<Block> {
        val blocks = mutableListOf<Block>()
        val paragraph = mutableListOf<String>()
        val bullets = mutableListOf<List<Span>>()
        val numbers = mutableListOf<Block.Numbered.Item>()
        var code: MutableList<String>? = null
        fun flush() {
            if (paragraph.isNotEmpty()) blocks += Block.Paragraph(InlineMarkdown.parse(paragraph.joinToString("\n")))
            if (bullets.isNotEmpty()) blocks += Block.Bullets(bullets.toList())
            if (numbers.isNotEmpty()) blocks += Block.Numbered(numbers.toList())
            paragraph.clear(); bullets.clear(); numbers.clear()
        }
        for (raw in text.lineSequence()) {
            val line = raw.removeSuffix("\r")
            val fence = line.trimStart().startsWith("```")
            val open = code
            if (open != null) {
                if (fence) { blocks += Block.Code(open.joinToString("\n")); code = null } else open += line
                continue
            }
            if (fence) { flush(); code = mutableListOf(); continue }
            if (line.isBlank()) { flush(); continue }
            val h = heading.matchEntire(line)
            val b = if (h == null) bullet.matchEntire(line) else null
            val n = if (h == null && b == null) numbered.matchEntire(line) else null
            when {
                h != null -> {
                    flush()
                    blocks += Block.Heading(h.groupValues[1].length, InlineMarkdown.parse(h.groupValues[2].trimEnd()))
                }
                b != null -> {
                    if (bullets.isEmpty()) flush()
                    bullets += InlineMarkdown.parse(b.groupValues[1])
                }
                n != null -> {
                    if (numbers.isEmpty()) flush()
                    numbers += Block.Numbered.Item(n.groupValues[1], InlineMarkdown.parse(n.groupValues[2]))
                }
                else -> {
                    if (paragraph.isEmpty()) flush()
                    paragraph += line
                }
            }
        }
        flush()
        code?.let { blocks += Block.Code(it.joinToString("\n")) }
        return blocks
    }
}
