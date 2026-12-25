package store.johnworld.famille.cooking

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CookingVocabularyTest {
    @Test
    fun `numbers are spelled the way the speech model writes them`() {
        assertEquals("un", CookingVocabulary.frenchNumber(1))
        assertEquals("seize", CookingVocabulary.frenchNumber(16))
        assertEquals("dix sept", CookingVocabulary.frenchNumber(17))
        assertEquals("vingt", CookingVocabulary.frenchNumber(20))
        assertEquals("vingt et un", CookingVocabulary.frenchNumber(21))
        assertEquals("vingt deux", CookingVocabulary.frenchNumber(22))
        assertEquals("quarante cinq", CookingVocabulary.frenchNumber(45))
        assertEquals("soixante", CookingVocabulary.frenchNumber(60))
    }

    @Test
    fun `a feminine noun takes une`() {
        assertEquals("une", CookingVocabulary.frenchNumber(1, feminine = true))
        assertEquals("vingt et une", CookingVocabulary.frenchNumber(21, feminine = true))
        assertEquals("deux", CookingVocabulary.frenchNumber(2, feminine = true))
    }

    @Test
    fun `every phrase is understood as its command, with or without the wake word`() {
        CookingVocabulary.phrases.forEach { phrase ->
            assertEquals(phrase.text, phrase.command, CookingCommandParser.parse(phrase.text).command)
            val withWake = CookingCommandParser.parse("gaston ${phrase.text}")
            assertTrue(phrase.text, withWake.wakeWord)
            assertEquals(phrase.text, phrase.command, withWake.command)
        }
    }

    @Test
    fun `a timer can be asked for every whole minute up to an hour`() {
        val byText = CookingVocabulary.phrases.associate { it.text to it.command }
        assertEquals(CookingCommand.StartTimer(60), byText["minuteur une minute"])
        assertEquals(CookingCommand.StartTimer(600), byText["minuteur dix minutes"])
        assertEquals(CookingCommand.StartTimer(1260), byText["un minuteur de vingt et une minutes"])
        assertEquals(CookingCommand.StartTimer(3600), byText["minuteur soixante minutes"])
        assertEquals(CookingCommand.StartTimer(45), byText["minuteur quarante cinq secondes"])
        assertEquals(CookingCommand.StartTimer(5400), byText["minuteur une heure et demie"])
        assertEquals(CookingCommand.StartTimer(null), byText["lance le minuteur"])
        assertEquals(CookingCommand.CancelTimers, byText["annule le minuteur"])
    }

    @Test
    fun `phrases are not repeated`() {
        val texts = CookingVocabulary.phrases.map { it.text }
        assertEquals(texts.size, texts.toSet().size)
    }

    @Test
    fun `the grammar is a JSON array holding the wake word alone, the phrases and the catch-all`() {
        val grammar = Json.parseToJsonElement(CookingVocabulary.grammarJson()).jsonArray.map { it.jsonPrimitive.content }
        assertTrue("gaston" in grammar)
        assertTrue("gaston suivante" in grammar)
        assertTrue("suivante" in grammar)
        assertTrue("gaston minuteur dix minutes" in grammar)
        assertTrue("[unk]" in grammar)
        assertEquals(grammar.size, grammar.toSet().size)
    }

    @Test
    fun `no phrase uses a word the speech model does not know`() {
        // Seen in the engine's own log on a phone: "Ignoring word missing in vocabulary: 'minuteurs'".
        assertTrue("minuteurs" !in CookingVocabulary.grammarJson())
    }
}
