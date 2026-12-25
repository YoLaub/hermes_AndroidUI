package store.johnworld.famille.cooking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import store.johnworld.famille.relay.Ingredient
import store.johnworld.famille.relay.StepDetail
import store.johnworld.famille.relay.TechnicalSheet

class CookingStateTest {
    private val recipe = CookingRecipe(
        title = "Pâtes bolognaise",
        portions = 4,
        ingredients = listOf("400 g pâtes", "400 g bœuf haché"),
        equipment = listOf("poêle", "grande casserole"),
        steps = listOf(
            "Émincez l'oignon.",
            "Ajoutez le bœuf et laissez cuire 8 minutes.",
            "Servez.",
        ),
    )

    private fun start() = CookingState(recipe)

    private fun CookingState.say(command: CookingCommand, now: Long = 0L) = handle(command, now)

    @Test
    fun `starts in the preparation phase`() {
        val state = start()
        assertEquals(CookingPhase.Preparation, state.phase)
        assertEquals("Préparation", state.counter)
        assertNull(state.currentStep)
    }

    @Test
    fun `next walks through the steps then ends`() {
        var out = start().say(CookingCommand.Next)
        assertEquals(CookingPhase.Step(1), out.state.phase)
        assertEquals("Étape 1. Émincez l'oignon.", out.speech)
        assertEquals("Étape 1 sur 3", out.state.counter)

        out = out.state.say(CookingCommand.Next)
        out = out.state.say(CookingCommand.Next)
        assertEquals(CookingPhase.Step(3), out.state.phase)

        out = out.state.say(CookingCommand.Next)
        assertEquals(CookingPhase.Done, out.state.phase)
        assertEquals("Bon appétit !", out.speech)
        assertEquals("Terminé", out.state.counter)

        out = out.state.say(CookingCommand.Next)
        assertEquals(CookingPhase.Done, out.state.phase)
        assertEquals("La recette est terminée.", out.speech)
    }

    @Test
    fun `previous goes back and stops at the preparation`() {
        val atTwo = start().say(CookingCommand.Next).state.say(CookingCommand.Next).state
        var out = atTwo.say(CookingCommand.Previous)
        assertEquals(CookingPhase.Step(1), out.state.phase)
        out = out.state.say(CookingCommand.Previous)
        assertEquals(CookingPhase.Preparation, out.state.phase)
        out = out.state.say(CookingCommand.Previous)
        assertEquals(CookingPhase.Preparation, out.state.phase)
        assertEquals("Vous êtes au début de la recette.", out.speech)
    }

    @Test
    fun `previous from the end returns to the last step`() {
        var state = start()
        repeat(4) { state = state.say(CookingCommand.Next).state }
        assertEquals(CookingPhase.Done, state.phase)
        assertEquals(CookingPhase.Step(3), state.say(CookingCommand.Previous).state.phase)
    }

    @Test
    fun `repeat says the current step again`() {
        val atOne = start().say(CookingCommand.Next).state
        assertEquals("Étape 1. Émincez l'oignon.", atOne.say(CookingCommand.Repeat).speech)
    }

    @Test
    fun `the preparation reads what to gather`() {
        val speech = start().say(CookingCommand.Repeat).speech!!
        assertTrue(speech.contains("400 g pâtes"))
        assertTrue(speech.contains("poêle"))
        assertTrue(speech.contains("suivante"))
    }

    @Test
    fun `reading speed moves by steps and stays in bounds`() {
        var state = start()
        assertEquals(1.0f, state.speechRate, 0f)
        state = state.say(CookingCommand.Slower).state
        assertEquals(0.8f, state.speechRate, 0f)
        repeat(5) { state = state.say(CookingCommand.Slower).state }
        assertEquals(0.6f, state.speechRate, 0f)
        repeat(10) { state = state.say(CookingCommand.Faster).state }
        assertEquals(1.6f, state.speechRate, 0f)
    }

    @Test
    fun `changing the speed rereads the current step`() {
        val atOne = start().say(CookingCommand.Next).state
        assertEquals("Étape 1. Émincez l'oignon.", atOne.say(CookingCommand.Slower).speech)
    }

    @Test
    fun `a timer with a spoken duration starts at once`() {
        val out = start().say(CookingCommand.StartTimer(600), now = 1_000L)
        val timer = out.startedTimer!!
        assertEquals(1, timer.id)
        assertEquals(601_000L, timer.endsAtMillis)
        assertEquals(listOf(timer), out.state.timers)
        assertEquals("Minuteur de 10 minutes lancé.", out.speech)
    }

    @Test
    fun `a timer with no duration uses the one written in the step`() {
        val atTwo = start().say(CookingCommand.Next).state.say(CookingCommand.Next).state
        val out = atTwo.say(CookingCommand.StartTimer(null), now = 0L)
        assertEquals(480, out.startedTimer!!.totalSeconds)
        assertEquals("Minuteur de 8 minutes lancé.", out.speech)
    }

