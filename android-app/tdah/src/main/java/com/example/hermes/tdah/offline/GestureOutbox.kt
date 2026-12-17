package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.now.Postpone
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Faire, Reporter or Abandonner made while the relay could not be reached (spec §12.4): the triage to send, with the
 * item's [expectedUpdatedAt] as read and the toast [message] once it is written; [createdAt] in epoch millis. A
 * postpone keeps the person's choice ([postpone], a [Postpone] name), dated on the day it is sent, rather than a day.
 */
@Serializable
data class QueuedGesture(
    val id: String,
    @SerialName("item_id") val itemId: String,
    val title: String,
    val state: String,
    val reason: String? = null,
    @SerialName("postponed_until") val postponedUntil: String? = null,
    @SerialName("expected_updated_at") val expectedUpdatedAt: String,
    val message: String,
    @SerialName("created_at") val createdAt: Long,
    val postpone: String? = null,
)

/**
 * The gestures kept on the phone until the relay answers, as [CaptureOutbox] keeps drops: on disk before the call
 * returns, one in flight at a time, gone only once the relay answered ([answered]: written, changed or refused).
 * Unlike drops, one in flight stays in [waiting]: it is not done until the relay says so. One gesture per item.
 * Blocking I/O in [add] and [answered]: call them off the main thread.
 */
class GestureOutbox(
    private val store: GestureStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private var all: List<QueuedGesture> = store.load()
    private var inFlight: String? = null
    private val _waiting = MutableStateFlow(all)
    val waiting: StateFlow<List<QueuedGesture>> = _waiting

    /** Null when the item was read without its update time (a newer change could be overwritten) or already waits. */
    @Synchronized
    fun add(item: Item, state: String, reason: String?, postponedUntil: String?, message: String,
            postpone: Postpone? = null): QueuedGesture? {
        val readAt = item.updatedAt ?: return null
        if (all.any { it.itemId == item.id }) return null
        val gesture = QueuedGesture(newId(), item.id, item.title, state, reason, postponedUntil.takeIf { postpone == null },
            readAt, message, now(), postpone?.name)
        store.save(all + gesture)
        all = all + gesture
        _waiting.value = all
        return gesture
    }

    /** The oldest gesture to send now, or null if there is none or one is already in flight. */
    @Synchronized
    fun claim(): QueuedGesture? {
        if (inFlight != null) return null
        return all.firstOrNull()?.also { inFlight = it.id }
    }

    /** The relay answered (written, changed since, or refused): never sent again. Dropped from memory first. */
    @Synchronized
    fun answered(id: String) {
        if (inFlight != id) return
        all = all.filterNot { it.id == id }
        inFlight = null
        _waiting.value = all
        store.save(all)
    }

    /** The relay could not be reached: it waits for the next try. */
    @Synchronized
    fun failed(id: String) {
        if (inFlight == id) inFlight = null
    }
}

/** The kept gestures as one small JSON file in the app's private folder, written through a temporary file. */
class GestureStore(private val dir: File) {
    private val file = File(dir, "tdah_gestures.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(QueuedGesture.serializer())

    /** An unreadable file reads as empty: never a crash. */
    fun load(): List<QueuedGesture> = runCatching {
        file.takeIf { it.exists() }?.readText()?.let { json.decodeFromString(serializer, it) }
    }.getOrNull().orEmpty()

    @Synchronized
    fun save(gestures: List<QueuedGesture>) {
        dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(serializer, gestures))
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw java.io.IOException("gestures not saved")
        }
    }
}
