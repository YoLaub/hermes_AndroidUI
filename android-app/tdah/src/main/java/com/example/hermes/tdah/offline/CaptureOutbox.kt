package com.example.hermes.tdah.offline

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** A capture not yet accepted by the agent; [id] tells it apart so it is sent once; [createdAt] in epoch millis. */
@Serializable
data class PendingCapture(val id: String, val text: String, val createdAt: Long)

/**
 * Spec §9: the captures waiting to reach the agent, kept on the phone until sent. Every change is on disk before the
 * call returns, so a killed app loses nothing. A capture leaves only through [accepted], once the agent took the
 * turn; a failed send keeps it. One capture is in flight at a time, so two triggers never send the same one twice.
 * Blocking I/O in [add] and [accepted]: call them off the main thread.
 */
class CaptureOutbox(
    private val store: OutboxStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private var all: List<PendingCapture> = store.load()
    private var inFlight: String? = null
    private val _waiting = MutableStateFlow(all)
    /** What the screens show as "waiting to send": every kept capture but the one being sent. */
    val waiting: StateFlow<List<PendingCapture>> = _waiting

    @Synchronized
    fun add(text: String): PendingCapture {
        val capture = PendingCapture(newId(), text, now())
        store.save(all + capture)
        all = all + capture
        publish()
        return capture
    }

    /** The oldest capture to send now, or null if there is none or one is already in flight. */
    @Synchronized
    fun claim(): PendingCapture? {
        if (inFlight != null) return null
        val next = all.firstOrNull() ?: return null
        inFlight = next.id
        publish()
        return next
    }

    /**
     * The agent took the turn: the capture is sent, never again in this process. It is dropped from memory before
     * the write, so a failed write (it throws) cannot keep it in flight; only a restart would then send it again.
     */
    @Synchronized
    fun accepted(id: String) {
        if (inFlight != id) return
        all = all.filterNot { it.id == id }
        inFlight = null
        publish()
        store.save(all)
    }

    /** The send did not reach the agent: the capture waits for the next try. */
    @Synchronized
    fun failed(id: String) {
        if (inFlight != id) return
        inFlight = null
        publish()
    }

    private fun publish() {
        _waiting.value = all.filterNot { it.id == inFlight }
    }
}

/** The outbox as one small JSON file in the app's private folder, written through a temporary file. */
class OutboxStore(private val dir: File) {
    private val file = File(dir, "tdah_outbox.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(PendingCapture.serializer())

    /** An unreadable file (older format, cut write) reads as empty: never a crash. */
    fun load(): List<PendingCapture> = runCatching {
        file.takeIf { it.exists() }?.readText()?.let { json.decodeFromString(serializer, it) }
    }.getOrNull().orEmpty()

    @Synchronized
    fun save(captures: List<PendingCapture>) {
        dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(serializer, captures))
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) throw java.io.IOException("outbox not saved")
        }
    }
}
