package com.example.hermes.tdah.calendar

import com.example.hermes.core.calendar.CalendarInfo
import com.example.hermes.core.calendar.CalendarWritePure
import com.example.hermes.core.calendar.EventFacts
import com.example.hermes.tdah.data.CalendarEvent
import com.example.hermes.tdah.data.TdahApi
import com.example.hermes.tdah.mission.MissionToasts
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The relay's calendar routes (spec §5.4); nothing here carries the phone's event id. */
interface AppointmentRelay {
    /** POST /confirmations/:id: claims the appointment once and gives back the frozen event. */
    suspend fun claim(id: String): CalendarEvent
    /** POST /calendar/:id/outcome: created, failed (with an optional [detail]) or unknown. */
    suspend fun report(id: String, outcome: String, detail: String? = null)
    /** POST /calendar/:id/cancelled. */
    suspend fun cancelled(id: String)
}

/** The phone's calendar, as `CalendarWriter` of :hermes-core gives it. */
interface PhoneCalendar {
    fun hasPermission(): Boolean
    fun primaryWritableCalendar(): CalendarInfo?
    fun insert(calendarId: Long, title: String, startMs: Long, endMs: Long, location: String?, timeZoneId: String): Long?
    fun readEvent(id: Long): EventFacts?
    fun delete(id: Long): Int
}

/**
 * The phone's side of an appointment (spec §5.4, mock-ups 12a/12b). The relay never writes the calendar: the phone
 * writes it, only on the person's « Valider », and tells the relay what it did. Each stage is saved in [memory] before
 * the step it guards, so an app stopped midway is found again ([recover]) and never reported as created on a guess.
 */
