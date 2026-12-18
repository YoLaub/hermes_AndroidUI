package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Project

/** One shape of the Overview map: [name] then its short [line]; [spoken] is what TalkBack reads. */
sealed interface MapShape {
    /** Unique on one map. */
    val key: String
    val name: String
    val line: String?
    /** A dashed outline: the abandoned zone, or a project read from the phone's snapshot. */
    val dashed: Boolean
    val spoken: String

    /**
     * A group of the list: its [section] (as [Section.state]), its name and its [count] said in [line], never the
     * items' titles.
     */
    data class Zone(val section: String, override val name: String, override val line: String, val count: Int) :
        MapShape {
        override val key get() = section
        override val dashed get() = section == "abandoned"
        override val spoken get() = "$name, $line"
    }

    /**
     * A project: its title, its state in short ([line]) and, when it has missions, the chip of the one that most
     * needs the person ([chip], [chipStatus] the key of its look). [lastKnown]: read from the snapshot (offline).
     */
    data class ProjectShape(val id: String, override val name: String, override val line: String?,
                            val chip: String?, val chipStatus: String?, val lastKnown: Boolean) : MapShape {
        override val key get() = "project:$id"
        override val dashed get() = lastKnown
        override val spoken get() = listOfNotNull(name, line, chip).joinToString(", ")
    }
}

/** What a tap on the map opens (spec §12.6). */
sealed interface MapTap {
    /** The list view, scrolled to this section ([Section.state]). */
    data class Section(val state: String) : MapTap

    /** The project's screen, as from the list. */
    data class Project(val id: String) : MapTap
}

/**
 * Spec §12.6: the Overview as a map reads the same data as the list and shows nothing the list does not. One zone per
 * group of the list, with the mock-up's names (« Échéances », « Délégués »…) and a count only; each project as its
 * own shape, its state as the list says it, in short. Active zones first, then the projects, then what is done or
 * abandoned.
 */
object OverviewMap {
    private val names = linkedMapOf(Sections.WAITING to "En attente d’envoi", Sections.DEADLINES to "Échéances",
        "open" to "À faire", Sections.IDEAS to "Idées", "delegated" to "Délégués", "postponed" to "Reportés",
        "done" to "Faits", "abandoned" to "Abandonnés")
    private val afterProjects = setOf("done", "abandoned")
    /** The mission that most needs the person first (spec §4 statuses); an unknown one last. */
    private val urgency = listOf("needs_decision", "blocked", "failed", "running", "todo", "done", Projects.UNKNOWN)
    private val ended = mapOf("done" to "terminé", "abandoned" to "abandonné")

    /** [sections]: the list's ([Sections.of]); [projects]: null when the list shows none (not read). */
    fun shapes(sections: List<Section>, projects: List<Project>?, offline: Boolean): List<MapShape> {
        val zones = names.mapNotNull { (state, name) ->
            sections.firstOrNull { it.state == state }?.let { MapShape.Zone(state, name, count(state, it.rows.size), it.rows.size) }
        }
        val (late, early) = zones.partition { it.section in afterProjects }
        return early + projects.orEmpty().map { project(it, offline) } + late
    }

    fun tap(shape: MapShape): MapTap = when (shape) {
        is MapShape.Zone -> MapTap.Section(shape.section)
        is MapShape.ProjectShape -> MapTap.Project(shape.id)
    }

    private fun count(state: String, n: Int): String {
        val word = when (state) {
            Sections.WAITING -> "dépôt"
            Sections.DEADLINES -> "proche"
            else -> "élément"
        }
        return "$n $word${if (n > 1) "s" else ""}"
    }

    private fun project(project: Project, offline: Boolean): MapShape.ProjectShape {
        val kind = when (project.kind) {
            "idea" -> "Idée"
            "real_world" -> Projects.steps(project.stepsDone, project.stepsTotal)
            "digital" -> null
            else -> "Projet"
        }
        val line = listOfNotNull(kind, ended[project.state]).joinToString(" · ").ifEmpty { null }
            ?.replaceFirstChar { it.uppercase() }
        val missions = Projects.of(listOf(project), offline).single().missions
        val first = missions.minByOrNull { urgency.indexOf(it.status).let { i -> if (i < 0) urgency.size else i } }
        return MapShape.ProjectShape(project.id, project.title, line, first?.chip, first?.status, offline)
    }
}
