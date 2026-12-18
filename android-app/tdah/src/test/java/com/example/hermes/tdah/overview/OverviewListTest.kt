package com.example.hermes.tdah.overview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The list view's lines in order, so a zone of the map can open the list at its own section (spec §12.6). */
class OverviewListTest {
    private fun section(state: String, vararg ids: String, collapsed: Boolean = false) =
        Section(state, state, ids.map { Row(it, it, null) }, collapsed = collapsed)

    private val sections = listOf(section(Sections.WAITING, "w"), section(Sections.DEADLINES, "d1", "d2"),
        section("open", "o"), section("done", "f1", "f2", collapsed = true), section("abandoned", "x"))
    private val projects = listOf(ProjectRow("p", "P", "Idée", emptyList()))

    private fun keys(banner: Boolean = false, status: Boolean = false, read: Boolean = true, opened: Boolean = false,
                     note: String? = null) =
        OverviewList.of(sections, projects, note, read = read, banner = banner, status = status, opened = opened)

    @Test
    fun asTheMockUpWaitingAndDeadlinesThenProjectsThenTheStates() {
        assertEquals(listOf("h-waiting", "waiting-w", "h-deadlines", "deadlines-d1", "deadlines-d2", "h-projects",
            "p-p", "h-open", "open-o", "h-done", "h-abandoned", "abandoned-x"), keys().map { it.key })
    }

    @Test
    fun anOpenedCollapsedSectionShowsItsRows() {
        assertEquals(listOf("h-done", "done-f1", "done-f2"),
            keys(opened = true).map { it.key }.filter { it == "h-done" || it.startsWith("done-") })
    }

    @Test
    fun theBannerTheStatusAndTheProjectsNoteHaveTheirLines() {
        assertEquals(listOf("banner", "status", "h-waiting"), keys(banner = true, status = true).take(3).map { it.key })
        assertEquals(listOf("h-projects", "projects-note", "p-p"),
            keys(note = "Aucun projet").map { it.key }.filter { it.startsWith("p") || it == "h-projects" })
    }

    @Test
    fun projectsShowOnlyOnceRead() {
        assertEquals(emptyList<String>(), keys(read = false).map { it.key }.filter { it.startsWith("p-") || it == "h-projects" })
    }

    @Test
    fun aZoneOpensTheListAtItsSectionsHeader() {
        val entries = keys(banner = true)
        assertEquals(11, OverviewList.indexOf(entries, "abandoned"))
        assertEquals(3, OverviewList.indexOf(entries, Sections.DEADLINES))
        assertNull(OverviewList.indexOf(entries, "postponed"))
    }
}
