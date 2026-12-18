package com.example.hermes.tdah.now

import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.agent.Receipts
import com.example.hermes.tdah.capture.PhotoDrop
import com.example.hermes.tdah.data.Change

/** The toast after the person's own action on Now or Vue d’ensemble (mock-up "Maintenant", decision D3). */
object NowToasts {
    /** A drop sent to the agent: the receipt replaces it when the agent is done. */
    const val DROPPED = "Déposé. L’agent le trie."
    /** Regrouper asked: the agent picks or creates the group (spec §4). */
    const val GROUPING = "Demandé à l’agent : il regroupe."
    /** The turn changed nothing: the agent's answer says why. */
    const val NOTHING_CHANGED = "Rien n’a changé. La réponse de l’agent est dans Agent."
    /** The turn failed or its receipt could not be read: the Agent tab says what happened. */
    const val NOT_FINISHED = "L’agent n’a pas fini. Le détail est dans Agent."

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
        val text = Receipts.describe(change)
        return Toast(text.detail?.let { "${text.title} : $it" } ?: text.title, change.changeGroupId)
    }

    /**
     * A turn asked from Now that never reached the agent: a waiting drop's chip says so, so « Déposé » would not be
     * true and goes; a photo is not kept on the phone, so its toast says it did not leave. Any other toast stays.
     */
    fun afterUnsent(toast: Toast?): Toast? = when (toast?.text) {
        DROPPED, GROUPING -> null
        PhotoDrop.SENDING -> Toast(PhotoDrop.NOT_SENT)
        else -> toast
    }

    /** A receipt undone from the Agent tab: the Now toast of the same change goes, so its Annuler is not offered twice. */
    /** Offline the undo could not be sent: the toast stays, with OK instead of a false « Annuler ». */
    fun shown(toast: Toast?, offline: Boolean): Toast? = if (offline) toast?.copy(changeGroupId = null) else toast

    fun afterReceiptUndone(toast: Toast?, changeGroupId: String): Toast? =
        if (toast?.changeGroupId == changeGroupId) null else toast

    /**
     * Of the requests [asked] from Now (Regrouper), the ones this turn's [text] carries: queued messages leave joined,
     * so a request is carried when it is in the text. A turn that carries none never takes another turn's receipt.
     */
    fun carried(text: String, asked: Set<String>): Set<String> = asked.filterTo(mutableSetOf()) { it in text }
}
