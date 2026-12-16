package com.example.hermes.tdah.mission

import com.example.hermes.tdah.agent.InlineMarkdown
import com.example.hermes.tdah.agent.InlineMarkdown.Span
import com.example.hermes.tdah.agent.InlineMarkdown.Style
import com.example.hermes.tdah.mission.DocumentMarkdown.Block
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The mission document is Markdown written by the agent (#118): a few blocks, the rest kept as text. */
class DocumentMarkdownTest {
    private fun parse(text: String) = DocumentMarkdown.parse(text)
    private fun plain(text: String) = listOf(Span(text, Style.Plain))

    /** Every block's text, flattened, to check that nothing written is dropped. */
    private fun textOf(blocks: List<Block>): String = blocks.joinToString("\n") { block ->
        when (block) {
            is Block.Heading -> block.spans.joinToString("") { it.text }
            is Block.Paragraph -> block.spans.joinToString("") { it.text }
            is Block.Bullets -> block.items.joinToString("\n") { item -> item.joinToString("") { it.text } }
            is Block.Numbered -> block.items.joinToString("\n") { item -> item.spans.joinToString("") { it.text } }
            is Block.Code -> block.text
        }
    }

    @Test
    fun theDocumentSeenOnThePhoneIsAHeadingThenANumberedList() {
        assertEquals(
            listOf(
                Block.Heading(1, plain("Plan")),
                Block.Numbered(
                    listOf(
                        Block.Numbered.Item("1.", plain("Introduction")),
                        Block.Numbered.Item("2.", plain("Contexte")),
                        Block.Numbered.Item("3.", plain("Proposition")),
                    ),
                ),
            ),
            parse("# Plan\n\n1. Introduction\n2. Contexte\n3. Proposition"),
        )
    }

    @Test
    fun oneToThreeHashesAreHeadingLevels() {
        assertEquals(
            listOf(Block.Heading(1, plain("Un")), Block.Heading(2, plain("Deux")), Block.Heading(3, plain("Trois"))),
            parse("# Un\n## Deux\n### Trois"),
        )
    }

    @Test
    fun deeperOrUnspacedHashesStayAsText() {
        assertEquals(listOf(Block.Paragraph(plain("#### Quatre\n#Plan"))), parse("#### Quatre\n#Plan"))
    }

    @Test
    fun linesUpToABlankLineFormOneParagraph() {
        assertEquals(
            listOf(Block.Paragraph(plain("Première ligne\nseconde ligne")), Block.Paragraph(plain("Autre paragraphe"))),
            parse("Première ligne\nseconde ligne\n\n\n   \nAutre paragraphe\n"),
        )
    }

    @Test
    fun dashAndStarStartBulletItems() {
        assertEquals(listOf(Block.Bullets(listOf(plain("pain"), plain("lait"), plain("œufs")))), parse("- pain\n* lait\n  - œufs"))
    }

    @Test
    fun aListEndsAtAnyOtherLine() {
        assertEquals(
            listOf(Block.Bullets(listOf(plain("a"))), Block.Paragraph(plain("texte")), Block.Numbered(listOf(Block.Numbered.Item("4.", plain("b"))))),
            parse("- a\ntexte\n4. b"),
        )
    }

    @Test
    fun aBulletAndANumberedItemNextToEachOtherAreTwoLists() {
        assertEquals(
            listOf(Block.Bullets(listOf(plain("a"))), Block.Numbered(listOf(Block.Numbered.Item("1.", plain("b"))))),
            parse("- a\n1. b"),
        )
    }

    @Test
    fun inlineBoldReusesInlineMarkdown() {
        val line = "Dépense **12 €** et *Test*"
        assertEquals(listOf(Block.Paragraph(InlineMarkdown.parse(line))), parse(line))
        assertEquals(listOf(Block.Heading(2, InlineMarkdown.parse("Le **plan**"))), parse("## Le **plan**"))
        assertEquals(listOf(Block.Bullets(listOf(InlineMarkdown.parse("un *point*")))), parse("- un *point*"))
    }

    @Test
    fun aStarWithoutASpaceIsNotABullet() {
        assertEquals(listOf(Block.Paragraph(InlineMarkdown.parse("*gras* au début"))), parse("*gras* au début"))
    }

    @Test
    fun unsupportedMarkdownStaysAsTextAndNothingIsDropped() {
        val doc = """
            | A | B |
            |---|---|
            | 1 | 2 |

            Voir [le site](https://exemple.fr) et <b>ceci</b>.
            > citation
            ---
        """.trimIndent()
        val text = textOf(parse(doc))
        doc.lines().filter { it.isNotBlank() }.forEach { line -> assertTrue("missing: $line", text.contains(line.trim())) }
    }

    @Test
    fun linesBetweenFencesAreOneVerbatimCodeBlock() {
        assertEquals(
            listOf(Block.Code("# install deps\n\n- run it"), Block.Paragraph(plain("après"))),
            parse("```bash\n# install deps\n\n- run it\n```\naprès"),
        )
        assertEquals(listOf(Block.Code("a **b** `c`")), parse("```\na **b** `c`\n```"))
    }

    @Test
    fun anUnclosedFenceRunsToTheEnd() {
        assertEquals(listOf(Block.Paragraph(plain("avant")), Block.Code("x\n\n## y")), parse("avant\n```\nx\n\n## y"))
    }

    @Test
    fun aHashWithoutTextIsNotAnEmptyHeading() {
        assertEquals(listOf(Block.Paragraph(plain("# "))), parse("# "))
    }

    @Test
    fun emptyAndBlankDocumentsGiveNoBlock() {
        assertEquals(emptyList<Block>(), parse(""))
        assertEquals(emptyList<Block>(), parse(" \n\n\t\n"))
    }

    @Test
    fun windowsLineEndingsAreLines() {
        assertEquals(listOf(Block.Heading(1, plain("Plan")), Block.Bullets(listOf(plain("a")))), parse("# Plan\r\n\r\n- a\r\n"))
    }

    @Test
    fun aDocumentAtTheRelaysMaximumParsesFast() {
        val section = "## Partie\n\nUn paragraphe avec du **gras** et *un mot*, 3 * 4 = 12, un `code`.\n- point un\n- point deux\n1. étape\n\n"
        val doc = section.repeat(50_000 / section.length + 1).take(50_000)
        val stars = "**a *".repeat(10_000)
        val started = System.nanoTime()
        val blocks = parse(doc)
        val starBlocks = parse(stars)
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $millis ms", millis < 1_000)
        assertTrue(blocks.size > 1_000)
        assertEquals(stars, textOf(starBlocks))
    }
}
