package com.example.hermes.tdah.remind

import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.NextAction
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.offline.NowData
import com.example.hermes.tdah.offline.OverviewData
import com.example.hermes.tdah.offline.Snapshot
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Spec §8.1: the relay is read just before a reminder when the network is there, otherwise the last snapshot. */
class ReminderSourceTest {
    private val call = Item(id = "i1", kind = "task", title = "Appeler", remindAt = "2026-12-17T15:00")
    private val sort = Item(id = "i2", kind = "task", title = "Trier")
    private val home = Home(nextAction = NextAction(id = "n1", kind = "item", reason = "r", chosenBy = "agent", item = sort))
    private val fresh = ReminderData(listOf(call, sort), sort)
    private val kept = ReminderSource.fromSnapshots(Snapshot(NowData(home, false), 1L),
        Snapshot(OverviewData(listOf(call)), 1L))

    @Test
    fun theRelayIsReadFirst() {
        assertEquals(fresh, ReminderSource.choose(Result.success(fresh)) { kept })
    }

    @Test
    fun withoutNetworkTheLastSnapshotIsUsed() {
        assertEquals(kept, ReminderSource.choose(Result.failure(IOException("offline"))) { kept })
    }

    @Test
    fun aRejectedTokenRemindsNothing() {
        assertNull(ReminderSource.choose(Result.failure(TdahApi.TokenRejected())) { kept })
    }

    @Test
    fun theSnapshotsGiveTheOverviewsItemsAndNowsNextAction() {
        assertEquals(ReminderData(listOf(call), sort), kept)
        assertEquals(ReminderData(emptyList(), sort), ReminderSource.fromSnapshots(Snapshot(NowData(home, false), 1L), null))
        assertEquals(ReminderData(listOf(call), null), ReminderSource.fromSnapshots(null, Snapshot(OverviewData(listOf(call)), 1L)))
        assertNull(ReminderSource.fromSnapshots(null, null))
    }
}
