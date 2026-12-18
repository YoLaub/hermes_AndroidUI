package com.example.hermes.tdah.project

import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.mission.MissionToasts
import com.example.hermes.tdah.offline.OfflineText

/**
 * Spec §12.5, editing the map on the phone: what a tapped box offers, the label rules, and what each write or refusal
 * says. A node: add below (not on a sub-node: two levels under a branch at most), rename, remove. A branch: add below
 * and see its field on the sheet. Offline every edit is off with its reason (§9); never a success the relay did not give.
 */
object MapEdit {
    enum class Action(val label: String) {
        ADD("Ajouter dessous"), RENAME("Renommer"), REMOVE("Retirer"), SEE_FIELD("Voir la rubrique")
    }

    /** One choice of the sheet; [why] says why it is off, when it is and there is a reason to give. */
    data class Offer(val action: Action, val enabled: Boolean = true, val why: String? = null)

    const val FULL = "La carte est pleine : retire un nœud d’abord."
    const val TOO_DEEP = "Pas plus de deux niveaux sous une rubrique."
    const val MAX_LABEL = 120

    fun offers(target: MapTarget, count: Int, max: Int, offline: Boolean, busy: Boolean): List<Offer> {
        fun write(action: Action, full: Boolean = false): Offer = when {
            offline -> Offer(action, false, OfflineText.GESTURES_OFF)
            full -> Offer(action, false, FULL)
            busy -> Offer(action, false)
            else -> Offer(action)
        }
        val full = count >= max
        return when (target) {
            MapTarget.Idea -> emptyList()
            is MapTarget.Branch -> listOf(write(Action.ADD, full), Offer(Action.SEE_FIELD))
            is MapTarget.Node -> listOfNotNull(
                if (target.subNode) null else write(Action.ADD, full),
                write(Action.RENAME), write(Action.REMOVE),
            )
        }
    }

    /** The label as sent: trimmed, 1 to [MAX_LABEL] characters; null when it cannot be (the button stays off). */
    fun label(text: String): String? = text.trim().takeIf { it.length in 1..MAX_LABEL }

    fun count(count: Int, max: Int): String = "$count ${if (count > 1) "nœuds" else "nœud"} sur $max"

    fun added(label: String, group: String?) = Toast("Ajouté : « $label »", group)

    fun renamed(label: String, group: String?) = Toast("Renommé : « $label »", group)

    /** Removing a node removes its sub-nodes too (spec §12.5): said, so the person knows what Annuler brings back. */
    fun removed(node: MapTarget.Node, group: String?): Toast = Toast("Retiré : « ${node.label} »" + when (node.children) {
        0 -> ""
        1 -> " et son sous-nœud"
        else -> " et ses ${node.children} sous-nœuds"
    }, group)

    /** The relay's map_full and too_deep in plain words; anything else as any other refusal on a detail screen. */
    fun refusal(error: Throwable, prefix: String): Toast = when ((error as? TdahApi.Refused)?.refusalReason) {
        "map_full" -> Toast(FULL)
        "too_deep" -> Toast(TOO_DEEP)
        else -> MissionToasts.refusal(error, prefix)
    }
}
