package com.example.hermes.tdah.remind

import com.example.hermes.tdah.data.Item
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Why a reminder goes out (spec §8.1), in priority order: the first wins when they compete. */
enum class Trigger(val text: String) {
    Chosen("Tu m’as demandé de te le rappeler."),
    DeadlineDay("C’est le jour prévu."),
    NextAction("Ta prochaine action, quand tu veux."),
}

/** One reminder: one item, the reason it is reminded. The notification's title is the item's title. */
data class Reminder(val itemId: String, val title: String, val trigger: Trigger) {
    val text: String get() = trigger.text
}

/**
 * When no reminder goes out, from [start] to [end] (local time). They may span midnight (21 h → 9 h); equal ends mean
 * no quiet hours at all.
 */
data class QuietHours(val start: LocalTime, val end: LocalTime) {
    fun contains(time: LocalTime): Boolean = when {
        start == end -> false
        start < end -> time >= start && time < end
        else -> time >= start || time < end
    }

    /** The moment a reminder due at [moment] may go out: [moment] itself, or the end of the quiet hours holding it. */
    fun release(moment: LocalDateTime): LocalDateTime {
        if (!contains(moment.toLocalTime())) return moment
        val day = if (start > end && moment.toLocalTime() >= start) moment.toLocalDate().plusDays(1) else moment.toLocalDate()
        return day.atTime(end)
    }

    companion object {
        val Default = QuietHours(LocalTime.of(21, 0), LocalTime.of(9, 0))
    }
}

/** The person's settings: the « Rappels » switch (on by default) and the quiet hours. */
data class ReminderSettings(val enabled: Boolean = true, val quiet: QuietHours = QuietHours.Default)

/**
 * What the phone remembers between checks: the reminders sent on [day] (only that day counts), and [pausedOn], the
 * day « Pas aujourd’hui » was tapped.
 */
data class ReminderMemory(val day: LocalDate? = null, val sent: List<Sent> = emptyList(), val pausedOn: LocalDate? = null) {
    data class Sent(val itemId: String, val trigger: Trigger)

    fun sentOn(today: LocalDate): List<Sent> = if (day == today) sent else emptyList()

    fun withSent(today: LocalDate, reminder: Reminder): ReminderMemory =
        copy(day = today, sent = sentOn(today) + Sent(reminder.itemId, reminder.trigger))

    fun pause(today: LocalDate): ReminderMemory = copy(pausedOn = today)

    fun pausedOn(today: LocalDate): Boolean = pausedOn == today

    /** Turning the « Rappels » switch back on lifts « Pas aujourd’hui », so a mistaken tap is not a lost day. */
    fun afterSwitch(wasOn: Boolean, isOn: Boolean): ReminderMemory = if (!wasOn && isOn) copy(pausedOn = null) else this

    @Serializable
    private data class Stored(val day: String? = null, val sent: List<StoredSent> = emptyList(),
                              @SerialName("paused_on") val pausedOn: String? = null)

    @Serializable
    private data class StoredSent(val item: String, val trigger: String)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun encode(memory: ReminderMemory): String = json.encodeToString(Stored.serializer(), Stored(
            memory.day?.toString(), memory.sent.map { StoredSent(it.itemId, it.trigger.name) }, memory.pausedOn?.toString()))

        /** Unreadable or absent: nothing remembered (at worst a reminder goes out once more). */
        fun decode(text: String?): ReminderMemory {
            val stored = text?.let { runCatching { json.decodeFromString(Stored.serializer(), it) }.getOrNull() }
                ?: return ReminderMemory()
            return ReminderMemory(
                day = stored.day?.let(::dateOrNull),
                sent = stored.sent.mapNotNull { s -> Trigger.entries.find { it.name == s.trigger }?.let { Sent(s.item, it) } },
                pausedOn = stored.pausedOn?.let(::dateOrNull),
            )
        }

        private fun dateOrNull(text: String): LocalDate? = runCatching { LocalDate.parse(text) }.getOrNull()
    }
}

/**
 * Decides which reminders go out at a given moment (spec §8.1). Pure: the worker gives it the relay's data (or the
 * last snapshot), the time the app was last opened, the settings and what was already sent.
 */
