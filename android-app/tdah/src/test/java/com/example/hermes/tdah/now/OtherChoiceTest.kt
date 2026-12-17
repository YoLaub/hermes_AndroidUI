package com.example.hermes.tdah.now

import com.example.hermes.tdah.data.Alternative
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.NextAction
import org.junit.Assert.assertEquals
import org.junit.Test

/** Spec §12.4, « En choisir une autre »: the stored alternatives when there are some, else the agent is asked. */
class OtherChoiceTest {
    private fun next(vararg titles: String) = NextAction("n", "item", "r", "agent", Item("i0", "task", "Mutuelle"),
        titles.mapIndexed { i, t -> Alternative(Item("i${i + 1}", "task", t), "raison $i") })

    @Test
    fun storedAlternativesOpenTheSheet() {
        assertEquals(OtherChoice.Sheet(next("Dentiste").alternatives), OtherChoice.of(next("Dentiste")))
    }

    @Test
    fun withoutAlternativesTheAgentIsAsked() {
        assertEquals(OtherChoice.AskAgent, OtherChoice.of(next()))
    }

    @Test
    fun theToastNamesTheActionChosen() {
        assertEquals("Prochaine action : Dentiste", OtherChoice.chosen(Item("i1", "task", "Dentiste")))
    }
}
