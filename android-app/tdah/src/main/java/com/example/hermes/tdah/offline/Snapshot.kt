package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Home
import com.example.hermes.tdah.data.Item
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What the Now screen shows, as last read from the relay. */
@Serializable
data class NowData(val home: Home, val stillToDo: Boolean)

/** The last data the relay gave, and when (epoch millis): kept on the phone so it stays readable offline (spec §9). */
@Serializable
data class Snapshot<T>(val value: T, val savedAt: Long) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val now = serializer(NowData.serializer())
        private val overview = serializer(ListSerializer(Item.serializer()))

        fun encodeNow(snapshot: Snapshot<NowData>): String = json.encodeToString(now, snapshot)
        fun decodeNow(text: String?): Snapshot<NowData>? = decode(now, text)
        fun encodeOverview(snapshot: Snapshot<List<Item>>): String = json.encodeToString(overview, snapshot)
        fun decodeOverview(text: String?): Snapshot<List<Item>>? = decode(overview, text)

        /** An unreadable file (older format, cut write) is as good as no file: never a crash. */
        private fun <T> decode(serializer: KSerializer<Snapshot<T>>, text: String?): Snapshot<T>? =
            text?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }
    }
}
