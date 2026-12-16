package com.example.hermes.tdah.project

import com.example.hermes.tdah.data.Project
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which screen a tapped project opens, from the projects the Overview already holds (live or offline snapshot). */
class ProjectDetailTest {
    private val idea = Project(id = "i", title = "Idée", kind = "idea", interest = "Oui")
    private val office = Project(id = "r", title = "Bureau", kind = "real_world")
    private val site = Project(id = "d", title = "Site", kind = "digital")
    private val all = listOf(idea, office, site)

    @Test
    fun anIdeaOpensItsSheet() {
        assertEquals(ProjectDetail.Idea(IdeaSheet.of(idea)), ProjectDetail.of(all, "i"))
    }

    @Test
    fun aRealWorldProjectOpensItsPlan() {
        assertEquals(ProjectDetail.RealWorld(Plan.of(office)), ProjectDetail.of(all, "r"))
    }

    @Test
    fun aDigitalProjectOrAnUnknownKindIsNotOpenedHere() {
        assertNull(ProjectDetail.of(all, "d"))
        assertNull(ProjectDetail.of(listOf(Project(id = "x", title = "X", kind = "other")), "x"))
    }

    @Test
    fun aProjectNotHeldOrNoProjectsAtAllOpensNothing() {
        assertNull(ProjectDetail.of(all, "missing"))
        assertNull(ProjectDetail.of(null, "i"))
    }
}
