package com.example.hermes.tdah.notice

import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.mission.Capabilities
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * What the background check announces (spec §8): only a mission that needs a decision or is blocked, once per
 * (status, reason). The phone remembers, per mission, the key of what it already announced; a mission that leaves
 * those two statuses is forgotten, so its return is announced again.
 */
object MissionNotice {
    /** One notification: [missionId] is the mission its tap opens. */
    data class Notice(val missionId: String, val title: String, val text: String)

    /**
     * The outcome of one check. [notices]: to post now. [remembered] gives what to keep afterwards: the records
     * still current, plus the new ones whose mission id is in [posted] (one not posted is tried again later).
     */
    data class Check(val notices: List<Notice>, private val kept: Map<String, String>,
                     private val fresh: Map<String, String>, private val before: Map<String, String> = emptyMap()) {
        /** Missions announced before that no longer wait on the person (or are gone): their notice is withdrawn. */
        val withdrawn: List<String> get() = before.keys.filter { it !in kept && it !in fresh }

        fun remembered(posted: Set<String>): Map<String, String> = kept + fresh.filterKeys { it in posted }
    }

    /** What the check does after a failed read: [Stop] ends it quietly, [Retry] lets WorkManager try again. */
    enum class AfterFailure { Stop, Retry }

    /** A rejected token stays rejected until the person pastes a new one: retrying would only spin. */
    fun afterFailure(error: Throwable): AfterFailure =
        if (error is TdahApi.TokenRejected) AfterFailure.Stop else AfterFailure.Retry

    /**
     * Whether to ask POST_NOTIFICATIONS now: Android 13+, not granted yet, and only once the relay is set up with a
     * TDAH token (never on the connection screen, when the check could announce nothing).
     */
    fun askPermission(sdk: Int, granted: Boolean, relaySetUp: Boolean): Boolean = sdk >= 33 && !granted && relaySetUp

    private val waitingOnYou = setOf("needs_decision", "blocked")

    /** What identifies one announcement of a mission: its status and its reason. */
    fun key(status: String, reason: String?): String = "$status\n${reason.orEmpty()}"

    /**
     * [projects] null: the relay could not be read. Nothing is announced and nothing is forgotten, since a failure
     * says nothing about the missions.
     */
    fun check(projects: List<Project>?, notified: Map<String, String>): Check {
        if (projects == null) return Check(emptyList(), notified, emptyMap())
        val kept = mutableMapOf<String, String>()
        val fresh = mutableMapOf<String, String>()
        val notices = mutableListOf<Notice>()
        for (project in projects) for (mission in project.missions) {
            if (mission.status !in waitingOnYou) continue
            val key = key(mission.status, mission.statusReason)
            if (notified[mission.id] == key) {
                kept[mission.id] = key
                continue
            }
            fresh[mission.id] = key
            notices += notice(mission.id, project.title, mission.status, mission.statusReason)
        }
        return Check(notices, kept, fresh, notified)
    }

    private fun notice(missionId: String, projectTitle: String, status: String, reason: String?): Notice {
        val decision = status == "needs_decision"
        val title = if (decision) "Une mission attend ta décision" else "Une mission est en pause"
        val given = reason?.takeIf { it.isNotBlank() }?.trim()
        val missing = given?.let(Capabilities::missingKey)
        val why = when {
            missing != null && Capabilities.isKnown(missing) -> "il manque l’autorisation « ${Capabilities.name(missing)} »."
            missing != null -> "il manque une autorisation inconnue ($missing)."
            given != null -> sentenceTail(Capabilities.reason(given))
            decision -> "l’agent attend ta réponse."
            else -> "l’agent ne peut pas avancer seul pour l’instant."
        }
        return Notice(missionId, title, "$projectTitle : $why")
    }

    /** The reason follows « Projet : », as in the mock-up: lower-case start, unless it opens on an acronym. */
    private fun sentenceTail(reason: String): String =
        if (reason.length > 1 && reason[1].isUpperCase()) reason else reason.replaceFirstChar { it.lowercase() }

    private val json = Json
    private val serializer = MapSerializer(String.serializer(), String.serializer())

    fun encode(remembered: Map<String, String>): String = json.encodeToString(serializer, remembered)

    /** Unreadable or absent: nothing remembered (at worst a mission is announced once more). */
    fun decode(text: String?): Map<String, String> =
        text?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyMap()
}
