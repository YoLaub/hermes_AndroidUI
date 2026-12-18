package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.offline.PendingCapture
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §12.6: the map shows the list's groups as zones (name and count) and each project as its own shape. */
class OverviewMapTest {
    private val sunday = LocalDate.of(2026, 12, 13)

    private fun item(title: String, state: String = "open", due: String? = null, kind: String = "task") =
        Item(id = title, kind = kind, title = title, dueAt = due, state = state)

    private fun project(id: String, kind: String = "digital", state: String = "exploring", total: Int = 0,
                        done: Int = 0, missions: List<Mission> = emptyList()) =
        Project(id = id, title = "Projet $id", kind = kind, state = state, stepsTotal = total, stepsDone = done,
            missions = missions)

    private fun mission(id: String, status: String) = Mission(id = id, goal = "But $id", status = status)

    private fun zones(items: List<Item>, waiting: List<PendingCapture> = emptyList(), offline: Boolean = false) =
        OverviewMap.shapes(Sections.of(items, sunday, offline, waiting = waiting), null, offline)
            .filterIsInstance<MapShape.Zone>()

    @Test
    fun oneZonePerGroupOfTheListWithTheMockUpsNames() {
        val all = listOf(item("a", due = "2026-12-15"), item("b"), item("i", kind = "idea"), item("d", "delegated"),
            item("p", "postponed"), item("f", "done"), item("x", "abandoned"))
        val waiting = listOf(PendingCapture("c1", "lait", 1L))
        assertEquals(listOf("En attente d’envoi", "Échéances", "À faire", "Idées", "Délégués", "Reportés", "Faits",
            "Abandonnés"), zones(all, waiting).map { it.name })
    }

    @Test
    fun eachZoneSaysItsCountOnlyNeverATitle() {
        val all = listOf(item("a", due = "2026-12-15"), item("b", due = "2026-12-16"), item("c"),
            item("x", "abandoned"))
        val zones = zones(all, listOf(PendingCapture("c1", "lait", 1L), PendingCapture("c2", "pain", 2L)))
        assertEquals(listOf("2 dépôts", "2 proches", "3 éléments", "1 élément"), zones.map { it.line })
        assertEquals(listOf("1 proche"), zones(listOf(item("a", due = "2026-12-15"))).take(1).map { it.line })
        assertEquals(listOf("1 dépôt"), zones(emptyList(), listOf(PendingCapture("c1", "lait", 1L))).map { it.line })
        val titled = zones(listOf(item("Relire le devis", due = "2026-12-15")), listOf(PendingCapture("c1", "Acheter du lait", 1L)))
        val words = titled.joinToString(" ") { "${it.name} ${it.line} ${it.spoken}" }
        assertFalse(words.contains("devis") || words.contains("lait"))
    }

    @Test
    fun aZoneKnowsTheListSectionItOpens() {
        assertEquals(listOf(Sections.DEADLINES, "open", "abandoned"),
            zones(listOf(item("a", due = "2026-12-15"), item("x", "abandoned"))).map { it.section })
    }

    @Test
    fun noGroupNoZone() {
        assertTrue(OverviewMap.shapes(emptyList(), emptyList(), offline = false).isEmpty())
    }

    @Test
    fun projectsComeAfterTheActiveZonesAndBeforeDoneAndAbandoned() {
        val shapes = OverviewMap.shapes(Sections.of(listOf(item("b"), item("x", "abandoned"), item("f", "done")),
            sunday), listOf(project("p")), offline = false)
        assertEquals(listOf("open", "project:p", "done", "abandoned"), shapes.map { it.key })
    }

    @Test
    fun aProjectSaysItsStateAsTheListShortly() {
        val shapes = OverviewMap.shapes(emptyList(), listOf(
            project("r", kind = "real_world", total = 5, done = 2),
            project("i", kind = "idea"),
            project("d"),
            project("n", kind = "real_world"),
            project("z", kind = "idea", state = "abandoned"),
            project("t", state = "done"),
            project("u", kind = "someday"),
            project("v", kind = "someday", state = "abandoned"),
        ), offline = false).filterIsInstance<MapShape.ProjectShape>()
        assertEquals(listOf("2 étapes sur 5", "Idée", null, "Pas encore d’étape", "Idée · abandonné", "Terminé", "Projet",
            "Projet · abandonné"),
            shapes.map { it.line })
        assertEquals("Projet r", shapes.first().name)
        assertEquals("r", shapes.first().id)
    }

    @Test
    fun aProjectShowsTheMissionThatMostNeedsThePerson() {
        val shapes = OverviewMap.shapes(emptyList(), listOf(
            project("a", missions = listOf(mission("m1", "running"), mission("m2", "needs_decision"))),
            project("b", missions = listOf(mission("m3", "done"), mission("m4", "blocked"))),
            project("c", missions = listOf(mission("m5", "done"), mission("m6", "running"))),
            project("d"),
        ), offline = false).filterIsInstance<MapShape.ProjectShape>()
        assertEquals(listOf("Attend ma décision", "Bloquée", "En cours", null), shapes.map { it.chip })
        assertEquals(listOf("needs_decision", "blocked", "running", null), shapes.map { it.chipStatus })
    }

    @Test
    fun offlineAMissionIsNeverShownAsCurrent() {
        val shape = OverviewMap.shapes(emptyList(), listOf(project("a", missions = listOf(mission("m", "running")))),
            offline = true).filterIsInstance<MapShape.ProjectShape>().single()
        assertEquals("État inconnu", shape.chip)
        assertEquals(Projects.UNKNOWN, shape.chipStatus)
        assertTrue(shape.lastKnown)
    }

    @Test
    fun projectsNotReadShowNoShape() {
        assertTrue(OverviewMap.shapes(emptyList(), null, offline = false).isEmpty())
    }

    @Test
    fun talkBackReadsTheNameThenItsLines() {
        val shapes = OverviewMap.shapes(Sections.of(listOf(item("a", due = "2026-12-15")), sunday), listOf(
            project("r", kind = "real_world", total = 5, done = 2),
            project("d", missions = listOf(mission("m", "needs_decision"))),
            project("e"),
        ), offline = false)
        assertEquals(listOf("Échéances, 1 proche", "À faire, 1 élément", "Projet r, 2 étapes sur 5",
            "Projet d, Attend ma décision", "Projet e"), shapes.map { it.spoken })
    }

    @Test
    fun aZoneTapOpensItsListSectionAProjectTapItsScreen() {
        val shapes = OverviewMap.shapes(Sections.of(listOf(item("x", "abandoned")), sunday), listOf(project("p")),
            offline = false)
        assertEquals(listOf(MapTap.Project("p"), MapTap.Section("abandoned")), shapes.map(OverviewMap::tap))
    }

    @Test
    fun onlyTheAbandonedZoneIsDashed() {
        val shapes = zones(listOf(item("b"), item("x", "abandoned")))
        assertEquals(listOf(false, true), shapes.map { it.dashed })
    }
}
