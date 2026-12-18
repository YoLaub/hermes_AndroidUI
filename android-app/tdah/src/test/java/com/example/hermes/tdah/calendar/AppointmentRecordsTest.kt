package com.example.hermes.tdah.calendar

import org.junit.Assert.assertEquals
import org.junit.Test

/** What the phone keeps about the appointments it writes (DataStore), so a crash or a cancel finds them again. */
class AppointmentRecordsTest {

    @Test
    fun recordsAreKeptByConfirmationIdInAStableShape() {
        val records = mapOf(
            "c1" to LocalAppointment(Stage.Claiming),
            "c2" to LocalAppointment(Stage.Written, title = "Contrôle technique", startMs = 1000, endMs = 2000, eventId = 42),
            "c3" to LocalAppointment(Stage.Failed, detail = "Aucun calendrier modifiable sur ce téléphone"),
        )
        val text = AppointmentRecords.encode(records)
        assertEquals("""{"c1":{"stage":"claiming"},"c2":{"stage":"written","title":"Contrôle technique",""" +
            """"start_ms":1000,"end_ms":2000,"event_id":42},"c3":{"stage":"failed",""" +
            """"detail":"Aucun calendrier modifiable sur ce téléphone"}}""", text)
        assertEquals(records, AppointmentRecords.decode(text))
    }

    @Test
    fun nothingKeptOrUnreadableIsNothing() {
        assertEquals(emptyMap<String, LocalAppointment>(), AppointmentRecords.decode(null))
        assertEquals(emptyMap<String, LocalAppointment>(), AppointmentRecords.decode("{nope"))
    }
}
