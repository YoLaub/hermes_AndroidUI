package com.example.hermes.tdah.calendar

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Where the phone is with one claimed appointment; each stage is saved before the step it guards. */
@Serializable
enum class Stage {
    /** About to claim it from the relay: nothing written in the calendar. */
    @SerialName("claiming") Claiming,
    /** Claimed, about to insert it: the calendar may hold it without the phone knowing its id. */
    @SerialName("writing") Writing,
    /** Inserted, its event id saved; the relay not told yet. */
    @SerialName("written") Written,
    /** Not written; the relay not told yet, with [LocalAppointment.detail]. */
    @SerialName("failed") Failed,
    /** The relay knows it was created: kept so « Annuler » can find it. */
    @SerialName("reported") Reported,
    /** Deleted from the calendar at the person's request; the relay not told yet. */
    @SerialName("deleted") Deleted,
}

/** One appointment as this phone wrote it. [eventId] stays on the phone: it is never sent to the relay. */
@Serializable
data class LocalAppointment(
    val stage: Stage,
    val title: String? = null,
    @SerialName("start_ms") val startMs: Long? = null,
    @SerialName("end_ms") val endMs: Long? = null,
    @SerialName("event_id") val eventId: Long? = null,
    val detail: String? = null,
)

/** The phone's appointment records, by confirmation id, as one JSON text in DataStore. */
object AppointmentRecords {
    private val json = Json
    private val serializer = MapSerializer(String.serializer(), LocalAppointment.serializer())

    fun encode(records: Map<String, LocalAppointment>): String = json.encodeToString(serializer, records)

    /** Unreadable or absent: nothing kept. */
    fun decode(text: String?): Map<String, LocalAppointment> =
        text?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyMap()
}

/** Where the records live (DataStore on the phone, a map in the tests). Each call is one atomic change. */
interface AppointmentMemory {
    suspend fun all(): Map<String, LocalAppointment>
    suspend fun put(id: String, record: LocalAppointment)
    suspend fun forget(id: String)
}
