package com.example.hermes.tdah.project

import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.overview.Projects

/** One step of the plan: [number] from 1 in plan order, [mark] the word of its state, [next] the first one to do. */
data class PlanStep(val number: Int, val title: String, val done: Boolean, val mark: String, val next: Boolean)

/**
 * Screen 11 of spec §7 (mock-up `Projet-bureau`): a real-world project's plan, its steps in the relay's order with
 * « N étapes sur M » as on the Overview. A plan, not an execution: the person changes steps through the agent.
 * [outcome] and [limits] are null when the relay has none.
 */
data class Plan(val title: String, val outcome: String?, val limits: String?, val count: String,
                val steps: List<PlanStep>, val note: String = NOTE) {
    companion object {
        const val NOTE = "C’est un plan : l’agent ne lance aucune étape tout seul."
        private val marks = mapOf("done" to "Terminée", "todo" to "À faire")
        private const val UNKNOWN_MARK = "État inconnu"

        fun of(project: Project): Plan {
            val ordered = project.steps.sortedWith(compareBy({ it.position }, { it.id }))
            val next = ordered.indexOfFirst { it.state == "todo" }
            return Plan(
                title = project.title,
                outcome = project.outcome.takeIf { it.isNotBlank() }?.trim(),
                limits = project.limits.takeIf { it.isNotBlank() }?.trim(),
                count = Projects.steps(project.stepsDone, project.stepsTotal),
                steps = ordered.mapIndexed { index, step ->
                    PlanStep(index + 1, step.title, step.state == "done", marks[step.state] ?: UNKNOWN_MARK,
                        next = index == next)
                },
            )
        }
    }
}
