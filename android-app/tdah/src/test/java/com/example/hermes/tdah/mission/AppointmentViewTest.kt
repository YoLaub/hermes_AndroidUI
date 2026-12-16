package com.example.hermes.tdah.mission

import com.example.hermes.tdah.calendar.LocalAppointment
import com.example.hermes.tdah.calendar.Stage
import com.example.hermes.tdah.data.CalendarEvent
import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.PendingAction
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mock-ups 12a and 12b, on the mission screen (spec §7 screen 4): an appointment in plain French, never raw. */
class AppointmentViewTest {
    private val paris = TimeZone.getTimeZone("Europe/Paris")
    private fun ms(local: String) = ZonedDateTime.of(LocalDateTime.parse(local), paris.toZoneId()).toInstant().toEpochMilli()
    private val event = CalendarEvent("Contrôle technique", "2026-12-17T09:00", "2026-12-17T10:00", "Garage du centre")
    private val phone = PhoneSide(zone = paris, now = ms("2026-12-16T10:00"))

    private fun appointment(id: String, status: String = "open", outcome: String? = null, event: CalendarEvent? = this.event) =
        PendingAction(id = id, missionId = "m1", tool = "calendar_create",
            reason = "Tu as dit « contrôle technique avant jeudi ». Je l’ajoute ?", status = status, event = event,
            outcome = outcome)

    private fun mission(status: String = "needs_decision", reason: String? = "Je l’ajoute ?",
                        pending: List<PendingAction> = emptyList()) =
        Mission(id = "m1", goal = "Préparer la voiture", status = status, statusReason = reason, pendingActions = pending)

    @Test
    fun anOpenAppointmentIsShownAsTheMockUpNeverRaw() {
        val view = MissionDetail.of(mission(pending = listOf(appointment("c1"))), open = null, offline = false, phone = phone)
        assertTrue("not a generic proposal", view.pending.isEmpty())
        val row = view.appointments.single()
        assertEquals("c1", row.id)
        assertEquals("Tu as dit « contrôle technique avant jeudi ». Je l’ajoute ?", row.question)
        assertEquals("Contrôle technique", row.title)
        assertEquals("Jeudi 17 décembre, de 9 h à 10 h", row.slot)
        assertEquals("Garage du centre", row.location)
        assertEquals("Dans ton calendrier", row.calendar)
        assertEquals(event, row.event)
        assertEquals("Demande de validation", AppointmentCopy.HEADING)
        assertEquals("Créer ce rendez-vous. À confirmer ici, sur ton téléphone.", AppointmentCopy.ASK)
        assertEquals("Impact : un rendez-vous apparaît dans ton calendrier. Tu peux l’annuler juste après.",
            AppointmentCopy.IMPACT)
    }

    @Test
    fun theCalendarIsNamedWhenThePhoneKnowsIt() {
        val view = MissionDetail.of(mission(pending = listOf(appointment("c1"))), null, false,
            phone.copy(calendarName = "Perso"))
        assertEquals("Dans ton calendrier « Perso »", view.appointments.single().calendar)
    }

    @Test
    fun anUnreadableDateIsSaidSoNeverShownRaw() {
        val view = MissionDetail.of(mission(pending = listOf(appointment("c1", event = event.copy(start = "demain")))),
            null, false, phone)
        assertEquals("Date illisible", view.appointments.single().slot)
        assertNull(MissionDetail.of(mission(pending = listOf(appointment("c1", event = event.copy(location = null)))),
            null, false, phone).appointments.single().location)
    }

    @Test
    fun onlyOpenAppointmentsStillListedAreOffered() {
        val pending = listOf(appointment("c1"), appointment("c2"), appointment("c3", status = "rejected"))
        val view = MissionDetail.of(mission(pending = pending), open = listOf(appointment("c1")), offline = false, phone = phone)
        assertEquals(listOf("c1"), view.appointments.map { it.id })
    }

    @Test
    fun anAppointmentThisPhoneCreatedOffersAnnuler() {
        val local = mapOf("c1" to LocalAppointment(Stage.Reported, "Contrôle technique", ms("2026-12-17T09:00"),
            ms("2026-12-17T10:00"), eventId = 42))
        val pending = listOf(appointment("c1", status = "confirmed", outcome = "created"),
            appointment("c2", status = "confirmed", outcome = "created"),
            appointment("c3", status = "confirmed", outcome = "cancelled"))
        val view = MissionDetail.of(mission(status = "running", pending = pending), null, false, phone.copy(local = local))
        val created = view.created.single()
        assertEquals("c1", created.id)
        assertEquals("Rendez-vous créé", AppointmentCopy.CREATED)
        assertEquals("Contrôle technique, jeudi 17 décembre à 9 h", created.text)
    }

    @Test
    fun aMissionBlockedForTheCalendarShowsTheAccessCard() {
        val blocked = MissionDetail.of(mission(status = "blocked", reason = "Autorisation manquante : calendar.write"),
            null, false, phone)
        assertTrue(blocked.calendarBlocked)
        assertEquals("Autorisation manquante : Écrire dans ton calendrier", blocked.reason)
        assertEquals("Rien n’a été créé. Aucun rendez-vous n’existe pour l’instant.", AppointmentCopy.BLOCKED)
        assertEquals("Pour continuer, accorde l’accès au calendrier. Tu peux le retirer quand tu veux.",
            AppointmentCopy.BLOCKED_NEXT)
        assertFalse(MissionDetail.of(mission(status = "blocked", reason = "Autorisation manquante : items.write"),
            null, false, phone).calendarBlocked)
        assertFalse(MissionDetail.of(mission(status = "needs_decision", reason = "Autorisation manquante : calendar.write"),
            null, false, phone).calendarBlocked)
    }
}
