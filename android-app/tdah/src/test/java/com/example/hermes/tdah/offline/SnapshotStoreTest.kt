package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.Item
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
}
