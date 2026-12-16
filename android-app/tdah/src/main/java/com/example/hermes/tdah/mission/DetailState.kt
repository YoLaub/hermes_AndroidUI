package com.example.hermes.tdah.mission

import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.Toast
import com.example.hermes.tdah.calendar.LocalAppointment
import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.PendingAction
import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.offline.OfflineText

/** The detail screen opened from the Overview: a digital project, or one of its missions. */
sealed interface Opened {
    val id: String
    data class Project(override val id: String) : Opened
    data class Mission(override val id: String) : Opened
}

/** An appointment tap waiting on Android's calendar permission: « Valider » on [id], or « Annuler » when [cancelling]. */
data class CalendarAsk(val id: String, val cancelling: Boolean)

/**
 * Screen 4 of spec §7. [project]: the opened project, or the mission's own when known; [open]: the relay's open pending
 * actions (null when not read); [offline]: shown from the phone, read-only (spec §9); [refusal]: the relay refused
 * the read (ex. the mission does not exist), in its words.
 */
data class DetailState(
    val opened: Opened, val loading: Boolean = true, val project: Project? = null, val mission: Mission? = null,
    val open: List<PendingAction>? = null, val problem: Problem? = null, val refusal: String? = null,
    val offline: Boolean = false, val syncedAt: Long? = null, val busy: Boolean = false, val toast: Toast? = null,
    val calendarName: String? = null, val appointments: Map<String, LocalAppointment> = emptyMap(),
    val calendarAsk: CalendarAsk? = null,
) {
    /** A write goes to the relay only when what is shown was just read from it, and none is under way. */
    val canWrite: Boolean get() = !offline && !busy && problem == null && refusal == null && !loading

    fun loaded(project: Project?, mission: Mission?, open: List<PendingAction>?, at: Long): DetailState =
        copy(loading = false, project = project, mission = mission, open = open, problem = null, refusal = null,
            offline = false, syncedAt = at, busy = false)

    /** What the phone knows (#73): its calendar's name, if it may read it, and its appointment records. */
    fun withPhone(calendarName: String?, appointments: Map<String, LocalAppointment>): DetailState =
        copy(calendarName = calendarName, appointments = appointments)

    /** The tap on [from] needs Android's permission first: the screen asks it, the gestures come back meanwhile. */
    fun askCalendar(from: Opened, ask: CalendarAsk): DetailState =
        if (opened == from) copy(busy = false, calendarAsk = ask) else this

    fun calendarAnswered(): DetailState = copy(calendarAsk = null)

    /** A write leaves: every gesture is off until the mission is read again. */
    fun writing(): DetailState = copy(busy = true)

    /**
     * The relay answered the write made on [from]: its toast shows there, the gestures stay off until the reload ends.
     * The person may have left that screen meanwhile: another screen never gets it.
     */
    fun written(from: Opened, toast: Toast): DetailState = if (opened == from) copy(toast = toast) else this

    /**
     * Annuler on the toast: the state to show and the change group to send, null when nothing leaves: one already in
     * flight (never sent twice), offline (told why), or a toast without a change (dismissed).
     */
    fun startUndo(): Pair<DetailState, String?> {
        if (busy) return this to null
        val group = toast?.changeGroupId ?: return copy(toast = null) to null
        if (offline) return copy(toast = Toast(OfflineText.GESTURES_OFF)) to null
        return copy(busy = true) to group
    }

    /** The undo sent from [from] is answered: a short confirmation, or [failure]; locked until the reload ends. */
    fun undone(from: Opened, failure: Toast?): DetailState =
        if (opened == from) copy(toast = failure ?: Toast(UNDONE)) else this

    /** The relay refused the read, in its words. */
    fun refused(text: String): DetailState = copy(loading = false, refusal = text, busy = false)

    /**
     * The relay could not be read. Only a network failure keeps something on screen: what this screen last read, else
     * the copy the Overview kept ([known], read at [keptAt]). A rejected token is told, never shown as offline.
     */
    companion object {
        const val UNDONE = "Annulé : c’est revenu comme avant."
    }

    fun failed(problem: Problem, known: List<Project>?, keptAt: Long? = null): DetailState {
        if (problem != Problem.Network) return copy(loading = false, problem = problem, offline = false, busy = false)
        if (syncedAt != null && (mission != null || project != null)) return copy(loading = false, offline = true, busy = false)
        val kept = when (opened) {
            is Opened.Project -> known?.firstOrNull { it.id == opened.id }?.let { it to null }
            is Opened.Mission -> known?.firstNotNullOfOrNull { p -> p.missions.firstOrNull { it.id == opened.id }?.let { p to it } }
        } ?: return copy(loading = false, problem = problem, offline = false, busy = false)
        return copy(loading = false, project = kept.first, mission = kept.second, open = null, problem = null,
            offline = true, syncedAt = keptAt, busy = false)
    }
}
