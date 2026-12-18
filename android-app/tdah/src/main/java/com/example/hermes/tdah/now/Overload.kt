package com.example.hermes.tdah.now

import com.example.hermes.tdah.data.Capture
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What the person said to the overload card, kept on the phone: [postponedOn] the day of « Reporter »; [refused] with
 * [newestAtRefusal], the newest capture still to triage then (null: none waited). [unread]: the captures could not be
 * read at refusal (offline), so [newestAtRefusal] is not known yet; the next read sets it.
 */
@Serializable
data class TriageHold(
    @SerialName("postponed_on") val postponedOn: String? = null,
    val refused: Boolean = false,
    @SerialName("newest_at_refusal") val newestAtRefusal: String? = null,
    val unread: Boolean = false,
)

/**
 * Spec §12.4, the overload card (screen 9, a `triage` next action): « Reporter » hides it until tomorrow; « Refuser »
 * hides it until a capture newer than the newest one waiting at refusal arrives to triage. Both stay on the phone and
 * change no item. The signal is the newest `new` capture's created_at, from GET /captures?status=new: a count could
 * stay the same while one capture is triaged and another arrives. Refused without reading them (offline), the card
 * stays hidden and the first read sets the mark ([settle]): the captures already there never bring it back.
 */
object Overload {
    enum class Held { Postponed, Refused }

    private val json = Json { ignoreUnknownKeys = true }

    fun postpone(today: LocalDate): TriageHold = TriageHold(postponedOn = today.toString())

    /** Refused with the captures read: [newestCapture] is the newest still to triage, null when none waited. */
    fun refuse(newestCapture: String?): TriageHold = TriageHold(refused = true, newestAtRefusal = newestCapture)

    /** Refused while the captures could not be read: held until a read sets the mark. */
    fun refuseUnread(): TriageHold = TriageHold(refused = true, unread = true)

    /** The first read after an unread refusal: what waits then is what was refused. Any other hold is left as it is. */
    fun settle(hold: TriageHold, newestCapture: String?): TriageHold =
        if (hold.refused && hold.unread) refuse(newestCapture) else hold

    /** Why the card is hidden now, or null when it shows (the hold is then over and can be forgotten). */
    fun held(hold: TriageHold?, today: LocalDate, newestCapture: String?): Held? = when {
        hold == null -> null
        hold.refused -> Held.Refused.takeUnless {
            !hold.unread && newestCapture != null && later(newestCapture, hold.newestAtRefusal)
        }
        hold.postponedOn != null ->
            Held.Postponed.takeIf { runCatching { today <= LocalDate.parse(hold.postponedOn) }.getOrDefault(false) }
        else -> null
    }

    /** The newest capture still to triage, or null when none waits. */
    fun newest(captures: List<Capture>): String? =
        captures.filter { it.status == "new" }.map { it.createdAt }.reduceOrNull { a, b -> if (later(b, a)) b else a }

    fun encode(hold: TriageHold): String = json.encodeToString(TriageHold.serializer(), hold)

    /** An unreadable hold is no hold: the card shows. */
    fun decode(text: String?): TriageHold? =
        text?.let { runCatching { json.decodeFromString(TriageHold.serializer(), it) }.getOrNull() }

    /** The toast after the gesture (mock-up « Maintenant, trop chargé »). */
    fun toast(held: Held): String = when (held) {
        Held.Postponed -> "Tri reporté à demain."
        Held.Refused -> "Tri refusé : tout reste en place."
    }

    /** What stands in the card's place while it is hidden, with « Reprendre le tri ». */
    fun line(held: Held): String = when (held) {
        Held.Postponed -> "Tri reporté à demain. Rien n’a bougé."
        Held.Refused -> "Tri refusé. Il revient quand tu déposes quelque chose de nouveau."
    }

    /** [a] is after [b] (none: anything is after). Relay times compare as instants, else as text. */
    private fun later(a: String, b: String?): Boolean {
        if (b == null) return true
        val instants = runCatching { OffsetDateTime.parse(a).toInstant() to OffsetDateTime.parse(b).toInstant() }.getOrNull()
        return instants?.let { (x, y) -> x > y } ?: (a > b)
    }
}
