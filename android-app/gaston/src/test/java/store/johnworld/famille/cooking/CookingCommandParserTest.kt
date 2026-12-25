package store.johnworld.famille.cooking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CookingCommandParserTest {
    private fun command(text: String) = CookingCommandParser.parse(text).command

    @Test
    fun `the wake word is heard with or without a command`() {
        assertTrue(CookingCommandParser.parse("gaston").wakeWord)
        assertTrue(CookingCommandParser.parse("Gaston, suivante").wakeWord)
        assertTrue(CookingCommandParser.parse("gas ton suivante").wakeWord)
        assertFalse(CookingCommandParser.parse("suivante").wakeWord)
        assertFalse(CookingCommandParser.parse("on passe à table").wakeWord)
    }

    @Test
    fun `a bare wake word carries no command`() {
        assertNull(command("gaston"))
    }

    @Test
    fun `navigation commands`() {
        assertEquals(CookingCommand.Next, command("gaston suivante"))
        assertEquals(CookingCommand.Next, command("gaston étape suivante"))
        assertEquals(CookingCommand.Next, command("Gaston, passe à la suite"))
        assertEquals(CookingCommand.Next, command("gaston continue"))
        assertEquals(CookingCommand.Previous, command("gaston précédente"))
        assertEquals(CookingCommand.Previous, command("gaston étape précédente"))
        assertEquals(CookingCommand.Previous, command("gaston retour"))
        assertEquals(CookingCommand.Repeat, command("gaston répète"))
        assertEquals(CookingCommand.Repeat, command("gaston répète s'il te plaît"))
        assertEquals(CookingCommand.Repeat, command("gaston encore"))
    }

    @Test
    fun `reading speed commands`() {
        assertEquals(CookingCommand.Slower, command("gaston moins vite"))
        assertEquals(CookingCommand.Slower, command("gaston plus lent"))
        assertEquals(CookingCommand.Slower, command("gaston ralentis"))
        assertEquals(CookingCommand.Faster, command("gaston plus vite"))
        assertEquals(CookingCommand.Faster, command("gaston accélère"))
    }

    @Test
    fun `silence and quit`() {
        assertEquals(CookingCommand.Silence, command("gaston silence"))
        assertEquals(CookingCommand.Silence, command("gaston tais-toi"))
        assertEquals(CookingCommand.Quit, command("gaston quitte"))
    }

    @Test
    fun `a timer with a spoken duration`() {
        assertEquals(CookingCommand.StartTimer(600), command("gaston minuteur dix minutes"))
        assertEquals(CookingCommand.StartTimer(600), command("gaston mets un minuteur de dix minutes"))
        assertEquals(CookingCommand.StartTimer(45), command("gaston minuteur quarante cinq secondes"))
        assertEquals(CookingCommand.StartTimer(1500), command("gaston minuteur vingt cinq minutes"))
        assertEquals(CookingCommand.StartTimer(3600), command("gaston minuteur une heure"))
        assertEquals(CookingCommand.StartTimer(5400), command("gaston minuteur une heure et demie"))
        assertEquals(CookingCommand.StartTimer(5400), command("gaston minuteur une heure trente"))
        assertEquals(CookingCommand.StartTimer(1800), command("gaston minuteur une demi-heure"))
        assertEquals(CookingCommand.StartTimer(900), command("gaston minuteur un quart d'heure"))
        assertEquals(CookingCommand.StartTimer(2700), command("gaston minuteur trois quarts d'heure"))
        assertEquals(CookingCommand.StartTimer(4200), command("gaston minuteur soixante dix minutes"))
        assertEquals(CookingCommand.StartTimer(5400), command("gaston minuteur quatre vingt dix minutes"))
        assertEquals(CookingCommand.StartTimer(600), command("gaston chrono 10 minutes"))
        assertEquals(CookingCommand.StartTimer(5400), command("gaston minuteur 1h30"))
    }

    @Test
    fun `a timer with no duration asks for the one written in the step`() {
        assertEquals(CookingCommand.StartTimer(null), command("gaston lance le minuteur"))
        assertEquals(CookingCommand.StartTimer(null), command("gaston un minuteur"))
    }

    @Test
    fun `an absurd duration is not understood rather than guessed`() {
        assertNull(command("gaston minuteur quatre vingt dix heures"))
    }

    @Test
    fun `cancelling timers`() {
        assertEquals(CookingCommand.CancelTimers, command("gaston annule le minuteur"))
        assertEquals(CookingCommand.CancelTimers, command("gaston arrête les minuteurs"))
    }

    @Test
    fun `accents punctuation and case do not matter`() {
        assertEquals(CookingCommand.Next, command("GASTON, SUIVANTE !"))
        assertEquals(CookingCommand.Repeat, command("Gaston… répète."))
    }

    @Test
    fun `two commands in one sentence are ambiguous and run nothing`() {
        assertNull(command("gaston suivante précédente"))
        assertNull(command("gaston plus vite plus lent"))
    }

    @Test
    fun `everyday kitchen sentences are not commands`() {
        assertNull(command("gaston ferme la porte"))
        assertNull(command("gaston coupe les oignons"))
    }

    @Test
    fun `words that merely contain a command are not commands`() {
        assertNull(command("gaston passeport"))
        assertNull(command("gaston continuer"))
    }
}
