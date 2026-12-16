package com.example.hermes.tdah.project

import com.example.hermes.tdah.data.Project

/**
 * What a tapped project opens, read from the projects the Overview already holds (fresh, or its offline snapshot):
 * an idea its sheet (#74), a real-world project its plan (#75). A digital project has its own screen (#76).
 */
sealed interface ProjectDetail {
    data class Idea(val sheet: IdeaSheet) : ProjectDetail
    data class RealWorld(val plan: Plan) : ProjectDetail

    companion object {
        fun of(projects: List<Project>?, id: String): ProjectDetail? {
            val project = projects?.firstOrNull { it.id == id } ?: return null
            return when (project.kind) {
                "idea" -> Idea(IdeaSheet.of(project))
                "real_world" -> RealWorld(Plan.of(project))
                else -> null
            }
        }
    }
}
