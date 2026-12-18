package com.example.hermes.tdah.project

import com.example.hermes.tdah.data.Project

/** One labelled field of the idea sheet; [explored] false: the field is empty and [text] says so. */
data class IdeaField(val label: String, val text: String, val explored: Boolean)

/**
 * Screen 10 of spec §7 (mock-up `Idee-jardinage`): an idea's concise sheet (spec §4). Every field is shown, an empty
 * one as not yet explored, never hidden. Exploring creates no commitment, so the sheet only reads.
 */
data class IdeaSheet(val title: String, val fields: List<IdeaField>, val promise: String = PROMISE) {
    companion object {
        const val NOT_EXPLORED = "Pas encore exploré."
        const val PROMISE = "Explorer n’engage à rien"

        /** The mind map's branches (spec §12.5), in the order of the sheet's fields. */
        private val BRANCHES = listOf("interest", "benefits", "constraints", "unknowns", "first_action")

        /** The index in [fields] of the map's [branch] (« Voir la rubrique »), null for an unknown one. */
        fun fieldOf(branch: String): Int? = BRANCHES.indexOf(branch).takeIf { it >= 0 }

        fun of(project: Project): IdeaSheet = IdeaSheet(project.title, listOf(
            "Intérêt" to project.interest,
            "Bénéfices" to project.benefits,
            "Contraintes" to project.constraints,
            "Inconnues" to project.unknowns,
            "Première action" to project.firstAction,
        ).map { (label, text) ->
            if (text.isBlank()) IdeaField(label, NOT_EXPLORED, explored = false) else IdeaField(label, text.trim(), true)
        })
    }
}
