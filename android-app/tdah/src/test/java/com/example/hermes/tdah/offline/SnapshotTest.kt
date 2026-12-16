package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.NextAction
import com.example.hermes.tdah.data.Project
import com.example.hermes.tdah.data.ProjectStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The last Now and Overview the relay gave, kept on the phone so they stay readable offline (spec §9). */
class SnapshotTest {
    private val garage = Item(id = "i1", kind = "task", title = "Appeler le garage", dueAt = "2026-12-17",
        dueUncertainFlag = 1, dueHint = "avant jeudi ?", state = "open")
    private val home = Home(
        nextAction = NextAction(id = "n1", kind = "item", reason = "Le plus proche", chosenBy = "agent", item = garage),
        toTriage = 2, deadlines = listOf(garage), uncertainDeadlines = listOf(garage),
    )

    @Test
    fun theNowScreenComesBackAsItWas() {
        val saved = Snapshot(NowData(home, stillToDo = true), savedAt = 1_765_000_000_000)
        assertEquals(saved, Snapshot.decodeNow(Snapshot.encodeNow(saved)))
    }

    @Test
    fun theOverviewComesBackAsItWas() {
        val delegated = Item(id = "i2", kind = "task", title = "Comparer", state = "delegated", delegatedTo = "agent")
        val saved = Snapshot(OverviewData(listOf(garage, delegated)), savedAt = 42)
        assertEquals(saved, Snapshot.decodeOverview(Snapshot.encodeOverview(saved)))
    }

    @Test
    fun theProjectsComeBackWithTheOverview() {
        val office = Project(id = "p1", title = "Bureau", kind = "real_world", state = "planned",
            steps = listOf(ProjectStep(id = "s1", title = "Vider", state = "done", position = 0)), stepsTotal = 1,
            stepsDone = 1)
        val letter = Project(id = "p2", title = "Lettre", kind = "digital", outcome = "Une lettre", missions = listOf(
            Mission(id = "m1", projectId = "p2", goal = "Rédiger", status = "blocked",
                statusReason = "Autorisation manquante : document.write", hasDocument = true)))
        val saved = Snapshot(OverviewData(listOf(garage), listOf(office, letter)), savedAt = 43)
        assertEquals(saved, Snapshot.decodeOverview(Snapshot.encodeOverview(saved)))
    }

    @Test
    fun anOverviewKeptBeforeProjectsStillReadsWithoutThem() {
        val older = """{"value":[{"id":"i1","kind":"task","title":"Appeler le garage","state":"open"}],"savedAt":9}"""
        val read = Snapshot.decodeOverview(older)!!
        assertEquals(listOf("Appeler le garage"), read.value.items.map { it.title })
        assertNull(read.value.projects) // unknown, not "no project"
        assertEquals(9L, read.savedAt)
    }

    @Test
    fun nothingSavedOrAnUnreadableFileGivesNothing() {
        assertNull(Snapshot.decodeNow(null))
        assertNull(Snapshot.decodeNow("not json"))
        assertNull(Snapshot.decodeOverview("{\"value\":12}"))
    }
}
