package com.example.hermes.tdah.mission

import com.example.hermes.core.calendar.CalendarWritePure
import com.example.hermes.tdah.calendar.AppointmentText
import com.example.hermes.tdah.calendar.LocalAppointment
import com.example.hermes.tdah.calendar.Stage
import com.example.hermes.tdah.data.CalendarEvent
import com.example.hermes.tdah.data.Mission
import com.example.hermes.tdah.data.PendingAction
import com.example.hermes.tdah.offline.OfflineText
import com.example.hermes.tdah.overview.Projects
import java.util.TimeZone

/** One capability a mission can hold (spec §12.3), in the person's words: what it lets the agent do. */
data class Capability(val key: String, val title: String, val detail: String)

/** The four capabilities of spec §12.3, never shown by their key. Wording after the mock-ups `Projet` and `Calendrier`. */
object Capabilities {
    val all = listOf(
        Capability("items.write", "Créer et modifier tes éléments", "Tâches, échéances et idées, pour cette mission."),
        Capability("document.write", "Écrire le document de la mission", "Le texte que l’agent prépare pour toi."),
        Capability("calendar.read", "Lire ton calendrier", "Pour te proposer un créneau."),
        Capability("calendar.write", "Écrire dans ton calendrier", "Créer ou déplacer un rendez-vous."),
    )
    private val names = all.associate { it.key to it.title }
    const val UNKNOWN = "Une autorisation inconnue"

    fun name(key: String): String = names[key] ?: UNKNOWN

    fun isKnown(key: String): Boolean = key in names

    private const val MISSING = "Autorisation manquante : "

    /** The key a relay's « Autorisation manquante : key » reason names (spec §5.2), null for any other reason. */
    fun missingKey(text: String): String? = text.takeIf { it.startsWith(MISSING) }?.removePrefix(MISSING)?.trim()

    /** The relay's reasons that name a capability by its key (spec §5.2, §6) get its French name instead. */
    private val naming = listOf(MISSING, "Autorisation accordée : ")

    fun reason(text: String): String {
        val prefix = naming.firstOrNull { text.startsWith(it) } ?: return text
        val key = text.removePrefix(prefix).trim()
        return prefix + (names[key] ?: "une autorisation inconnue ($key)")
    }
}

/** A capability's line: [authorisationId] is the valid row a revoke ends, null when not granted. */
data class AuthorisationRow(val key: String, val title: String, val detail: String, val granted: Boolean,
                            val authorisationId: String?)

/** An action the agent proposed beyond the limits, open: what it would do, on which item, and why it asks. */
data class PendingRow(val id: String, val action: String, val itemTitle: String?, val reason: String)

/** An appointment the agent proposed, open (mock-up 12a): [event] is what « Valider » checks before claiming. */
data class AppointmentRow(val id: String, val question: String, val title: String, val slot: String,
                          val location: String?, val calendar: String, val event: CalendarEvent?)

/** An appointment this phone created and the relay knows: « Rendez-vous créé — [text] » with « Annuler ». */
data class CreatedRow(val id: String, val text: String)

/** What the phone adds to the mission: its zone and clock, its calendar's name if known, its appointment records. */
data class PhoneSide(val zone: TimeZone = TimeZone.getDefault(), val now: Long = System.currentTimeMillis(),
                     val calendarName: String? = null, val local: Map<String, LocalAppointment> = emptyMap())

/** The words of mock-ups 12a and 12b. */
object AppointmentCopy {
    const val HEADING = "Demande de validation"
    const val ASK = "Créer ce rendez-vous. À confirmer ici, sur ton téléphone."
    const val IMPACT = "Impact : un rendez-vous apparaît dans ton calendrier. Tu peux l’annuler juste après."
    const val CREATED = "Rendez-vous créé"
    const val BLOCKED = "Rien n’a été créé. Aucun rendez-vous n’existe pour l’instant."
    const val BLOCKED_NEXT = "Pour continuer, accorde l’accès au calendrier. Tu peux le retirer quand tu veux."
    const val UNREADABLE = "Date illisible"
}

/**
 * What the mission screen shows. [status] the chip's key, [chip] its word, [reason] in full; [document] the text the
 * agent wrote; [canVerify] the person may check or uncheck the result now; [writable] false offline, [offReason] why.
 */
data class MissionView(
    val goal: String, val limits: String, val status: String, val chip: String, val reason: String?,
    val result: String?, val document: String?, val verified: Boolean, val showVerify: Boolean,
    val canVerify: Boolean, val authorisations: List<AuthorisationRow>, val pending: List<PendingRow>,
    val writable: Boolean, val offReason: String?,
    val appointments: List<AppointmentRow> = emptyList(), val created: List<CreatedRow> = emptyList(),
    val calendarBlocked: Boolean = false,
)

