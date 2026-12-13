package com.example.hermes.tdah.offline

import com.example.hermes.tdah.NowState
import com.example.hermes.tdah.OverviewState
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.data.Item
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

// Spec §9: when the relay is down, say so, keep what was already synced readable, and disable (never fake) the
// gestures that need the relay or the agent. Only an unreachable relay is "offline": a rejected token still asks
// the person to fix the connection.

fun NowState.loaded(data: NowData, at: Long): NowState =
    copy(loading = false, home = data.home, stillToDo = data.stillToDo, problem = null, syncedAt = at, offline = false)

/** What is on screen if it was read, else what was kept on the phone, else the problem. */
fun NowState.failed(problem: Problem, cached: Snapshot<NowData>?): NowState {
    if (problem != Problem.Network) return copy(loading = false, problem = problem, offline = false)
    val home = home
    val shown = if (home != null && syncedAt != null) Snapshot(NowData(home, stillToDo), syncedAt) else cached
        ?: return copy(loading = false, problem = problem, offline = false)
    return loaded(shown.value, shown.savedAt).copy(offline = true)
}

/** Done, Postpone, Abandon: the relay writes them. */
val NowState.canTriage: Boolean get() = !busy && !offline

/** Triage together, choose another, ask for the next action: the agent works through the relay. */
val NowState.canAskAgent: Boolean get() = !offline

fun OverviewState.loaded(items: List<Item>, at: Long): OverviewState =
    copy(loading = false, items = items, problem = null, syncedAt = at, offline = false)

fun OverviewState.failed(problem: Problem, cached: Snapshot<List<Item>>?): OverviewState {
    if (problem != Problem.Network) return copy(loading = false, problem = problem, offline = false)
    val shown = syncedAt?.let { Snapshot(items, it) } ?: cached
        ?: return copy(loading = false, problem = problem, offline = false)
    return loaded(shown.value, shown.savedAt).copy(offline = true)
}

/** The words of the unavailable banner (mock-ups `*-hors-ligne`). */
object OfflineText {
    const val NOW_TITLE = "Pas de réseau"
    const val NOW_BODY = "Tout reste lisible ici."
    const val OVERVIEW_TITLE = "Réseau indisponible"
    const val OVERVIEW_BODY = "Ce qui est sur ton téléphone reste lisible. Aucune mission n’est présentée comme en cours."
    /** Next to a disabled gesture: why, and when it comes back. */
    const val GESTURES_OFF = "Indisponible hors ligne : ça revient avec le réseau."
    const val CHAT_OFF = "L’agent est injoignable hors ligne. Ton texte reste ici."

    private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.FRENCH)
    private val clock = DateTimeFormatter.ofPattern("HH:mm")

    fun lastSync(savedAt: Long, now: Long, zone: ZoneId): String {
        val saved = Instant.ofEpochMilli(savedAt).atZone(zone)
        val days = ChronoUnit.DAYS.between(saved.toLocalDate(), Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
        val time = saved.format(clock)
        return when (days) {
            0L -> "Dernière mise à jour à $time"
            1L -> "Dernière mise à jour hier à $time"
            else -> "Dernière mise à jour le ${saved.format(shortDay)} à $time"
        }
    }
}
