package com.example.hermes.features.chat.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatAudioTest {
    @Test
    fun `an audio MEDIA tag becomes a player and leaves the text`() {
        val split = splitAudioMedia("Voici.\nMEDIA:/home/h/.hermes/profiles/john/audio_cache/tts_1.mp3")
        assertEquals("Voici.", split.text)
        assertEquals(listOf("/home/h/.hermes/profiles/john/audio_cache/tts_1.mp3"), split.audioPaths)
    }

    @Test
    fun `every audio extension Hermes produces is recognised`() {
        for (ext in listOf("mp3", "ogg", "wav", "opus", "flac", "m4a")) {
            assertEquals(listOf("/a/b.$ext"), splitAudioMedia("MEDIA:/a/b.$ext").audioPaths)
        }
        assertEquals(listOf("/a/B.MP3"), splitAudioMedia("MEDIA:/a/B.MP3").audioPaths)
    }

    @Test
    fun `the voice marker Hermes adds before the tag is dropped`() {
        val split = splitAudioMedia("Ok\n[[audio_as_voice]]\nMEDIA:/a/b.ogg")
        assertEquals("Ok", split.text)
        assertEquals(listOf("/a/b.ogg"), split.audioPaths)
    }

    @Test
    fun `a non audio MEDIA tag stays in the text`() {
        val split = splitAudioMedia("Capture : MEDIA:/tmp/shot.png")
        assertEquals("Capture : MEDIA:/tmp/shot.png", split.text)
        assertEquals(emptyList<String>(), split.audioPaths)
    }

    @Test
    fun `a tag inside brackets or parentheses stops at the bracket`() {
        assertEquals(listOf("/a/b.mp3"), splitAudioMedia("(MEDIA:/a/b.mp3)").audioPaths)
    }

    @Test
    fun `text without tags is unchanged`() {
        assertEquals(AudioSplit("Bonjour", emptyList()), splitAudioMedia("Bonjour"))
    }

    @Test
    fun `speech text drops markdown, code and media tags`() {
        val reply = "## Titre\nC'est **important** et _utile_.\n```kotlin\nval x = 1\n```\nVoir `code` et [le lien](https://x.y).\nMEDIA:/a/b.png"
        assertEquals("Titre C'est important et utile. Voir et le lien.", speechText(reply))
    }

    @Test
    fun `speech text removes think blocks`() {
        assertEquals("Réponse", speechText("<think>je réfléchis</think>Réponse"))
    }
}

class SpeechChunksTest {
    private val long = (1..30).joinToString(" ") { "Phrase numéro $it du compte rendu de John." }

    @Test
    fun `a short reply is one chunk`() {
        assertEquals(listOf("Bonjour Yoann."), speechChunks("Bonjour Yoann."))
    }

    @Test
    fun `the first chunk is a single sentence so the voice starts fast`() {
        assertEquals("Phrase numéro 1 du compte rendu de John.", speechChunks(long).first())
    }

    @Test
    fun `chunks cut between sentences and stay under the limit`() {
        val chunks = speechChunks(long, maxChars = 200)
        assertTrue(chunks.size > 2)
        assertTrue(chunks.all { it.length <= 200 })
        assertTrue(chunks.all { it.endsWith(".") })
    }

    @Test
    fun `no word is lost or reordered`() {
        assertEquals(long, speechChunks(long, maxChars = 120).joinToString(" "))
    }

    @Test
    fun `a sentence longer than the limit is cut between words`() {
        val run = (1..80).joinToString(" ") { "mot$it" }
        val chunks = speechChunks(run, maxChars = 100)
        assertTrue(chunks.all { it.length <= 100 })
        assertEquals(run, chunks.joinToString(" "))
    }

    @Test
    fun `question and exclamation marks end sentences too`() {
        assertEquals(listOf("Tu viens ?", "Oui ! Super."), speechChunks("Tu viens ? Oui ! Super.", maxChars = 15))
    }

    @Test
    fun `blank text has no chunk`() {
        assertEquals(emptyList<String>(), speechChunks("   "))
    }
}