    @Test
    fun `a timer with no duration and none in the step asks for one`() {
        val atOne = start().say(CookingCommand.Next).state
        val out = atOne.say(CookingCommand.StartTimer(null))
        assertNull(out.startedTimer)
        assertEquals(atOne, out.state)
        assertEquals("Dites la durée, par exemple : Gaston, minuteur dix minutes.", out.speech)
    }

    @Test
    fun `timers run side by side with their own ids`() {
        var state = start()
        state = state.say(CookingCommand.StartTimer(60)).state
        state = state.say(CookingCommand.StartTimer(120)).state
        assertEquals(listOf(1, 2), state.timers.map { it.id })
    }

    @Test
    fun `too many timers are refused`() {
        var state = start()
        repeat(CookingState.MAX_TIMERS) { state = state.say(CookingCommand.StartTimer(60)).state }
        val out = state.say(CookingCommand.StartTimer(60))
        assertNull(out.startedTimer)
        assertEquals(CookingState.MAX_TIMERS, out.state.timers.size)
        assertEquals("Il y a déjà trop de minuteurs en cours.", out.speech)
    }

    @Test
    fun `cancelling clears every timer and says which`() {
        val running = start().say(CookingCommand.StartTimer(60)).state.say(CookingCommand.StartTimer(120)).state
        val out = running.say(CookingCommand.CancelTimers)
        assertTrue(out.state.timers.isEmpty())
        assertEquals(2, out.cancelledTimers.size)
        assertEquals("Minuteurs annulés.", out.speech)
        assertEquals("Aucun minuteur en cours.", out.state.say(CookingCommand.CancelTimers).speech)
    }

    @Test
    fun `a timer is due once its end has passed`() {
        val state = start().say(CookingCommand.StartTimer(60), now = 0L).state
        assertTrue(state.dueTimers(59_999L).isEmpty())
        assertEquals(1, state.dueTimers(60_000L).size)
        assertEquals(60, state.timers.single().remainingSeconds(0L))
        assertEquals(1, state.timers.single().remainingSeconds(59_001L))
        assertEquals(0, state.timers.single().remainingSeconds(90_000L))
    }

    @Test
    fun `an acknowledged timer is removed`() {
        val state = start().say(CookingCommand.StartTimer(60)).state
        assertTrue(state.acknowledge(1).timers.isEmpty())
        assertEquals(state, state.acknowledge(99))
    }

    @Test
    fun `silence and quit are signals, not state changes`() {
        val state = start().say(CookingCommand.Next).state
        val silence = state.say(CookingCommand.Silence)
        assertTrue(silence.silence)
        assertNull(silence.speech)
        assertEquals(state, silence.state)
        val quit = state.say(CookingCommand.Quit)
        assertTrue(quit.quit)
        assertFalse(quit.silence)
    }

    @Test
    fun `a recipe needs steps to be cooked`() {
        assertNull(CookingRecipe.from("Vide", null))
        assertNotNull(CookingRecipe.from("Pâtes", sheet(preparation = listOf("Cuire."))))
        assertNull(CookingRecipe.from("Pâtes", sheet(preparation = listOf("  ", ""))))
    }

    @Test
    fun `a recipe is read from the technical sheet`() {
        val built = CookingRecipe.from("Poulet", sheet(preparation = listOf(" Préchauffer. ", "Enfourner 35 min.")))!!
        assertEquals("Poulet", built.title)
        assertEquals(4, built.portions)
        assertEquals(listOf("Préchauffer.", "Enfourner 35 min."), built.steps)
        assertEquals(listOf("800 g de poulet (morceaux)", "sel"), built.ingredients)
        assertEquals(listOf("four"), built.equipment)
    }

    @Test
    fun `durations are spoken and shown`() {
        assertEquals("10 minutes", DurationText.spoken(600))
        assertEquals("1 minute", DurationText.spoken(60))
        assertEquals("45 secondes", DurationText.spoken(45))
        assertEquals("1 seconde", DurationText.spoken(1))
        assertEquals("1 heure", DurationText.spoken(3600))
        assertEquals("1 heure 30", DurationText.spoken(5400))
        assertEquals("1 minute 30", DurationText.spoken(90))
        assertEquals("10:00", DurationText.clock(600))
        assertEquals("00:45", DurationText.clock(45))
        assertEquals("1:30:00", DurationText.clock(5400))
    }

    private fun detail(timer: Int? = null, ingredients: List<String> = emptyList(), equipment: List<String> = emptyList()) =
        StepDetail(ingredients, equipment, timer)

