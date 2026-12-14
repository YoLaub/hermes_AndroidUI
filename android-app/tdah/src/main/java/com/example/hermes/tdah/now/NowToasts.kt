package com.example.hermes.tdah.now

import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.agent.Receipts
import com.example.hermes.tdah.data.Change

/** The toast after the person's own action on Now or Vue d’ensemble (mock-up "Maintenant", decision D3). */
object NowToasts {
    /** A drop sent to the agent: the receipt replaces it when the agent is done. */
    const val DROPPED = "Déposé. L’agent le trie."
    /** Regrouper asked: the agent picks or creates the group (spec §4). */
    const val GROUPING = "Demandé à l’agent : il regroupe."
    const val NOTHING_CHANGED = "L’agent n’a rien changé. Détails dans Agent."
    const val NOT_FINISHED = "L’agent n’a pas fini. Détails dans Agent."

    /** Mock-up "Maintenant": once undone, the toast goes; a refused undo stays, with OK, until read. */
    fun afterUndo(failure: String?): Toast? = failure?.let { Toast(it) }

    /**
     * The receipt of a turn asked from Now (a drop, Regrouper), from the agent's [fresh] changes, oldest first: the
     * first one that did more than choose the next action, undoable. The others stay as receipts in the Agent tab.
     */
    fun afterTurn(fresh: List<Change>, failed: Boolean = false): Toast {
        if (failed) return Toast(NOT_FINISHED)
        val change = fresh.firstOrNull { it.counts.keys.any { entity -> entity != "next_action" } } ?: fresh.firstOrNull()
            ?: return Toast(NOTHING_CHANGED)
        return Toast(Receipts.describe(change), change.changeGroupId)
    }
}