class AppointmentFlow(
    private val relay: AppointmentRelay,
    private val calendar: PhoneCalendar,
    private val memory: AppointmentMemory,
    private val zone: () -> TimeZone,
    private val clock: () -> Long,
) {
    /** What the screen does next: ask Android's permission, or tell the person [Told.text]. */
    sealed interface Answer {
        data object NeedsPermission : Answer
        data class Told(val text: String) : Answer
    }

    companion object {
        const val REVOKED = "L’accès au calendrier a été retiré pour cette mission : rien n’a été créé."
        const val NO_CALENDAR = "Aucun calendrier modifiable sur ce téléphone"
        const val INSERT_REFUSED = "Le calendrier du téléphone a refusé le rendez-vous"
        const val STOPPED = "L’application s’est arrêtée avant d’écrire le rendez-vous"
        const val CHANGED = "Le rendez-vous a changé dans ton calendrier : je n’y touche pas."
        const val GONE = "Le rendez-vous n’est plus dans ton calendrier : je n’y touche pas."
        const val UNREAD = "Je n’arrive pas à lire ton calendrier : je n’y touche pas."
        const val NOT_HERE = "Ce rendez-vous n’a pas été créé par ce téléphone : je n’y touche pas."
        const val DELETE_REFUSED = "Le calendrier n’a pas supprimé le rendez-vous : rien n’a changé."
        const val ALREADY_HERE = "Ce rendez-vous est déjà en cours sur ce téléphone : rien n’a été refait."
        private const val PAST = "Ce rendez-vous est déjà passé"
        private const val UNREADABLE = "La date du rendez-vous est illisible"
        private const val NOT_HEARD = "Le relais n’a pas encore répondu : l’agent le saura plus tard."
        private const val MAX_DETAIL = 300

        fun created(title: String, moment: String) = "Rendez-vous créé — $title, $moment"
    }

    /**
     * « Valider », in this order: Android's calendar permission (nothing leaves without it); the shown event checked on
     * the phone (one it would refuse is not claimed, the proposal stays open); the claim; the claimed event (not the
     * shown one) checked again and inserted in the primary writable calendar; the outcome reported.
     */
    suspend fun validate(id: String, shown: CalendarEvent?): Answer = lock.withLock { validateNow(id, shown) }

    /** One step at a time: a recovery never reads a stage a running « Valider » is about to move on. */
    private val lock = Mutex()

    /**
     * After the app stopped midway (run at start and on each mission read): every record the relay has not heard is
     * told, never by a guess. An insert whose id was saved is created; one started without a saved id is unknown; a
     * claim that never reached the insert failed. The calendar is never touched here. Without the relay, all stays.
     */
    suspend fun recover() = lock.withLock {
        for ((id, record) in memory.all()) when (record.stage) {
            Stage.Claiming -> if (tell(id) { relay.report(id, "failed", STOPPED) }) memory.forget(id)
            Stage.Writing -> if (tell(id) { relay.report(id, "unknown") }) memory.forget(id)
            Stage.Written -> if (tell(id) { relay.report(id, "created") }) memory.put(id, record.copy(stage = Stage.Reported))
            Stage.Failed -> if (tell(id) { relay.report(id, "failed", record.detail) }) memory.forget(id)
            Stage.Deleted -> if (tell(id) { relay.cancelled(id) }) memory.forget(id)
            Stage.Reported -> Unit
        }
    }

    /**
     * « Annuler » on an appointment this phone created and reported: deleted only if the calendar still holds it as
     * written (title, start, end); changed or gone, it is left alone and the relay is not told it was cancelled.
     */
    suspend fun cancel(id: String): Answer = lock.withLock {
        val record = memory.all()[id]?.takeIf { it.stage == Stage.Reported && it.eventId != null }
            ?: return@withLock Answer.Told(NOT_HERE)
        val eventId = record.eventId!!
        if (!calendar.hasPermission()) return@withLock Answer.NeedsPermission
        val held = try {
            calendar.readEvent(eventId) ?: return@withLock Answer.Told(GONE)
        } catch (e: RuntimeException) {
            return@withLock Answer.Told(UNREAD)
        }
        if (held.title != record.title || held.startMs != record.startMs || held.endMs != record.endMs) {
            return@withLock Answer.Told(CHANGED)
        }
        val deleted = try { calendar.delete(eventId) } catch (e: RuntimeException) { 0 }
        if (deleted < 1) return@withLock Answer.Told(DELETE_REFUSED)
        memory.put(id, record.copy(stage = Stage.Deleted))
        val receipt = "Rendez-vous annulé — ${record.title}"
        if (tell(id) { relay.cancelled(id) }) {
            memory.forget(id)
            Answer.Told(receipt)
        } else Answer.Told("$receipt. $NOT_HEARD")
    }

    private suspend fun validateNow(id: String, shown: CalendarEvent?): Answer {
        // A record here means this phone already claimed (or wrote) it: [recover] tells the relay, never a 2nd claim.
        if (id in memory.all()) return Answer.Told(ALREADY_HERE)
        if (!calendar.hasPermission()) return Answer.NeedsPermission
        problem(shown)?.let { return Answer.Told("Rien n’a été créé : ${lower(it)}. Tu peux refuser la demande.") }
        memory.put(id, LocalAppointment(Stage.Claiming))
        val event = try {
            relay.claim(id)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            // A refusal claimed nothing; without an answer the claim may have landed: the mark stays for [recover].
            if (e is TdahApi.Refused || e is TdahApi.TokenRejected) memory.forget(id)
            if (e is TdahApi.Refused && e.code == "TDAH_NOT_AUTHORISED") return Answer.Told(REVOKED)
            return Answer.Told(MissionToasts.refusal(e, "Pas validé").text)
        }
        problem(event)?.let { return fail(id, it) }
        val startMs = parse(event.start)!!
        val endMs = parse(event.end)!!
        val target = calendar.primaryWritableCalendar() ?: return fail(id, NO_CALENDAR)
        val written = LocalAppointment(Stage.Writing, event.title, startMs, endMs)
        memory.put(id, written)
        val eventId = try {
            calendar.insert(target.id, event.title, startMs, endMs, event.location, zone().id)
        } catch (e: RuntimeException) {
            null // the provider threw (ex. the permission withdrawn meanwhile): no row came back
        } ?: return fail(id, INSERT_REFUSED)
        memory.put(id, written.copy(stage = Stage.Written, eventId = eventId))
        val receipt = created(event.title, AppointmentText.moment(startMs, zone(), clock()))
        return if (tell(id) { relay.report(id, "created") }) {
            memory.put(id, written.copy(stage = Stage.Reported, eventId = eventId))
            Answer.Told(receipt)
        } else Answer.Told("$receipt. $NOT_HEARD")
    }

    /** Not written: the relay is told why, and the record goes once it heard (or already knew). */
    private suspend fun fail(id: String, detail: String): Answer {
        val short = detail.take(MAX_DETAIL)
        memory.put(id, LocalAppointment(Stage.Failed, detail = short))
        if (tell(id) { relay.report(id, "failed", short) }) memory.forget(id)
        return Answer.Told("Rien n’a été créé : ${lower(detail)}.")
    }

    /** True when the relay heard the report, or refused it (already reported, or never claimed): nothing to resend. */
    private suspend fun tell(id: String, report: suspend () -> Unit): Boolean = try {
        report()
        true
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        e is TdahApi.Refused
    }

    /** Why the phone would not write [event], in French without a final period; null when it would. */
    private fun problem(event: CalendarEvent?): String? {
        val start = event?.let { parse(it.start) }
        val end = event?.let { parse(it.end) }
        if (event == null || start == null || end == null) return UNREADABLE
        CalendarWritePure.validateCreate(event.title, start, end, event.location, clock())?.let {
            return it.message.removeSuffix(".")
        }
        return if (start <= clock()) PAST else null
    }

    private fun parse(local: String): Long? = CalendarWritePure.parseLocal(local, zone())

    private fun lower(text: String) = text.replaceFirstChar { it.lowercase() }
}
