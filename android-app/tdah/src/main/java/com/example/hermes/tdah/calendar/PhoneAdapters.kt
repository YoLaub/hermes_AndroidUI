package com.example.hermes.tdah.calendar

import com.example.hermes.core.calendar.CalendarInfo
import com.example.hermes.core.calendar.CalendarWriter
import com.example.hermes.core.calendar.EventFacts
import com.example.hermes.tdah.data.CalendarEvent
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.data.TdahSettings

/** The relay side of [AppointmentFlow], through the TDAH token. */
class RelayAppointments(private val api: TdahApi) : AppointmentRelay {
    override suspend fun claim(id: String): CalendarEvent = api.claimAppointment(id)
    override suspend fun report(id: String, outcome: String, detail: String?) = api.reportAppointment(id, outcome, detail)
    override suspend fun cancelled(id: String) = api.reportAppointmentCancelled(id)
}

/** The phone's calendar through :hermes-core's writer. Needs a device check: not unit-testable on the JVM. */
class WriterCalendar(private val writer: CalendarWriter) : PhoneCalendar {
    override fun hasPermission() = writer.hasPermission()
    override fun primaryWritableCalendar(): CalendarInfo? = writer.primaryWritableCalendar()
    override fun insert(calendarId: Long, title: String, startMs: Long, endMs: Long, location: String?,
                        timeZoneId: String): Long? = writer.insert(calendarId, title, startMs, endMs, location, timeZoneId)
    override fun readEvent(id: Long): EventFacts? = writer.readEvent(id)
    override fun delete(id: Long): Int = writer.delete(id)
}

/** The records in the app's DataStore, each change one atomic edit. */
class StoredAppointments(private val settings: TdahSettings) : AppointmentMemory {
    override suspend fun all() = AppointmentRecords.decode(settings.appointments())

    override suspend fun put(id: String, record: LocalAppointment) = settings.editAppointments {
        AppointmentRecords.encode(AppointmentRecords.decode(it) + (id to record))
    }

    override suspend fun forget(id: String) = settings.editAppointments {
        AppointmentRecords.encode(AppointmentRecords.decode(it) - id)
    }
}
