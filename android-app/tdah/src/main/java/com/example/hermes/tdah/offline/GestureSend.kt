package com.example.hermes.tdah.offline

import com.example.hermes.tdah.NowState
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.TdahApi

/**
 * Spec §12.4, gestures kept offline: which ones are kept, and what the relay's answer to a kept one means. A relay
 * failure that is not a refusal (no answer, 5xx, a rejected token to fix in Connexion) keeps it for the next try.
 */
object GestureSend {
    enum class Outcome { Sent, Changed, Refused, Keep }

    /** The item changed since it was read: nothing was written, and the newer change stands. */
    const val CHANGED = "Pas fait : cette action a changé entre-temps."

    /** Under the gestures while offline: which ones still work, and that the others come back. */
    const val OFFLINE = "Hors ligne, Faire, Reporter et Abandonner sont gardés sur ce téléphone. Le reste revient avec le réseau."

    /** Faire, Reporter, Abandonner: the relay alone writes them. Déléguer and the agent gestures are not kept. */
    private val keepable = mapOf("done" to "Faire", "postponed" to "Reporter", "abandoned" to "Abandonner")

    fun outcome(error: Throwable?): Outcome = when (error) {
        null -> Outcome.Sent
        is TdahApi.Changed -> Outcome.Changed
        is TdahApi.Refused -> Outcome.Refused
        else -> Outcome.Keep
    }

    /**
     * A 409 « changed » on a kept gesture: if the item, read again ([inState]: the items in the gesture's state), is
     * already in that state, the relay wrote this very gesture and only its reply was lost. It is then done, not « Pas
     * fait ». Unread, it is not assumed done.
     */
    fun alreadyApplied(gesture: QueuedGesture, inState: List<Item>): Boolean =
        inState.any { it.id == gesture.itemId && it.state == gesture.state }

    /** A gesture tried online that did not reach the relay is kept rather than lost. A refusal is said, not kept. */
    fun keepOnFailure(state: String, error: Throwable): Boolean =
        state in keepable && error !is TdahApi.Refused && error !is TdahApi.TokenRejected

    /** Next to the card while its gesture waits: which one, and that it leaves with the network. */
    fun waiting(state: String): String =
        "${keepable[state] ?: state} : gardé sur ce téléphone, part dès que le réseau revient."
}

/**
 * Faire, Reporter, Abandonner on [item]: on while nothing is being sent and no gesture already waits for it; offline,
 * only if the item was read with its update time, so the kept gesture cannot overwrite a newer change.
 */
fun NowState.canKeep(item: Item, queued: Boolean): Boolean =
    !busy && !queued && (!offline || item.updatedAt != null)
