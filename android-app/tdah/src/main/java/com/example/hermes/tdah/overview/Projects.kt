package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.mission.Capabilities

/**
 * One mission under its project. [status]: the chip's key (the relay's status, or [Projects.UNKNOWN] offline);
 * [detail]: its reason, and for a done one whether its result is checked; [needsYou]: it waits on the person.
 */
data class MissionRow(val id: String, val goal: String, val status: String, val chip: String, val detail: String?,
                      val needsYou: Boolean)

/** One project: [detail] says its kind and state, and for a real-world one how many steps are done. */
data class ProjectRow(val id: String, val title: String, val detail: String, val missions: List<MissionRow>)

/**
 * The Projects section of the Overview (spec §7): every project as the relay lists it, none filtered out, each with
 * its missions. Offline (spec §9) no mission is presented as current: its chip says the state is unknown and its line
 * gives the last known one.
 */
object Projects {
    /** The chip key and word of a status not known: offline, or one this app does not know yet (never a raw key). */
    const val UNKNOWN = "unknown"
    private const val UNKNOWN_CHIP = "État inconnu"
    const val EMPTY = "Aucun projet pour l’instant."
    const val UNAVAILABLE = "Projets indisponibles pour l’instant."

    /** The line in place of the rows: [projects] null could not be read, which is not "no project". */
    fun note(projects: List<Project>?): String? = when {
        projects == null -> UNAVAILABLE
        projects.isEmpty() -> EMPTY
        else -> null
    }

    private val kinds = mapOf("idea" to "Idée", "real_world" to "Projet réel", "digital" to "Projet numérique")
    private val states = mapOf("exploring" to "à explorer", "planned" to "planifié", "delegated" to "confié à l’agent",
        "done" to "terminé", "abandoned" to "abandonné")
    /** The mission statuses in the words of spec §4. */
    private val chips = mapOf("todo" to "À faire", "running" to "En cours", "needs_decision" to "Attend ma décision",
        "blocked" to "Bloquée", "done" to "Terminée", "failed" to "Échouée")
    private val waitingOnYou = setOf("needs_decision", "blocked")

    /** The chip word of a mission status, « État inconnu » for one this app does not know. */
    fun chip(status: String): String = chips[status] ?: UNKNOWN_CHIP

    /** The chip key of a mission status: itself, or [UNKNOWN]. */
    fun statusKey(status: String): String = if (status in chips) status else UNKNOWN

    /** What an offline chip says it last knew (spec §9: a mission is never presented as current). */
    fun lastKnown(status: String): String = "Dernier état connu : " + chip(status).replaceFirstChar { it.lowercase() }

    fun of(projects: List<Project>?, offline: Boolean = false): List<ProjectRow> = projects.orEmpty().map { project ->
        ProjectRow(project.id, project.title, detail(project), project.missions.map { row(it, offline) })
    }

    private fun detail(project: Project): String = listOfNotNull(
        kinds[project.kind] ?: "Projet",
        states[project.state] ?: "état inconnu",
        if (project.kind == "real_world") steps(project.stepsDone, project.stepsTotal) else null,
    ).joinToString(" · ")

    /** « N étapes sur M », also on the plan (#75); French counts 0 and 1 in the singular. */
    fun steps(done: Int, total: Int): String =
        if (total == 0) "pas encore d’étape" else "$done ${if (done <= 1) "étape" else "étapes"} sur $total"

    private fun row(mission: Mission, offline: Boolean): MissionRow {
        val chip = chip(mission.status)
        val status = statusKey(mission.status)
        val reason = mission.statusReason?.takeIf { it.isNotBlank() }?.let(Capabilities::reason)
        val checked = if (mission.status == "done" && mission.result != null)
            if (mission.resultVerified) "résultat vérifié" else "résultat à vérifier" else null
        val known = listOfNotNull(reason, checked).joinToString(" · ").ifEmpty { null }
        val needsYou = mission.status in waitingOnYou
        if (!offline) return MissionRow(mission.id, mission.goal, status, chip, known, needsYou)
        val last = lastKnown(mission.status)
        return MissionRow(mission.id, mission.goal, UNKNOWN, UNKNOWN_CHIP,
            listOfNotNull(last, known).joinToString(" · "), needsYou)
    }
}
