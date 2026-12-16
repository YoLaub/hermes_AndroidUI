package com.example.hermes.tdah.calendar

import com.example.hermes.core.calendar.CalendarInfo
import com.example.hermes.core.calendar.EventFacts
import com.example.hermes.tdah.data.CalendarEvent
import com.example.hermes.tdah.data.TdahApi
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.TimeZone
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * « Valider » on an appointment (spec §5.4, mock-up 12a), step by step: Android's permission, the event checked on the
 * phone, the claim, the insert of exactly the claimed event, each stage saved before the step it guards, the report.
 */
class AppointmentFlowTest {
    private val paris = TimeZone.getTimeZone("Europe/Paris")
    private fun ms(local: String) = ZonedDateTime.of(LocalDateTime.parse(local), paris.toZoneId()).toInstant().toEpochMilli()
    private val now = ms("2026-12-16T10:00")
    private val shown = CalendarEvent("Contrôle technique", "2026-12-17T09:00", "2026-12-17T10:00", "Garage")

    /** Every call any side receives, in order, so the tests read the step order. */
    private val log = mutableListOf<String>()

    private inner class FakeRelay : AppointmentRelay {
        var claimed: CalendarEvent = shown
        var claimError: Exception? = null
        var reportError: Exception? = null
        var cancelError: Exception? = null
        override suspend fun claim(id: String): CalendarEvent {
            log += "relay claim $id"
            claimError?.let { throw it }
            return claimed
        }
        override suspend fun report(id: String, outcome: String, detail: String?) {
            log += "relay report $id $outcome" + (detail?.let { " ($it)" } ?: "")
            reportError?.let { throw it }
        }
        override suspend fun cancelled(id: String) {
            log += "relay cancelled $id"
            cancelError?.let { throw it }
        }
    }

    private inner class FakeCalendar : PhoneCalendar {
        var permission = true
        var calendar: CalendarInfo? = CalendarInfo(7, "Perso")
        var insertedId: Long? = 42
        var held: EventFacts? = null
        var deleted = 1
        override fun hasPermission() = permission
        override fun primaryWritableCalendar(): CalendarInfo? = calendar
        override fun insert(calendarId: Long, title: String, startMs: Long, endMs: Long, location: String?,
                            timeZoneId: String): Long? {
            log += "insert $calendarId $title $startMs $endMs $location $timeZoneId"
            return insertedId
        }
        override fun readEvent(id: Long): EventFacts? { log += "read $id"; return held }
        override fun delete(id: Long): Int { log += "delete $id"; return deleted }
    }

    private inner class FakeMemory : AppointmentMemory {
        val records = linkedMapOf<String, LocalAppointment>()
        override suspend fun all() = records.toMap()
        override suspend fun put(id: String, record: LocalAppointment) { log += "save $id ${record.stage}"; records[id] = record }
        override suspend fun forget(id: String) { log += "forget $id"; records.remove(id) }
    }

    private val relay = FakeRelay()
    private val calendar = FakeCalendar()
    private val memory = FakeMemory()
    private val flow = AppointmentFlow(relay, calendar, memory, zone = { paris }, clock = { now })

    // ── Valider ──────────────────────────────────────────────────────────────

