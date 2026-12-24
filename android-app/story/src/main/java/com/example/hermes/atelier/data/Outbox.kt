package com.example.hermes.atelier.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** An idea still on the phone only. [clientId] lets the relay recognise it if it is sent twice. */
@Serializable
data class PendingIdea(val clientId: String, val text: String, val source: String)

/** The ideas waiting for the network, kept through [load] and [save] so they survive the app being closed. */
class Outbox(private val load: suspend () -> String?, private val save: suspend (String) -> Unit) {
    private val list = ListSerializer(PendingIdea.serializer())
    private val writing = Mutex()
    private val sending = Mutex()

    suspend fun all(): List<PendingIdea> = load()?.let { StoryApi.json.decodeFromString(list, it) } ?: emptyList()

    suspend fun add(idea: PendingIdea) = change { it + idea }

    /** Sends what waits, in order. Without the network it stops there; a refused idea stays and lets the others go. */
    suspend fun flush(send: suspend (PendingIdea) -> Unit) = sending.withLock {
        for (idea in all()) {
            try {
                send(idea)
            } catch (_: StoryApi.Refused) {
                continue
            }
            change { waiting -> waiting.filter { it.clientId != idea.clientId } }
        }
    }

    private suspend fun change(edit: (List<PendingIdea>) -> List<PendingIdea>) =
        writing.withLock { save(StoryApi.json.encodeToString(list, edit(all()))) }
}
