package com.example.hermes.features.chat.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechStreamTest {
    @Test
    fun `nothing is spoken before the first sentence ends`() {
        val s = SpeechStream()
        assertEquals(emptyList<String>(), s.feed("Bonjour Yo"))
        assertEquals(emptyList<String>(), s.feed("Bonjour Yoann."))
    }

    @Test
    fun `the first sentence is spoken as soon as the next one starts`() {
        val s = SpeechStream()
        assertEquals(listOf("Bonjour Yoann."), s.feed("Bonjour Yoann. Voici"))
    }

    @Test
    fun `the voice starts at a comma once the opening is long enough`() {
        val s = SpeechStream()
        assertEquals(listOf("Alors voici ce que j'ai trouvé,"), s.feed("Alors voici ce que j'ai trouvé, en"))
    }

    @Test
    fun `a short opening before a comma waits for more`() {
        val s = SpeechStream()
        assertEquals(emptyList<String>(), s.feed("Oui, je"))
        assertEquals(listOf("Oui, je regarde ça tout de suite."), s.feed("Oui, je regarde ça tout de suite. Puis"))
    }

    @Test
    fun `commas do not cut once the voice has started`() {
        val s = SpeechStream(minLater = 10)
        s.feed("Bonjour. Une")
        assertEquals(emptyList<String>(), s.feed("Bonjour. Une longue phrase avec une virgule, puis"))
    }

    @Test
    fun `later sentences are grouped before being spoken`() {
        val s = SpeechStream(minLater = 60)
        s.feed("Bonjour. Une")
        assertEquals(emptyList<String>(), s.feed("Bonjour. Une phrase courte. Encore"))
        val out = s.feed("Bonjour. Une phrase courte. Encore une phrase pour dépasser le seuil voulu. Fin")
        assertEquals(listOf("Une phrase courte. Encore une phrase pour dépasser le seuil voulu."), out)
    }

    @Test
    fun `finishing speaks what is left`() {
        val s = SpeechStream()
        s.feed("Bonjour. Une")
        assertEquals(listOf("Une phrase sans point final"), s.finish("Bonjour. Une phrase sans point final"))
    }

    @Test
    fun `every word is spoken once and in order`() {
        val text = (1..40).joinToString(" ") { "Phrase $it du compte rendu." }
        val s = SpeechStream(maxChars = 150, minLater = 80)
        val spoken = mutableListOf<String>()
        for (end in 1..text.length) spoken += s.feed(text.substring(0, end))
        spoken += s.finish(text)
        assertEquals(text, spoken.joinToString(" "))
        assertTrue(spoken.all { it.length <= 150 })
    }

    @Test
    fun `an open thinking block is not read`() {
        val s = SpeechStream()
        assertEquals(emptyList<String>(), s.feed("<think>Je réfléchis. Encore"))
        assertEquals(listOf("Réponse."), s.feed("<think>Je réfléchis. Encore.</think>Réponse. Suite"))
    }

    @Test
    fun `code is skipped even while the block is still open`() {
        val s = SpeechStream()
        assertEquals(listOf("Voici le code."), s.feed("Voici le code. ```kotlin\nval x = 1. y"))
        assertEquals(emptyList<String>(), s.feed("Voici le code. ```kotlin\nval x = 1. y = 2.\n"))
        val tail = s.finish("Voici le code. ```kotlin\nval x = 1. y = 2.\n```\nC'est tout.")
        assertEquals(listOf("C'est tout."), tail)
    }

    @Test
    fun `markdown is cleaned`() {
        val s = SpeechStream()
        assertEquals(listOf("Titre important."), s.feed("## Titre **important**. Suite"))
    }

    @Test
    fun `blank replies say nothing`() {
        assertEquals(emptyList<String>(), SpeechStream().finish("   "))
    }
}