    @Test
    fun `step details of a v2 sheet follow their steps`() {
        val recipe = CookingRecipe.from(
            "Poulet",
            sheet(listOf("Préchauffer.", "Enfourner."), stepDetails = listOf(detail(ingredients = listOf("poulet")), detail(timer = 2100))),
        )!!
        assertEquals(listOf("poulet"), recipe.detailFor(1)!!.ingredients)
        assertEquals(2100, recipe.detailFor(2)!!.timerSeconds)
        assertNull(recipe.detailFor(3))
    }

    @Test
    fun `a v1 sheet has no step details`() {
        assertNull(CookingRecipe.from("Poulet", sheet(listOf("Préchauffer.")))!!.detailFor(1))
    }

    @Test
    fun `dropping a blank step drops its detail with it`() {
        val recipe = CookingRecipe.from(
            "Poulet",
            sheet(listOf("A.", "  ", "C."), stepDetails = listOf(detail(timer = 10), detail(timer = 20), detail(timer = 30))),
        )!!
        assertEquals(listOf("A.", "C."), recipe.steps)
        assertEquals(10, recipe.detailFor(1)!!.timerSeconds)
        assertEquals(30, recipe.detailFor(2)!!.timerSeconds)
    }

    @Test
    fun `a timer with no duration uses the one of the step details first`() {
        val withDetails = recipe.copy(stepDetails = listOf(null, detail(timer = 720), null))
        val atTwo = CookingState(withDetails).say(CookingCommand.Next).state.say(CookingCommand.Next).state
        // The step text says 8 minutes; the sheet says 12: the sheet wins.
        val out = atTwo.say(CookingCommand.StartTimer(null), now = 0L)
        assertEquals(720, out.startedTimer!!.totalSeconds)
        assertEquals("Minuteur de 12 minutes lancé.", out.speech)
    }

    @Test
    fun `a timer is taken from a detail even when the step text states no duration`() {
        val withDetails = recipe.copy(stepDetails = listOf(detail(timer = 300), null, null))
        val atOne = CookingState(withDetails).say(CookingCommand.Next).state
        assertEquals(300, atOne.say(CookingCommand.StartTimer(null)).startedTimer!!.totalSeconds)
    }

    @Test
    fun `a detail without a timer falls back to the duration in the step text`() {
        val withDetails = recipe.copy(stepDetails = listOf(null, detail(ingredients = listOf("bœuf")), null))
        val atTwo = CookingState(withDetails).say(CookingCommand.Next).state.say(CookingCommand.Next).state
        assertEquals(480, atTwo.say(CookingCommand.StartTimer(null)).startedTimer!!.totalSeconds)
    }

    @Test
    fun `the timer a step offers is known to the screen`() {
        val withDetails = recipe.copy(stepDetails = listOf(null, null, detail(timer = 90)))
        assertNull(withDetails.timerSecondsFor(1))
        assertEquals(480, withDetails.timerSecondsFor(2))
        assertEquals(90, withDetails.timerSecondsFor(3))
    }

    private fun sheet(preparation: List<String>, stepDetails: List<StepDetail>? = null) = TechnicalSheet(
        portions = 4, durationTotal = "50 min", difficulty = "facile", equipment = listOf("four"),
        ingredients = listOf(Ingredient("Poulet", "800", "g", "morceaux"), Ingredient("sel")),
        preparation = preparation, attentionPoints = "Vérifier la cuisson.", stepDetails = stepDetails,
    )

    @Test
    fun `quantities follow the portions chosen on the recipe page`() {
        assertEquals(listOf("400 g de poulet (morceaux)", "sel"), CookingRecipe.from("Poulet", sheet(listOf("A.")), portions = 2)!!.ingredients)
    }

    @Test
    fun `ingredients read as one says them`() {
        fun said(name: String, quantity: String = "", unit: String = "") = Ingredient(name, quantity, unit).said(4, 4)
        assertEquals("4 courgettes", said("Courgettes", "4"))
        assertEquals("20 cl de crème fraîche", said("Crème fraîche", "20", "cl"))
        assertEquals("1 gousse d’ail", said("ail", "1", "gousse"))
        assertEquals("2 cuillères à soupe d’huile d'olive", said("huile d'olive", "2", "cuillères à soupe"))
        assertEquals("sel", said("Sel"))
        assertEquals("une pincée de sel", said("Sel", "une pincée"))
        assertEquals("un demi citron", said("Citron", "un demi"))
        assertEquals("2 à 3 œufs", said("Œufs", "2 à 3"))
    }