    @Test
    fun withoutAndroidsPermissionNothingLeaves() = runTest {
        calendar.permission = false
        assertEquals(AppointmentFlow.Answer.NeedsPermission, flow.validate("c1", shown))
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun anAppointmentAlreadyPastIsNotClaimed() = runTest {
        val answer = flow.validate("c1", shown.copy(start = "2026-12-16T09:00", end = "2026-12-16T09:30"))
        assertEquals(AppointmentFlow.Answer.Told("Rien n’a été créé : ce rendez-vous est déjà passé. " +
            "Tu peux refuser la demande."), answer)
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun anEventThePhoneRefusesIsNotClaimed() = runTest {
        val answer = flow.validate("c1", shown.copy(end = "2026-12-17T08:00"))
        assertEquals(AppointmentFlow.Answer.Told("Rien n’a été créé : la fin doit être après le début. " +
            "Tu peux refuser la demande."), answer)
        val unreadable = flow.validate("c1", shown.copy(start = "jeudi"))
        assertEquals(AppointmentFlow.Answer.Told("Rien n’a été créé : la date du rendez-vous est illisible. " +
            "Tu peux refuser la demande."), unreadable)
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun validatingClaimsThenWritesThenReportsEachStageSavedFirst() = runTest {
        val answer = flow.validate("c1", shown)
        assertEquals(listOf(
            "save c1 Claiming", "relay claim c1",
            "save c1 Writing", "insert 7 Contrôle technique ${ms("2026-12-17T09:00")} ${ms("2026-12-17T10:00")} Garage Europe/Paris",
            "save c1 Written", "relay report c1 created", "save c1 Reported",
        ), log)
        assertEquals(AppointmentFlow.Answer.Told("Rendez-vous créé — Contrôle technique, jeudi 17 décembre à 9 h"), answer)
        assertEquals(LocalAppointment(Stage.Reported, "Contrôle technique", ms("2026-12-17T09:00"),
            ms("2026-12-17T10:00"), eventId = 42), memory.records["c1"])
        assertTrue("the event id never reaches the relay", log.filter { it.startsWith("relay") }.none { "42" in it })
    }

    @Test
    fun anAppointmentThisPhoneAlreadyHandlesIsNeverValidatedAgain() = runTest {
        for (stage in Stage.values()) {
            memory.records["c1"] = LocalAppointment(stage, "Contrôle technique", ms("2026-12-17T09:00"),
                ms("2026-12-17T10:00"), eventId = 42)
            log.clear()
            assertEquals(AppointmentFlow.Answer.Told(AppointmentFlow.ALREADY_HERE), flow.validate("c1", shown))
            assertEquals("$stage", emptyList<String>(), log)
            assertEquals("$stage", stage, memory.records["c1"]?.stage)
        }
    }

    @Test
    fun thePhoneWritesTheEventTheClaimGaveBack() = runTest {
        relay.claimed = shown.copy(title = "Contrôle technique (garage)", start = "2026-12-17T11:00",
            end = "2026-12-17T11:30", location = null)
        flow.validate("c1", shown)
        assertTrue(log.contains("insert 7 Contrôle technique (garage) ${ms("2026-12-17T11:00")} ${ms("2026-12-17T11:30")} null Europe/Paris"))
    }

    @Test
    fun aRevokedAccessOnTheClaimCreatesNothing() = runTest {
        relay.claimError = TdahApi.Refused("TDAH_NOT_AUTHORISED", "calendar.write revoked")
        val answer = flow.validate("c1", shown)
        assertEquals(AppointmentFlow.Answer.Told(AppointmentFlow.REVOKED), answer)
        assertEquals(listOf("save c1 Claiming", "relay claim c1", "forget c1"), log)
    }

    @Test
    fun anotherRefusalOfTheClaimIsToldInFrenchWithTheRelaysWords() = runTest {
        relay.claimError = TdahApi.Refused("TDAH_NOT_FOUND", "confirmation unknown, already used, rejected or expired")
        val answer = flow.validate("c1", shown) as AppointmentFlow.Answer.Told
        assertEquals("Pas validé : introuvable, déjà traité ou expiré. Le relais dit : « confirmation unknown, " +
            "already used, rejected or expired »", answer.text)
        assertEquals(listOf("save c1 Claiming", "relay claim c1", "forget c1"), log)
    }

    @Test
    fun aClaimWithNoAnswerKeepsItsMarkForLater() = runTest {
        relay.claimError = IOException("down")
        flow.validate("c1", shown)
        assertEquals(listOf("save c1 Claiming", "relay claim c1"), log)
        assertEquals(Stage.Claiming, memory.records["c1"]!!.stage)
    }

    @Test
    fun aClaimedEventThePhoneRefusesIsReportedFailed() = runTest {
        relay.claimed = shown.copy(end = "2026-12-18T12:00")
        val answer = flow.validate("c1", shown)
        assertEquals(listOf("save c1 Claiming", "relay claim c1", "save c1 Failed",
            "relay report c1 failed (Un événement dure 24 heures au plus)", "forget c1"), log)
        assertEquals(AppointmentFlow.Answer.Told("Rien n’a été créé : un événement dure 24 heures au plus."), answer)
    }

    @Test
    fun noWritableCalendarIsReportedFailed() = runTest {
        calendar.calendar = null
        val answer = flow.validate("c1", shown)
        assertEquals(listOf("save c1 Claiming", "relay claim c1", "save c1 Failed",
            "relay report c1 failed (Aucun calendrier modifiable sur ce téléphone)", "forget c1"), log)
        assertEquals(AppointmentFlow.Answer.Told("Rien n’a été créé : aucun calendrier modifiable sur ce téléphone."), answer)
    }

    @Test
    fun anInsertTheCalendarRefusesIsReportedFailed() = runTest {
        calendar.insertedId = null
        flow.validate("c1", shown)
        assertEquals("relay report c1 failed (Le calendrier du téléphone a refusé le rendez-vous)", log[log.size - 2])
        assertFalse(memory.records.containsKey("c1"))
    }

    @Test
    fun aFailureTheRelayCannotHearYetIsKeptToTellLater() = runTest {
        calendar.calendar = null
        relay.reportError = IOException("down")
        flow.validate("c1", shown)
        assertEquals(LocalAppointment(Stage.Failed, detail = "Aucun calendrier modifiable sur ce téléphone"), memory.records["c1"])
    }

    @Test
    fun aCreationTheRelayCannotHearYetIsKeptWrittenAndSaidSo() = runTest {
        relay.reportError = IOException("down")
        val answer = flow.validate("c1", shown)
        assertEquals(Stage.Written, memory.records["c1"]!!.stage)
        assertEquals(42L, memory.records["c1"]!!.eventId)
        assertEquals(AppointmentFlow.Answer.Told("Rendez-vous créé — Contrôle technique, jeudi 17 décembre à 9 h. " +
            "Le relais n’a pas encore répondu : l’agent le saura plus tard."), answer)
    }

    // ── Recovery: the app stopped midway ─────────────────────────────────────

    private val written = LocalAppointment(Stage.Written, "Contrôle technique", 1000, 2000, eventId = 42)

    @Test
    fun anInsertWhoseIdWasSavedIsReportedCreatedAndKeptForAnnuler() = runTest {
        memory.records["c1"] = written
        flow.recover()
        assertEquals(listOf("relay report c1 created", "save c1 Reported"), log)
        assertEquals(written.copy(stage = Stage.Reported), memory.records["c1"])
    }

    @Test
    fun anInsertWithoutASavedIdIsReportedUnknownNeverCreated() = runTest {
        memory.records["c1"] = LocalAppointment(Stage.Writing, "Contrôle technique", 1000, 2000)
        flow.recover()
        assertEquals(listOf("relay report c1 unknown", "forget c1"), log)
    }

    @Test
    fun aClaimThatNeverReachedTheCalendarIsReportedFailed() = runTest {
        memory.records["c1"] = LocalAppointment(Stage.Claiming)
        flow.recover()
        assertEquals(listOf("relay report c1 failed (${AppointmentFlow.STOPPED})", "forget c1"), log)
    }

    @Test
    fun aClaimTheRelayNeverHadIsForgotten() = runTest {
        memory.records["c1"] = LocalAppointment(Stage.Claiming)
        relay.reportError = TdahApi.Refused("TDAH_NOT_FOUND", "no confirmed appointment waiting for this report")
        flow.recover()
        assertFalse(memory.records.containsKey("c1"))
    }

    @Test
    fun aFailureOrADeletionNotHeardYetIsToldAgain() = runTest {
        memory.records["c1"] = LocalAppointment(Stage.Failed, detail = "Aucun calendrier modifiable sur ce téléphone")
        memory.records["c2"] = written.copy(stage = Stage.Deleted)
        flow.recover()
        assertEquals(listOf("relay report c1 failed (Aucun calendrier modifiable sur ce téléphone)", "forget c1",
            "relay cancelled c2", "forget c2"), log)
    }

    @Test
    fun withoutTheRelayEverythingStaysAndAReportedOneIsLeftAlone() = runTest {
        memory.records["c1"] = written
        memory.records["c2"] = written.copy(stage = Stage.Reported)
        relay.reportError = IOException("down")
        flow.recover()
        assertEquals(listOf("relay report c1 created"), log)
        assertEquals(Stage.Written, memory.records["c1"]!!.stage)
        assertEquals(Stage.Reported, memory.records["c2"]!!.stage)
    }

    @Test
    fun recoveryNeverTouchesTheCalendar() = runTest {
        memory.records["c1"] = written
        memory.records["c2"] = LocalAppointment(Stage.Writing)
        flow.recover()
        assertTrue(log.none { it.startsWith("insert") || it.startsWith("delete") || it.startsWith("read") })
    }

    // ── Annuler: only what this phone created, only if unchanged ─────────────

    private val reported = written.copy(stage = Stage.Reported)
    private fun facts(title: String? = "Contrôle technique", start: Long = 1000, end: Long = 2000) =
        EventFacts(title, start, end, "Garage", "Perso", calendarWritable = true, calendarVisible = true,
            recurring = false, hasAttendees = false, allDay = false)

    @Test
    fun anUnchangedAppointmentIsDeletedThenReportedThenForgotten() = runTest {
        memory.records["c1"] = reported
        calendar.held = facts()
        val answer = flow.cancel("c1")
        assertEquals(listOf("read 42", "delete 42", "save c1 Deleted", "relay cancelled c1", "forget c1"), log)
        assertEquals(AppointmentFlow.Answer.Told("Rendez-vous annulé — Contrôle technique"), answer)
    }

    @Test
    fun anAppointmentChangedInTheCalendarIsLeftAlone() = runTest {
        memory.records["c1"] = reported
        for (changed in listOf(facts(title = "Contrôle technique + vidange"), facts(start = 500), facts(end = 3000))) {
            log.clear()
            calendar.held = changed
            assertEquals(AppointmentFlow.Answer.Told(AppointmentFlow.CHANGED), flow.cancel("c1"))
            assertEquals(listOf("read 42"), log)
        }
        assertEquals(reported, memory.records["c1"])
    }

    @Test
    fun anAppointmentGoneFromTheCalendarIsNotReportedCancelled() = runTest {
        memory.records["c1"] = reported
        calendar.held = null
        assertEquals(AppointmentFlow.Answer.Told(AppointmentFlow.GONE), flow.cancel("c1"))
        assertEquals(listOf("read 42"), log)
    }

    @Test
    fun onlyAnAppointmentThisPhoneCreatedAndReportedCanBeCancelled() = runTest {
        assertEquals(AppointmentFlow.Answer.Told(AppointmentFlow.NOT_HERE), flow.cancel("c1"))
        memory.records["c1"] = written
        assertEquals(AppointmentFlow.Answer.Told(AppointmentFlow.NOT_HERE), flow.cancel("c1"))
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun cancellingAsksAndroidsPermissionFirst() = runTest {
        memory.records["c1"] = reported
        calendar.permission = false
        assertEquals(AppointmentFlow.Answer.NeedsPermission, flow.cancel("c1"))
        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun aDeleteTheCalendarRefusesIsNotReported() = runTest {
        memory.records["c1"] = reported
        calendar.held = facts()
        calendar.deleted = 0
        assertEquals(AppointmentFlow.Answer.Told(AppointmentFlow.DELETE_REFUSED), flow.cancel("c1"))
        assertEquals(listOf("read 42", "delete 42"), log)
        assertEquals(reported, memory.records["c1"])
    }

    @Test
    fun aCancelTheRelayCannotHearYetIsKeptToTellLater() = runTest {
        memory.records["c1"] = reported
        calendar.held = facts()
        relay.cancelError = IOException("down")
        val answer = flow.cancel("c1")
        assertEquals(Stage.Deleted, memory.records["c1"]!!.stage)
        assertEquals(AppointmentFlow.Answer.Told("Rendez-vous annulé — Contrôle technique. " +
            "Le relais n’a pas encore répondu : l’agent le saura plus tard."), answer)
    }
}
