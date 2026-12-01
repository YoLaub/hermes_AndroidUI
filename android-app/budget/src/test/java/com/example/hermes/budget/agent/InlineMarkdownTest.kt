package com.example.hermes.budget.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** Mario writes simple Markdown (Telegram style): bold with * or **, inline code with backticks. */
class InlineMarkdownTest {
    private fun parse(text: String) = InlineMarkdown.parse(text)

    @Test
    fun plainTextIsOneSpan() {
        assertEquals(listOf(InlineMarkdown.Span("Bonjour", InlineMarkdown.Style.Plain)), parse("Bonjour"))
    }

    @Test
    fun singleAndDoubleStarsAreBold() {
        assertEquals(
            listOf(
                InlineMarkdown.Span("Dépense ", InlineMarkdown.Style.Plain),
                InlineMarkdown.Span("Test", InlineMarkdown.Style.Bold),
                InlineMarkdown.Span(" de ", InlineMarkdown.Style.Plain),
                InlineMarkdown.Span("12,34 €", InlineMarkdown.Style.Bold),
            ),
            parse("Dépense *Test* de **12,34 €**"),
        )
    }

    @Test
    fun backticksAreCode() {
        assertEquals(
            listOf(InlineMarkdown.Span("id : ", InlineMarkdown.Style.Plain), InlineMarkdown.Span("abc123", InlineMarkdown.Style.Code)),
            parse("id : `abc123`"),
        )
    }

    @Test
    fun anUnclosedMarkerStaysAsText() {
        assertEquals(listOf(InlineMarkdown.Span("3 * 4 = 12", InlineMarkdown.Style.Plain)), parse("3 * 4 = 12"))
        assertEquals(listOf(InlineMarkdown.Span("a `b", InlineMarkdown.Style.Plain)), parse("a `b"))
    }

    @Test
    fun aListDashIsKept() {
        assertEquals("- ", parse("- *x*").first().text)
    }
}