/** Screen 4 of spec §7, mission side (mock-up `Projet`). */
object MissionDetail {
    private val tools = mapOf(
        "tdah_create_item" to "Créer un élément",
        "tdah_update_item" to "Modifier un élément",
        "tdah_write_mission_document" to "Écrire le document de la mission",
    )
    const val UNKNOWN_TOOL = "Une action de l’agent"

    /**
     * [open]: the relay's open pending actions (GET /pending), for the item each touches; null when not read, then the
     * mission's own list says which are open. [offline]: read from the phone, nothing can be written (spec §9).
     */
    fun of(mission: Mission, open: List<PendingAction>?, offline: Boolean, phone: PhoneSide = PhoneSide()): MissionView {
        val reason = mission.statusReason?.takeIf { it.isNotBlank() }?.let(Capabilities::reason)
        val verifiable = mission.status == "done" && mission.result != null
        return MissionView(
            goal = mission.goal, limits = mission.limits,
            status = if (offline) Projects.UNKNOWN else Projects.statusKey(mission.status),
            chip = if (offline) Projects.chip(Projects.UNKNOWN) else Projects.chip(mission.status),
            reason = if (offline) listOfNotNull(Projects.lastKnown(mission.status), reason).joinToString(" · ") else reason,
            result = mission.result, document = mission.document?.content?.takeIf { it.isNotBlank() },
            verified = mission.resultVerified, showVerify = verifiable, canVerify = verifiable && !offline,
            authorisations = Capabilities.all.map { capability ->
                val valid = mission.authorisations.firstOrNull { it.capability == capability.key && it.valid }
                AuthorisationRow(capability.key, capability.title, capability.detail, valid != null, valid?.id)
            },
            pending = pending(mission.pendingActions, open),
            writable = !offline, offReason = if (offline) OfflineText.GESTURES_OFF else null,
            appointments = appointments(mission.pendingActions, open, phone),
            created = created(mission.pendingActions, phone),
            calendarBlocked = mission.status == "blocked" &&
                mission.statusReason?.let(Capabilities::missingKey) == CALENDAR_WRITE,
        )
    }

    private const val CALENDAR = "calendar_create"
    private const val CALENDAR_WRITE = "calendar.write"

    private fun stillOpen(actions: List<PendingAction>, open: List<PendingAction>?): List<PendingAction> {
        val listed = open?.map { it.id }?.toSet()
        return actions.filter { it.status == "open" && (listed == null || it.id in listed) }
    }

    private fun appointments(actions: List<PendingAction>, open: List<PendingAction>?, phone: PhoneSide) =
        stillOpen(actions.filter { it.tool == CALENDAR }, open).map { action ->
            val event = action.event
            val start = event?.let { CalendarWritePure.parseLocal(it.start, phone.zone) }
            val end = event?.let { CalendarWritePure.parseLocal(it.end, phone.zone) }
            AppointmentRow(
                id = action.id, question = action.reason, title = event?.title ?: "Un rendez-vous",
                slot = if (start != null && end != null) AppointmentText.slot(start, end, phone.zone, phone.now)
                    else AppointmentCopy.UNREADABLE,
                location = event?.location?.takeIf { it.isNotBlank() },
                calendar = phone.calendarName?.let { "Dans ton calendrier « $it »" } ?: "Dans ton calendrier",
                event = event,
            )
        }

    /** Only what this phone created and the relay knows; the start is the one written, as the phone kept it. */
    private fun created(actions: List<PendingAction>, phone: PhoneSide) =
        actions.filter { it.tool == CALENDAR && it.outcome == "created" }.mapNotNull { action ->
            val kept = phone.local[action.id]?.takeIf { it.stage == Stage.Reported } ?: return@mapNotNull null
            val start = kept.startMs ?: return@mapNotNull null
            CreatedRow(action.id, "${kept.title}, ${AppointmentText.moment(start, phone.zone, phone.now)}")
        }

    /** Only open ones; one the relay no longer lists as open (expired or decided meanwhile) is not offered. */
    private fun pending(actions: List<PendingAction>, open: List<PendingAction>?): List<PendingRow> {
        val listed = open?.associateBy { it.id }
        return stillOpen(actions.filter { it.tool != CALENDAR }, open).map { action ->
            val title = listed?.get(action.id)?.itemTitle ?: action.proposedTitle
            PendingRow(action.id, tools[action.tool] ?: UNKNOWN_TOOL, title, action.reason)
        }
    }
}
