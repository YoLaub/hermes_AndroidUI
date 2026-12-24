package store.johnworld.famille.cooking

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceCommandGateTest {
    private val gate = VoiceCommandGate(armedForMillis = 8_000)

    @Test
    fun `a command without the wake word is ignored`() {
        assertEquals(GateResult.Ignored, gate.accept("suivante", 0))
        assertEquals(GateResult.Ignored, gate.accept("on mange bientôt", 1_000))
    }

    @Test
    fun `wake word and command in one sentence runs the command`() {
        assertEquals(GateResult.Run(CookingCommand.Next), gate.accept("gaston suivante", 0))
    }

    @Test
    fun `the wake word alone listens for the command that follows`() {
        assertEquals(GateResult.Listening, gate.accept("gaston", 0))
        assertEquals(GateResult.Run(CookingCommand.Repeat), gate.accept("répète", 3_000))
    }

    @Test
    fun `the window closes after one command`() {
        gate.accept("gaston", 0)
        gate.accept("répète", 1_000)
        assertEquals(GateResult.Ignored, gate.accept("répète", 2_000))
    }

    @Test
    fun `the window closes after its duration`() {
        gate.accept("gaston", 0)
        assertEquals(GateResult.Ignored, gate.accept("suivante", 8_001))
    }

    @Test
    fun `talking that is not a command keeps the window open until it runs out`() {
        gate.accept("gaston", 0)
        assertEquals(GateResult.Ignored, gate.accept("tu peux me donner le sel", 2_000))
        assertEquals(GateResult.Run(CookingCommand.Next), gate.accept("suivante", 5_000))
    }

    @Test
    fun `the wake word followed by words that are no command says it did not understand`() {
        assertEquals(GateResult.NotUnderstood, gate.accept("gaston fais sauter les crêpes", 0))
        // and keeps listening for a corrected command
        assertEquals(GateResult.Run(CookingCommand.Next), gate.accept("suivante", 2_000))
    }

    @Test
    fun `an ambiguous command is not run`() {
        assertEquals(GateResult.NotUnderstood, gate.accept("gaston suivante précédente", 0))
    }

    @Test
    fun `a timer asked while armed keeps its spoken duration`() {
        gate.accept("gaston", 0)
        assertEquals(GateResult.Run(CookingCommand.StartTimer(300)), gate.accept("minuteur cinq minutes", 2_000))
    }

    @Test
    fun `a wake word reported by the engine counts even when the text does not hold it`() {
        assertEquals(GateResult.Run(CookingCommand.Next), gate.accept("suivante", 0, wakeHeard = true))
    }

    @Test
    fun `the engine hearing only the wake word listens for the command that follows`() {
        assertEquals(GateResult.Listening, gate.accept("", 0, wakeHeard = true))
        assertEquals(GateResult.Run(CookingCommand.Repeat), gate.accept("répète", 2_000))
    }

    @Test
    fun `without the engine's wake word or the text's, nothing runs`() {
        assertEquals(GateResult.Ignored, gate.accept("suivante", 0, wakeHeard = false))
    }
}
