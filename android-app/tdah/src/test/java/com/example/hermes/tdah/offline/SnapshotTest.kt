package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.NextAction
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
        val saved = Snapshot(listOf(garage, delegated), savedAt = 42)
        assertEquals(saved, Snapshot.decodeOverview(Snapshot.encodeOverview(saved)))
    }

    @Test
    fun nothingSavedOrAnUnreadableFileGivesNothing() {
        assertNull(Snapshot.decodeNow(null))
        assertNull(Snapshot.decodeNow("not json"))
        assertNull(Snapshot.decodeOverview("{\"value\":12}"))
    }
}
