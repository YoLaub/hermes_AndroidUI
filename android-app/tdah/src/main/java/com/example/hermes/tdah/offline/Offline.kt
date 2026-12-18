package com.example.hermes.tdah.offline

import com.example.hermes.tdah.NowState
import com.example.hermes.tdah.OverviewState
import com.example.hermes.tdah.Problem
import com.example.hermes.tdah.agent.TdahClient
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

/** Triage together, choose another, ask for the next action: the agent works through the WebUI and the relay. */
val NowState.canAskAgent: Boolean get() = !offline && !agentDown

/** Under an agent gesture turned off: why. The relay being down says more, so it wins. */
val NowState.agentOffReason: String?
    get() = when {
        offline -> OfflineText.GESTURES_OFF
        agentDown -> OfflineText.AGENT_OFF
        else -> null
    }

/** The banner of the Now screen, if something cannot be reached. */
val NowState.banner: Banner?
    get() = when {
        offline -> Banner(OfflineText.NOW_TITLE, OfflineText.NOW_BODY, syncedAt)
        agentDown -> Banner(OfflineText.AGENT_TITLE, OfflineText.NOW_AGENT_BODY, null)
        else -> null
    }

/** What a banner says; [syncedAt] adds the time of the data kept on the phone. */
data class Banner(val title: String, val body: String, val syncedAt: Long?)

/**
 * A failure of the network kind: nothing answered (no route, refused, timeout) or the server behind the proxy is down
 * (5xx). A rejection (401, other 4xx) or a bug is not "unreachable": it is reported as an error, not hidden.
 */
object Unreachable {
    fun of(error: Throwable): Boolean = when (error) {
        is TdahClient.HttpFailure -> error.code >= 500
        is java.net.SocketException, is java.net.UnknownHostException, is java.net.SocketTimeoutException,
        is java.io.InterruptedIOException, is javax.net.ssl.SSLException -> true
        else -> false
    }
}

fun OverviewState.loaded(data: OverviewData, at: Long): OverviewState =
    copy(loading = false, items = data.items, projects = data.projects, problem = null, syncedAt = at, offline = false)

fun OverviewState.failed(problem: Problem, cached: Snapshot<OverviewData>?): OverviewState {
    if (problem != Problem.Network) return copy(loading = false, problem = problem, offline = false)
    val shown = syncedAt?.let { Snapshot(OverviewData(items, projects), it) } ?: cached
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
    /** The Agent tab without the relay: the composer is off, drops wait on the phone (#65 C1). */
    const val CHAT_OFF = "Tes dépôts restent sur ce téléphone et partent dès que le réseau revient."
    /** Mock-up `Main`, the unavailability banner. */
    const val AGENT_TITLE = "L’agent est injoignable"
    const val NOW_AGENT_BODY = "Faire, Reporter et Abandonner marchent. Ce qui passe par l’agent attend qu’il réponde."
    const val CHAT_AGENT_BODY = "Tes dépôts restent sur ce téléphone et partent dès qu’il répond."
    const val AGENT_OFF = "Indisponible tant que l’agent ne répond pas."
    /** The chip of a capture kept on the phone (mock-up `Main`). */
    const val WAITING = "En attente d’envoi"

    /**
     * A drop kept on the phone (spec §9), in the words of the mock-up « Vue d’ensemble, hors ligne »: it leaves when
     * the network comes back, or, with the network up, when the agent answers.
     */
    fun kept(relayDown: Boolean): String =
        "Gardé sur ce téléphone, il part dès que ${if (relayDown) "le réseau revient" else "l’agent répond"}."

    /** In the capture sheet when the agent cannot be reached: the drop is kept and leaves later. */
    fun captureNote(relayDown: Boolean, agentDown: Boolean): String? = if (relayDown || agentDown) kept(relayDown) else null

    fun waitingCount(count: Int): String? = when {
        count <= 0 -> null
        count == 1 -> "1 dépôt en attente d’envoi"
        else -> "$count dépôts en attente d’envoi"
    }

    /** The banner of the Agent tab: the relay down (no network) says more than the agent down, so it wins. */
    fun chatBanner(relayDown: Boolean, agentDown: Boolean): Banner? = when {
        relayDown -> Banner(NOW_TITLE, CHAT_OFF, null)
        agentDown -> Banner(AGENT_TITLE, CHAT_AGENT_BODY, null)
        else -> null
    }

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
