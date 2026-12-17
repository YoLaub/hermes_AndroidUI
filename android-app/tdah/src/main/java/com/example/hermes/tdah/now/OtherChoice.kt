package com.example.hermes.tdah.now

import com.example.hermes.tdah.data.Alternative
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.NextAction

/**
 * Spec §12.4, « En choisir une autre »: the alternatives the agent stored with the next action, each with its reason,
 * open a sheet; without any, the button asks the agent, as before.
 */
sealed interface OtherChoice {
    data class Sheet(val alternatives: List<Alternative>) : OtherChoice
    data object AskAgent : OtherChoice

    companion object {
        const val ASK = "Propose-moi une autre prochaine action."

        fun of(next: NextAction): OtherChoice =
            if (next.alternatives.isEmpty()) AskAgent else Sheet(next.alternatives)

        /** The toast once one is chosen, with Annuler. */
        fun chosen(item: Item): String = "Prochaine action : ${item.title}"
    }
}
