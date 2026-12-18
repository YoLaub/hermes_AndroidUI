package com.example.hermes.tdah.project

import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.data.ProjectStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Screen 11 (mock-up `Projet-bureau`): a real-world project's plan, its steps in order, « N étapes sur M ». */
class PlanTest {
    private fun step(id: String, position: Int, state: String = "todo") =
        ProjectStep(id = id, title = "Étape $id", state = state, position = position)

    private fun office(steps: List<ProjectStep>, outcome: String = "", limits: String = "") =
        Project(id = "p2", title = "Aménager le bureau", kind = "real_world", state = "planned", outcome = outcome,
            limits = limits, steps = steps, stepsTotal = steps.size, stepsDone = steps.count { it.state == "done" })

    @Test
    fun theStepsFollowTheRelayPositionsNumberedFromOne() {
        val plan = Plan.of(office(listOf(step("c", 2), step("a", 0, "done"), step("b", 1, "done"))))
        assertEquals(listOf("Étape a", "Étape b", "Étape c"), plan.steps.map { it.title })
        assertEquals(listOf(1, 2, 3), plan.steps.map { it.number })
    }

    @Test
    fun eachStepSaysDoneOrToDo() {
        val plan = Plan.of(office(listOf(step("a", 0, "done"), step("b", 1))))
        assertEquals(listOf(true, false), plan.steps.map { it.done })
        assertEquals(listOf("Terminée", "À faire"), plan.steps.map { it.mark })
    }

    @Test
    fun aStepStateTheAppDoesNotKnowIsSaidInFrenchNotRaw() {
        val plan = Plan.of(office(listOf(step("a", 0, "skipped"))))
        assertEquals("État inconnu", plan.steps.single().mark)
        assertEquals(false, plan.steps.single().done)
    }

    @Test
    fun theFirstStepToDoIsMarkedAsTheNextOne() {
        val plan = Plan.of(office(listOf(step("a", 0, "done"), step("b", 1), step("c", 2))))
        assertEquals(listOf(false, true, false), plan.steps.map { it.next })
    }

    @Test
    fun theCountUsesTheOverviewWording() {
        val steps = listOf(step("a", 0, "done"), step("b", 1, "done"), step("c", 2), step("d", 3), step("e", 4))
        assertEquals("2 étapes sur 5", Plan.of(office(steps)).count)
        assertEquals("pas encore d’étape", Plan.of(office(emptyList())).count)
    }

    @Test
    fun outcomeAndLimitsShowOnlyWhenTheRelayHasThem() {
        val bare = Plan.of(office(emptyList()))
        assertNull(bare.outcome)
        assertNull(bare.limits)
        val framed = Plan.of(office(emptyList(), outcome = "Un bureau rangé", limits = "  "))
        assertEquals("Un bureau rangé", framed.outcome)
        assertNull(framed.limits)
    }

    @Test
    fun thePlanSaysTheAgentStartsNoStepByItself() {
        assertEquals("C’est un plan : l’agent ne lance aucune étape tout seul.", Plan.of(office(emptyList())).note)
        assertEquals("Aménager le bureau", Plan.of(office(emptyList())).title)
    }
}
