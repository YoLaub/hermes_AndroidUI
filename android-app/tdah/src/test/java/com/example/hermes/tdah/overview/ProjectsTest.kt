package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Projects section of the Overview: every project, its kind and state, its missions with their status. */
class ProjectsTest {
    private fun project(id: String, kind: String = "digital", state: String = "exploring", total: Int = 0,
                        done: Int = 0, missions: List<Mission> = emptyList()) =
        Project(id = id, title = "Projet $id", kind = kind, state = state, stepsTotal = total, stepsDone = done,
            missions = missions)

    private fun mission(id: String, status: String, reason: String? = null, result: String? = null,
                        verified: Boolean = false) =
        Mission(id = id, goal = "But $id", status = status, statusReason = reason, result = result,
            resultVerified = verified)

    @Test
    fun everyProjectIsListedNoneFilteredOut() {
        val all = listOf(project("a", state = "abandoned"), project("b", state = "done"), project("c"),
            project("d", kind = "idea", state = "planned"), project("e", kind = "real_world", state = "delegated"))
        assertEquals(listOf("a", "b", "c", "d", "e"), Projects.of(all).map { it.id })
        assertEquals("Projet a", Projects.of(all).first().title)
    }

    @Test
    fun eachProjectSaysItsKindAndState() {
        val details = Projects.of(listOf(
            project("i", kind = "idea"),
            project("d", kind = "digital", state = "delegated"),
            project("x", kind = "digital", state = "abandoned"),
            project("f", kind = "idea", state = "done"),
        )).map { it.detail }
        assertEquals(listOf("Idée · à explorer", "Projet numérique · confié à l’agent", "Projet numérique · abandonné",
            "Idée · terminé"), details)
    }

    @Test
    fun aRealWorldProjectSaysHowManyStepsAreDone() {
        val details = Projects.of(listOf(
            project("a", kind = "real_world", state = "planned", total = 5, done = 2),
            project("b", kind = "real_world", state = "planned", total = 3, done = 1),
            project("c", kind = "real_world", state = "planned", total = 1, done = 0),
            project("d", kind = "real_world"),
        )).map { it.detail }
        assertEquals(listOf("Projet réel · planifié · 2 étapes sur 5", "Projet réel · planifié · 1 étape sur 3",
            "Projet réel · planifié · 0 étape sur 1", "Projet réel · à explorer · pas encore d’étape"), details)
    }

    @Test
    fun missionsAreListedUnderTheirProjectWithAStatusChip() {
        val row = Projects.of(listOf(project("p", missions = listOf(
            mission("1", "todo"), mission("2", "running", "Je rédige"), mission("3", "needs_decision", "Quel ton ?"),
            mission("4", "blocked", "Autorisation manquante : document.write"), mission("5", "done", "Prête"),
            mission("6", "failed", "Le site ne répond pas"),
        )))).single()
        assertEquals(listOf("But 1", "But 2", "But 3", "But 4", "But 5", "But 6"), row.missions.map { it.goal })
        assertEquals(listOf("todo", "running", "needs_decision", "blocked", "done", "failed"), row.missions.map { it.status })
        assertEquals(listOf("À faire", "En cours", "Attend ma décision", "Bloquée", "Terminée", "Échouée"),
            row.missions.map { it.chip })
    }

    @Test
    fun aMissionThatWaitsForThePersonShowsItsReason() {
        val missions = Projects.of(listOf(project("p", missions = listOf(
            mission("d", "needs_decision", "Quel ton pour la lettre ?"),
            mission("b", "blocked", "Autorisation manquante : document.write"),
            mission("r", "running", "Je rédige"),
            mission("n", "needs_decision"),
        )))).single().missions
        assertEquals("Quel ton pour la lettre ?", missions[0].detail)
        assertEquals("Autorisation manquante : Écrire le document de la mission", missions[1].detail)
        assertTrue(missions[0].needsYou)
        assertTrue(missions[1].needsYou)
        assertFalse(missions[2].needsYou)
        assertEquals("Je rédige", missions[2].detail)
        assertNull(missions[3].detail)
    }

    @Test
    fun aDoneMissionSaysWhetherItsResultIsChecked() {
        val missions = Projects.of(listOf(project("p", missions = listOf(
            mission("v", "done", "Prête", result = "La lettre", verified = true),
            mission("u", "done", "Prête", result = "La lettre"),
        )))).single().missions
        assertEquals("Prête · résultat vérifié", missions[0].detail)
        assertEquals("Prête · résultat à vérifier", missions[1].detail)
    }

    @Test
    fun offlineNoMissionIsPresentedAsCurrent() {
        val missions = Projects.of(listOf(project("p", missions = listOf(
            mission("r", "running", "Je rédige"), mission("d", "needs_decision", "Quel ton ?"),
        ))), offline = true).single().missions
        assertEquals(listOf("unknown", "unknown"), missions.map { it.status })
        assertEquals(listOf("État inconnu", "État inconnu"), missions.map { it.chip })
        assertEquals("Dernier état connu : en cours · Je rédige", missions[0].detail)
        assertEquals("Dernier état connu : attend ma décision · Quel ton ?", missions[1].detail)
        assertTrue(missions[1].needsYou)
    }

    @Test
    fun anUnknownKindStateOrStatusIsSaidInFrenchNotAsARawKey() {
        val row = Projects.of(listOf(project("p", kind = "garden", state = "paused",
            missions = listOf(mission("m", "sleeping", "Attente"))))).single()
        assertEquals("Projet · état inconnu", row.detail)
        assertEquals(Projects.UNKNOWN, row.missions.single().status)
        assertEquals("État inconnu", row.missions.single().chip)
        assertEquals("Attente", row.missions.single().detail)
    }

    @Test
    fun noProjectGivesAShortLine() {
        assertEquals("Aucun projet pour l’instant.", Projects.note(emptyList()))
        assertTrue(Projects.of(emptyList()).isEmpty())
        assertNull(Projects.note(listOf(project("a"))))
    }

    @Test
    fun projectsThatCouldNotBeReadAreNeverShownAsNoProject() {
        assertEquals("Projets indisponibles pour l’instant.", Projects.note(null))
        assertTrue(Projects.of(null).isEmpty())
    }
}
