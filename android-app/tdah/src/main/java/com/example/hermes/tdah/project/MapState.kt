package com.example.hermes.tdah.project

import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.data.IdeaMap
import com.example.hermes.tdah.mission.DetailState
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.offline.Snapshot

/**
 * The « Carte mentale » view of the idea [projectId] (spec §12.5). [map]: as last read; [offline]: shown from the phone,
 * read-only (§9); [refusal]: the relay refused the read, in its words; [busy]: a write or an undo is under way, the edits
 * wait for the map to be read again.
 */
data class MapState(
    val projectId: String, val loading: Boolean = true, val map: IdeaMap? = null, val problem: Problem? = null,
    val refusal: String? = null, val offline: Boolean = false, val syncedAt: Long? = null, val busy: Boolean = false,
    val toast: Toast? = null,
    /** How many reads were started; [lockedBefore]: a read numbered below it cannot unlock the edits (a write or an
     *  undo not answered yet is [Int.MAX_VALUE]; answered, the next read started is the one that unlocks). */
    val reads: Int = 0, val lockedBefore: Int? = null,
) {
    /** A write goes to the relay only when what is shown was just read from it, and none is under way. */
    val canWrite: Boolean get() = map != null && !offline && !busy && problem == null && refusal == null && !loading

    val full: Boolean get() = map?.let { it.count >= it.max } == true

    fun offers(target: MapTarget): List<MapEdit.Offer> =
        MapEdit.offers(target, map?.count ?: 0, map?.max ?: 30, offline = offline, busy = !offline && !canWrite)

    /** A read leaves: its number is the new [reads]. */
    fun startRead(): MapState = copy(reads = reads + 1)

    /** The read numbered [read] unlocks the edits only if no write is waiting for its answer or for a later read. */
    private fun answeredBy(read: Int): MapState =
        if (lockedBefore == null || read >= lockedBefore) copy(busy = false, lockedBefore = null) else copy(busy = true)

    fun loaded(map: IdeaMap, at: Long, read: Int = reads): MapState = copy(loading = false, map = map, problem = null,
        refusal = null, offline = false, syncedAt = at).answeredBy(read)

    /**
     * The relay could not be read. Only a network failure keeps a map on screen: the one shown, else the one [kept] on
     * the phone. A rejected token, or no map ever read, is told; never a map the phone does not have.
     */
    fun failed(problem: Problem, kept: Snapshot<IdeaMap>?, read: Int = reads): MapState = when {
        problem != Problem.Network -> copy(loading = false, problem = problem, offline = false)
        map != null -> copy(loading = false, offline = true)
        kept == null -> copy(loading = false, problem = problem)
        else -> copy(loading = false, map = kept.value, offline = true, syncedAt = kept.savedAt, problem = null)
    }.answeredBy(read)

    fun refused(text: String, read: Int = reads): MapState = copy(loading = false, refusal = text).answeredBy(read)

    /** A write leaves: the edits stay off until it is answered and the map read after it. */
    fun writing(): MapState = copy(busy = true, lockedBefore = Int.MAX_VALUE)

    /** The relay answered a write made on [from]: its toast shows only if the same idea is still open; only a read
     *  started from now on unlocks the edits. */
    fun written(from: String, toast: Toast): MapState =
        if (projectId == from) copy(toast = toast, lockedBefore = reads + 1) else this

    /** Annuler: the state to show and the change group to send; null when nothing leaves (see [DetailState.startUndo]). */
    fun startUndo(): Pair<MapState, String?> {
        if (busy) return this to null
        val group = toast?.changeGroupId ?: return copy(toast = null) to null
        if (offline) return copy(toast = Toast(OfflineText.GESTURES_OFF)) to null
        return writing() to group
    }

    fun undone(from: String, failure: Toast?): MapState =
        if (projectId == from) copy(toast = failure ?: Toast(DetailState.UNDONE), lockedBefore = reads + 1) else this
}
