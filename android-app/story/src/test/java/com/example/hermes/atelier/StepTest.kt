package com.example.hermes.atelier

import com.example.hermes.atelier.data.Entry
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.data.Proposal
import com.example.hermes.atelier.data.Story
import com.example.hermes.atelier.data.Turn
import org.junit.Assert.assertEquals
import org.junit.Test

/** One answer of the agent is shown one thing at a time: the note, each proposal, then the question (spec §7.4). */
class StepTest {
    private val said = Turn("t1", "person", text = "oui", status = "answered")
    private val answer = Turn("t2", "agent", text = "Bien.", status = "answered", question = "Et après ?", noted = listOf("e1"), notedGroup = "g")
    private val entry = Entry("e1", "rule", content = "La nuit")
    private val one = Proposal("p1", "rule", content = "a", turnId = "t2")
    private val two = Proposal("p2", "rule", content = "b", turnId = "t2")

    private fun book(turns: List<Turn>, entries: List<Entry> = emptyList(), proposals: List<Proposal> = emptyList()) =
        Notebook(Story("s", "A"), entries, turns = turns, proposals = proposals)

    @Test fun `a new story waits for the first exchange`() = assertEquals(Step.Start, stepOf(book(emptyList()), emptySet()))

    @Test fun `the message being answered`() =
        assertEquals(Step.Waiting("oui"), stepOf(book(listOf(answer, said.copy(status = "pending"))), emptySet()))

    @Test fun `a failed message can be sent again`() {
        val failed = said.copy(status = "failed", errorCode = "AGENT_UNREACHABLE")
        assertEquals(Step.Failed(failed), stepOf(book(listOf(answer, failed)), emptySet()))
    }

    @Test fun `the note, then each proposal, then the question alone`() {
        val turns = listOf(said, answer)
        assertEquals(Step.Noted(answer, "oui", listOf(entry)), stepOf(book(turns, listOf(entry), listOf(one, two)), emptySet()))
        assertEquals(Step.Propose(one, 1, 2), stepOf(book(turns, listOf(entry), listOf(one, two)), setOf("t2")))
        assertEquals(Step.Propose(two, 2, 2), stepOf(book(turns, listOf(entry), listOf(two)), setOf("t2"), total = 2))
        assertEquals(Step.Ask(answer), stepOf(book(turns, listOf(entry)), setOf("t2")))
    }

    @Test fun `what was written in the scenes is shown like a note`() {
        val told = answer.copy(noted = emptyList(), notedDetails = listOf("« Le quai » · Armes : Aucune."))
        assertEquals(Step.Noted(told, "oui", emptyList()), stepOf(book(listOf(said, told)), emptySet()))
        assertEquals(Step.Ask(told), stepOf(book(listOf(said, told)), setOf("t2")))
    }

    @Test fun `an undone note is not shown again`() =
        assertEquals(Step.Ask(answer), stepOf(book(listOf(said, answer)), emptySet()))

    @Test fun `the format is asked once the core holds, and only once`() {
        val advice = answer.copy(noted = emptyList(), advice = com.example.hermes.atelier.data.Advice("film", "ça se voit"))
        val book = book(listOf(said, advice)).let { it.copy(story = it.story.copy(coreReady = true)) }
        assertEquals(Step.ChooseFormat(advice), stepOf(book, emptySet()))
        assertEquals(Step.Ask(advice), stepOf(book.copy(story = book.story.copy(format = "film")), emptySet()))
    }
}
