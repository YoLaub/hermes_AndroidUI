package com.example.hermes.atelier

import com.example.hermes.atelier.data.Advice
import com.example.hermes.atelier.data.Scene
import com.example.hermes.atelier.data.Story
import com.example.hermes.atelier.data.StoryApi
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsTest {
    @Test fun `a day is said on the phone's clock`() {
        assertEquals("25 décembre", dayOf("2026-12-24T23:30:00.000000+00:00", java.time.ZoneId.of("Europe/Paris")))
        assertEquals("", dayOf("bientôt"))
    }

    @Test fun `each format has its French name`() {
        assertEquals("Nouvelle", formatName("short_story"))
        assertEquals("Format à trouver", formatName(null))
    }

    @Test fun `trouble is said plainly, without a code`() {
        assertEquals("Pas de réseau. Réessaie quand il revient.", troubleText(UnknownHostException()))
        assertEquals("L'histoire a changé depuis : je ne peux plus annuler.", troubleText(StoryApi.Refused("STORY_UNDO_REFUSED", 409)))
        for (code in listOf("STORY_BUSY", "STORY_NOT_FOUND", "STORY_UNAVAILABLE", "HTTP_502", "other"))
            assertFalse(troubleText(StoryApi.Refused(code, 500)).contains("_"))
    }

    @Test fun `the first size is the agent's, for the form it speaks of`() {
        val advice = Advice("film", second = "game", size = 30, sizeSecond = null)
        assertEquals(30, firstSize("film", advice))
        assertEquals(firstSize("game", null), firstSize("game", advice))
        assertTrue(firstSize("short_story", null) < firstSize("novel", null))
    }

    @Test fun `a size moves by one, then by five`() {
        assertEquals(6, nextSize(5, 1)); assertEquals(1, nextSize(1, -1))
        assertEquals(25, nextSize(20, 1)); assertEquals(20, nextSize(23, -1)); assertEquals(19, nextSize(20, -1))
        assertEquals(300, nextSize(300, 1))
    }

    @Test fun `only a game says what the player does`() {
        assertEquals(Detail.entries.toList(), detailsFor("game"))
        assertEquals(Detail.entries - Detail.Play, detailsFor("film"))
    }

    @Test fun `the opening of a scene comes first, for every form`() {
        for (format in listOf("game", "film", "novel")) assertEquals(listOf("opening", "trigger", "shifts"), detailsFor(format).take(3).map { it.key })
        val scene = Detail.entries.fold(Scene(title = "S")) { made, box -> box.into(made, box.key) }
        Detail.entries.forEach { assertEquals(it.key, it.of(scene)) }
    }

    @Test fun `only a game asks for a game tool`() {
        assertEquals(listOf("unity", "godot", "web", "twine", "document"), supportsFor("game").map { it.first })
        assertEquals(listOf("document", "web"), supportsFor("film").map { it.first })
    }

    @Test fun `a fourth active story is announced, not forbidden`() {
        val three = List(3) { Story("$it", "x", state = "active") }
        assertTrue(tooMany(three))
        assertFalse(tooMany(three.drop(1) + Story("p", "x", state = "paused")))
    }

    @Test fun `sixteen stories in a row have sixteen marks`() {
        assertEquals(16, (0..15).map(::markOf).toSet().size)
        for (i in 0..15) assertNotEquals(markOf(i).colour, markOf(i + 1).colour)
        assertEquals(markOf(0), markOf(16))
        assertEquals("L", initialOf("le répondeur"))
        assertEquals("À", initialOf("« à chaque gare »"))
        assertEquals("?", initialOf("…"))
    }

    @Test fun `applying a change says what was left alone`() {
        assertEquals("Changement abandonné.", appliedText(0, 0))
        assertEquals("1 changement appliqué.", appliedText(1, 0))
        assertEquals("2 changements appliqués. 1 laissé : retouché depuis.", appliedText(3, 1))
    }
}
