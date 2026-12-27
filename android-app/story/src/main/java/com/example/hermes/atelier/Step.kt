package com.example.hermes.atelier

import com.example.hermes.atelier.data.Entry
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.data.Proposal
import com.example.hermes.atelier.data.Turn

/** What the discussion shows now: one thing at a time (spec §7.4). */
sealed interface Step {
    data object Start : Step
    data class Waiting(val said: String) : Step
    data class Failed(val turn: Turn) : Step
    data class Noted(val turn: Turn, val said: String, val entries: List<Entry>) : Step
    data class Propose(val proposal: Proposal, val number: Int, val total: Int) : Step
    data class ChooseFormat(val turn: Turn) : Step
    data class Ask(val turn: Turn) : Step
}

/** [seen]: ids of the answers whose note was already shown. [total]: how many proposals the answer came with. */
fun stepOf(book: Notebook, seen: Set<String>, total: Int = book.proposals.size): Step {
    val last = book.turns.lastOrNull() ?: return Step.Start
    if (last.status == "pending") return Step.Waiting(last.text)
    if (last.status == "failed") return Step.Failed(last)
    if (last.author != "agent") return Step.Start
    val noted = book.entries.filter { it.id in last.noted }
    if ((noted.isNotEmpty() || last.notedDetails.isNotEmpty()) && last.id !in seen)
        return Step.Noted(last, book.turns.lastOrNull { it.author == "person" }?.text.orEmpty(), noted)
    book.proposals.firstOrNull()?.let { return Step.Propose(it, maxOf(total, book.proposals.size) - book.proposals.size + 1, maxOf(total, book.proposals.size)) }
    if (book.story.format == null && book.story.coreReady && last.advice != null) return Step.ChooseFormat(last)
    return Step.Ask(last)
}
