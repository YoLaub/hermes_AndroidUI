package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.IdeaMap
import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.data.Project
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** What the Now screen shows, as last read from the relay. */
@Serializable
data class NowData(val home: Home, val stillToDo: Boolean)

/**
 * What the Overview shows, as last read from the relay: the items and the projects with their missions. [projects]
 * is null when they could not be read while the items could: said as such, never shown as "no project".
 */
@Serializable
data class OverviewData(val items: List<Item>, val projects: List<Project>? = emptyList()) {
    companion object {
        /**
         * A failed projects read alone does not fail the Overview: the items still show, and the [previous] projects
         * (the last known ones) stay; null only when none were ever known.
         */
        fun of(items: List<Item>, projects: Result<List<Project>>, previous: List<Project>? = null): OverviewData =
            OverviewData(items, projects.getOrNull() ?: previous)
    }
}

/** The last data the relay gave, and when (epoch millis): kept on the phone so it stays readable offline (spec §9). */
@Serializable
data class Snapshot<T>(val value: T, val savedAt: Long) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val now = serializer(NowData.serializer())
        private val overview = serializer(OverviewData.serializer())
        /** The Overview as kept before projects (#77): the items alone; its projects are unknown (null). */
        private val itemsOnly = serializer(ListSerializer(Item.serializer()))

        fun encodeNow(snapshot: Snapshot<NowData>): String = json.encodeToString(now, snapshot)
        fun decodeNow(text: String?): Snapshot<NowData>? = decode(now, text)
        fun encodeOverview(snapshot: Snapshot<OverviewData>): String = json.encodeToString(overview, snapshot)
        fun decodeOverview(text: String?): Snapshot<OverviewData>? = decode(overview, text)
            ?: decode(itemsOnly, text)?.let { Snapshot(OverviewData(it.value, projects = null), it.savedAt) }

        /** Each idea's last map read (spec §12.5), by its id. */
        private val maps = MapSerializer(String.serializer(), serializer(IdeaMap.serializer()))

        fun encodeMaps(kept: Map<String, Snapshot<IdeaMap>>): String = json.encodeToString(maps, kept)
        fun decodeMaps(text: String?): Map<String, Snapshot<IdeaMap>> =
            text?.let { runCatching { json.decodeFromString(maps, it) }.getOrNull() }.orEmpty()

        /** An unreadable file (older format, cut write) is as good as no file: never a crash. */
        private fun <T> decode(serializer: KSerializer<Snapshot<T>>, text: String?): Snapshot<T>? =
            text?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
    }
}