object ReminderPlanner {
    const val DAILY_CAP = 3
    val IDLE: Duration = Duration.ofHours(4)

    fun plan(now: LocalDateTime, items: List<Item>, nextAction: Item?, lastOpened: LocalDateTime?,
             settings: ReminderSettings, memory: ReminderMemory): List<Reminder> {
        val today = now.toLocalDate()
        if (!settings.enabled || memory.pausedOn(today) || settings.quiet.contains(now.toLocalTime())) return emptyList()
        val sent = memory.sentOn(today)
        fun alreadySent(id: String, trigger: Trigger) = sent.any { it.itemId == id && it.trigger == trigger }
        val open = items.filter { it.state == "open" }

        val chosen = open.mapNotNull { item -> chosenMoment(item, settings)?.let { item to it } }
            .filter { (item, moment) -> moment.toLocalDate() == today && !alreadySent(item.id, Trigger.Chosen) }
        val chosenNow = chosen.filter { (_, moment) -> moment <= now }.sortedBy { it.second }
            .map { (item, _) -> Reminder(item.id, item.title, Trigger.Chosen) }
        val chosenLater = chosen.count { (_, moment) -> moment > now }

        // « At the end of the quiet hours »: their end today, or any time of the day when there are none.
        val quiet = settings.quiet
        val deadlineFrom = if (quiet.start == quiet.end) today.atStartOfDay() else today.atTime(quiet.end)
        val deadlines = if (now < deadlineFrom) emptyList() else open
            .filter { !it.dueUncertain && dueDay(it.dueAt) == today && !alreadySent(it.id, Trigger.DeadlineDay) }
            .map { Reminder(it.id, it.title, Trigger.DeadlineDay) }

        val nextItem = nextAction?.let { next -> items.find { it.id == next.id } ?: next }?.takeIf { it.state == "open" }
        val idle = lastOpened != null && Duration.between(lastOpened, now) >= IDLE
        val forgotten = if (nextItem != null && idle && sent.none { it.trigger == Trigger.NextAction })
            listOf(Reminder(nextItem.id, nextItem.title, Trigger.NextAction)) else emptyList()

        val room = DAILY_CAP - sent.size
        val first = chosenNow.take(room.coerceAtLeast(0))
        // A chosen time still to come today keeps its place: the lower triggers take only what is left.
        val lowerRoom = (room - first.size - chosenLater).coerceAtLeast(0)
        // An item is reminded once a day by the lower triggers: one already reminded today (by any trigger) is not
        // reminded again, so one item never takes several of the day's 3 reminders through its triggers in turn.
        val lower = (deadlines + forgotten)
            .filter { r -> first.none { it.itemId == r.itemId } && sent.none { it.itemId == r.itemId } }
            .distinctBy { it.itemId }.take(lowerRoom)
        return first + lower
    }

    /** The next chosen time still to come (after [now]), when the phone should wake to send it; null: none. */
    fun nextChosenTime(now: LocalDateTime, items: List<Item>, settings: ReminderSettings,
                       memory: ReminderMemory): LocalDateTime? {
        if (!settings.enabled) return null
        return items.filter { it.state == "open" }
            .mapNotNull { item -> chosenMoment(item, settings)?.let { item to it } }
            .filter { (item, moment) ->
                moment > now && !memory.pausedOn(moment.toLocalDate()) &&
                    memory.sentOn(moment.toLocalDate()).none { it.itemId == item.id && it.trigger == Trigger.Chosen }
            }
            .minOfOrNull { it.second }
    }

    /** The relay's local wall-clock time (YYYY-MM-DDTHH:MM, seconds tolerated); anything else is no time. */
    fun parseLocal(text: String?): LocalDateTime? {
        if (text == null || text.length < 16) return null
        return runCatching { LocalDateTime.parse(text.substring(0, 16)) }.getOrNull()
    }

    private fun chosenMoment(item: Item, settings: ReminderSettings): LocalDateTime? =
        parseLocal(item.remindAt)?.let(settings.quiet::release)

    private fun dueDay(dueAt: String?): LocalDate? =
        dueAt?.takeIf { it.length >= 10 }?.let { runCatching { LocalDate.parse(it.substring(0, 10)) }.getOrNull() }
}
