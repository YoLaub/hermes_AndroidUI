package com.example.hermes.atelier

import com.example.hermes.atelier.data.StoryApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SheetsTest {
    private val game = SheetKind.entries

    @Test fun `a game has five kinds of sheets, the other forms two`() {
        assertEquals(listOf("rules", "place", "character", "enemy", "boss"), game.map { it.key })
        assertEquals(game, game.filter { it.shownIn("game", made = 0) })
        assertEquals(listOf("place", "character"), game.filter { it.shownIn("film", made = 0) }.map { it.key })
        assertEquals(true, SheetKind.Boss.shownIn("film", made = 1)) // made before the form changed
    }

    @Test fun `the needed boxes are those the relay counts`() {
        fun needed(kind: SheetKind) = kind.boxes.filter { it.neededFor("game") }.map { it.key }
        assertEquals(listOf("death", "kept", "harder", "runs", "win", "controls", "limits"), needed(SheetKind.Rules))
        assertEquals(listOf("look", "size", "moves", "behaviour", "attacks", "hurt"), needed(SheetKind.Enemy))
        assertEquals(needed(SheetKind.Enemy) + listOf("lair", "phases"), needed(SheetKind.Boss))
    }

    @Test fun `what a place does to the player is asked in a game only`() {
        fun keys(format: String, filled: Set<String> = emptySet()) = SheetKind.Place.boxesFor(format, filled).map { it.key }
        assertEquals(true, "effect" in keys("game"))
        assertEquals(false, "effect" in keys("film"))
        assertEquals(true, "effect" in keys("film", setOf("effect")))
    }

    @Test fun `who a scene names can be character, enemy or boss`() {
        assertEquals(listOf(SheetKind.Enemy, SheetKind.Boss), SheetKind.Character.turnsInto("game"))
        assertEquals(listOf(SheetKind.Character, SheetKind.Enemy), SheetKind.Boss.turnsInto("game"))
        assertEquals(emptyList<SheetKind>(), SheetKind.Character.turnsInto("film"))
        assertEquals(emptyList<SheetKind>(), SheetKind.Place.turnsInto("game"))
        assertEquals("character", SheetKind.Boss.namesKey)
        assertEquals("place", SheetKind.Place.namesKey)
        assertNull(SheetKind.Rules.namesKey)
    }

    @Test fun `a notebook of a game is read`() {
        val book = StoryApi.json.decodeFromString(
            com.example.hermes.atelier.data.Notebook.serializer(), javaClass.getResource("/game_sheets.json")!!.readText(),
        )
        assertEquals(listOf("rules", "character"), book.sheets.map { it.kind })
        assertEquals("boss", book.proposals.single().sheet!!.kind)
        assertEquals(SheetKind.Rules, SheetKind.of(book.progress!!.sheetsLeft.first().sheetKind))
    }
}
