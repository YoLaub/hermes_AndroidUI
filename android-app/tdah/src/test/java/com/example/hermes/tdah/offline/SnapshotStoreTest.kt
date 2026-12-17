package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.IdeaMap
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.MapBranch
import com.example.hermes.tdah.data.MapNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The snapshots survive an app restart: written to files, read back by a new store on the same folder. */
class SnapshotStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun whatWasSavedIsReadBackByANewStore() {
        val now = Snapshot(NowData(Home(toTriage = 1), stillToDo = false), savedAt = 7)
        val overview = Snapshot(OverviewData(listOf(Item(id = "i", kind = "idea", title = "Semis"))), savedAt = 8)
        SnapshotStore(folder.root).apply { saveNow(now); saveOverview(overview) }

        val restarted = SnapshotStore(folder.root)
        assertEquals(now, restarted.now())
        assertEquals(overview, restarted.overview())
    }

    @Test
    fun nothingSavedYetAndClearedGiveNothing() {
        val store = SnapshotStore(folder.root)
        assertNull(store.now())
        store.saveNow(Snapshot(NowData(Home(), stillToDo = false), savedAt = 1))
        store.saveOverview(Snapshot(OverviewData(emptyList()), savedAt = 1))
        store.clear()
        assertNull(store.now())
        assertNull(store.overview())
    }

    // ── Mind maps (issue #105): the last map read of each idea, so it stays visible offline ──

    private val garden = IdeaMap("p1", "Jardin", count = 1,
        branches = listOf(MapBranch("unknowns", "Inconnues", listOf(MapNode("n1", "Photos ?")))))

    @Test
    fun eachIdeasLastMapIsReadBackByANewStore() {
        val office = IdeaMap("p2", "Bureau")
        SnapshotStore(folder.root).apply {
            saveMap("p1", Snapshot(garden, savedAt = 5))
            saveMap("p2", Snapshot(office, savedAt = 6))
            saveMap("p1", Snapshot(garden.copy(count = 0, branches = emptyList()), savedAt = 9))
        }
        val restarted = SnapshotStore(folder.root)
        assertEquals(Snapshot(garden.copy(count = 0, branches = emptyList()), savedAt = 9), restarted.map("p1"))
        assertEquals(Snapshot(office, savedAt = 6), restarted.map("p2"))
        assertNull(restarted.map("p3"))
    }

    @Test
    fun theMapsGoWithTheOtherSnapshotsAndAnUnreadableFileIsNoMap() {
        val store = SnapshotStore(folder.root)
        store.saveMap("p1", Snapshot(garden, savedAt = 5))
        store.clear()
        assertNull(store.map("p1"))
        java.io.File(folder.root, "tdah_maps.json").writeText("not json")
        assertNull(store.map("p1"))
        store.saveMap("p1", Snapshot(garden, savedAt = 7))
        assertEquals(Snapshot(garden, savedAt = 7), store.map("p1"))
    }
}
