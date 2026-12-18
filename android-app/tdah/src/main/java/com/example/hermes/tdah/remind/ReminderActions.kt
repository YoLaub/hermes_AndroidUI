package com.example.hermes.tdah.remind

import com.example.hermes.tdah.now.Postpone
import java.time.LocalDate

/** The actions of a reminder (spec §8.1): « Faire », « Reporter », « Pas aujourd’hui ». */
enum class ReminderAction { Done, Postpone, Pause }

object ReminderActions {
    /** What POST /items/:id/state receives, as the Now screen sends it. */
    data class StateChange(val state: String, val postponedUntil: String?)

    /** What follows an action: the reminder goes away, or the app opens on Now so nothing fails silently. */
    enum class After { Dismiss, OpenApp }

    /** « Reporter » is « Demain » of the Now screen; « Pas aujourd’hui » writes nothing on the relay. */
    fun change(action: ReminderAction, today: LocalDate): StateChange? = when (action) {
        ReminderAction.Done -> StateChange("done", null)
        ReminderAction.Postpone -> StateChange("postponed", Postpone.Tomorrow.date(today))
        ReminderAction.Pause -> null
    }

    /** Before calling the relay: without network or token, the app opens instead; null: go ahead. */
    fun before(online: Boolean, hasToken: Boolean): After? = if (online && hasToken) null else After.OpenApp

    /** After calling the relay: any failure opens the app, where the person sees the item and can try again. */
    fun after(result: Result<*>): After = if (result.isSuccess) After.Dismiss else After.OpenApp
}
