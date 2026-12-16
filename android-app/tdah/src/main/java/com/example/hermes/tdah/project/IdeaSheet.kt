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
