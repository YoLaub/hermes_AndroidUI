package com.example.hermes.tdah.remind

import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.offline.NowData
import com.example.hermes.tdah.offline.OverviewData
import com.example.hermes.tdah.offline.Snapshot

/** What the planner reads: the items (with their state) and the next action's item, if any. */
data class ReminderData(val items: List<Item>, val nextAction: Item?)

/** Where the reminder check reads from (spec §8.1): the relay when it answers, otherwise the last snapshot. */
object ReminderSource {
    /**
     * [fresh]: the relay's answer. A rejected token reminds nothing (the person pastes a new one first); any other
     * failure falls back to [kept], the snapshot the app saved last.
     */
    fun choose(fresh: Result<ReminderData>, kept: () -> ReminderData?): ReminderData? = fresh.fold(
        onSuccess = { it },
        onFailure = { if (it is TdahApi.TokenRejected) null else kept() },
    )

    /** The Overview's items and the Now screen's next action, as last read; null when the app kept neither. */
    fun fromSnapshots(now: Snapshot<NowData>?, overview: Snapshot<OverviewData>?): ReminderData? {
        if (now == null && overview == null) return null
        return ReminderData(overview?.value?.items.orEmpty(), now?.value?.home?.nextAction?.item)
    }
}