    @Test
    fun `a step shows the ingredients its text names`() {
        val list = listOf(Ingredient("Courgettes", "4"), Ingredient("Crème fraîche", "20", "cl"), Ingredient("Œufs", "2"),
            Ingredient("Gruyère râpé", "120", "g"), Ingredient("Gousse d'ail", "1"), Ingredient("Blanc de poulet", "300", "g"), Ingredient("Pommes de terre", "500", "g"))
        fun named(step: String) = ingredientsIn(step, list).map { it.name }
        assertEquals(listOf("Crème fraîche", "Œufs"), named("Fouetter les œufs avec la crème."))
        assertEquals(listOf("Courgettes"), named("Râper la courgette."))
        assertEquals(listOf("Gousse d'ail"), named("Frotter le plat à l’ail."))
        assertEquals(listOf("Blanc de poulet"), named("Saisir le poulet."))
        assertEquals(emptyList<String>(), named("Préchauffer le four à 200 °C, puis remplir un plat en terre."))
    }

    @Test
    fun `step details win over what the text names`() {
        val sheet = sheet(listOf("Enfourner le poulet."), listOf(detail(ingredients = listOf("sel fin"))))
        assertEquals(listOf("sel fin"), CookingRecipe.from("Poulet", sheet)!!.ingredientsFor(1))
        assertEquals(listOf("800 g de poulet (morceaux)"), CookingRecipe.from("Poulet", sheet(listOf("Enfourner le poulet.")))!!.ingredientsFor(1))
    }

    @Test
    fun `a paused timer keeps what is left and is never due`() {
        val running = start().say(CookingCommand.Next).state.say(CookingCommand.StartTimer(60), now = 0L).state
        assertEquals("Étape 1", running.timers.single().label)
        val paused = running.say(CookingCommand.ToggleTimer(1), now = 20_000L)
        assertEquals(1, paused.cancelledTimers.size)
        assertEquals(40, paused.state.timers.single().remainingSeconds(500_000L))
        assertTrue(paused.state.dueTimers(500_000L).isEmpty())
        val again = paused.state.say(CookingCommand.ToggleTimer(1), now = 500_000L)
        assertEquals(540_000L, again.startedTimer!!.endsAtMillis)
        assertEquals(1, again.state.dueTimers(540_000L).size)
        assertTrue(again.state.say(CookingCommand.DropTimer(1)).state.timers.isEmpty())
    }

    @Test
    fun `the voice button goes round the speeds and off`() {
        var state = start()
        val seen = List(5) { state = state.say(CookingCommand.ChangeVoice).state; state.voiceLabel }
        assertEquals(listOf("Voix 1,2×", "Voix 1,4×", "Voix coupée", "Voix 0,8×", "Voix 1×"), seen)
        val off = start().copy(muted = true)
        assertFalse(off.say(CookingCommand.Faster).state.muted)
    }

    @Test
    fun `the steps can be seen again from the end`() {
        var state = start()
        repeat(4) { state = state.say(CookingCommand.Next).state }
        assertEquals(CookingPhase.Step(1), state.say(CookingCommand.Restart).state.phase)
    }

    @Test
    fun `cooking is found again where it was left, for a while`() {
        val left = start().say(CookingCommand.Next).state.say(CookingCommand.StartTimer(600), now = 1_000L).state
        val kept = left.kept(2_000L)
        assertEquals(left, CookingState.resumed(kept, recipe, 3_000L))
        val other = CookingState.resumed(kept, recipe.copy(title = "Autre"), 3_000L)
        assertEquals(CookingPhase.Preparation, other.phase)
        assertEquals("a day later", CookingState(recipe), CookingState.resumed(kept, recipe, 90_000_000L))
        assertEquals(CookingState(recipe), CookingState.resumed("?", recipe, 3_000L))
        val more = recipe.copy(ingredients = listOf("800 g de pâtes"))
        assertEquals("other portions, same place", more, CookingState.resumed(kept, more, 3_000L).recipe)
        assertEquals(recipe, CookingState.reopened(kept)!!.recipe)
    }

    @Test
    fun `a timer still running follows into the next dish, with its own number`() {
        val left = start().say(CookingCommand.Next).state.say(CookingCommand.StartTimer(600), now = 0L).state
        val next = CookingState.resumed(left.kept(0L), recipe.copy(title = "Autre"), 1_000L)
        assertEquals("${recipe.title}, étape 1", next.timers.single().label)
        val both = next.say(CookingCommand.StartTimer(60), now = 1_000L).state
        assertEquals("one alarm never replaces the other", 2, both.timers.map { it.id }.distinct().size)
        val finished = left.copy(position = recipe.steps.size + 1)
        assertEquals("cooking the same dish again", 1, CookingState.resumed(finished.kept(0L), recipe, 1_000L).timers.size)
        assertTrue("already rung", CookingState.resumed(left.kept(0L), recipe.copy(title = "Autre"), 700_000L).timers.isEmpty())
    }

    @Test
    fun `a timer never shows more than its length`() {
        assertEquals(60, CookingTimer(1, 60, endsAtMillis = 60_400L).remainingSeconds(0L))
    }
}
