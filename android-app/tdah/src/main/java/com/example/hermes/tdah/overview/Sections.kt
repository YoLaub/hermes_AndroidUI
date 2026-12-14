package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.now.NowText
import com.example.hermes.tdah.offline.PendingCapture
import java.time.LocalDate

/** [day]: the date shown on the right of the row (near deadlines only). */
data class Row(val id: String, val title: String, val detail: String?, val day: String? = null)

/** [pill]: the header is a state pill with a count, else a plain heading; [collapsed]: its rows start hidden. */
data class Section(val state: String, val title: String, val rows: List<Row>, val pill: Boolean = true,
                   val collapsed: Boolean = false)

/**
 * The Overview list (spec §7, list view): items by state, nothing hidden, abandoned ones reachable. Open ideas get
 * their own section ([IDEAS]) so they are not read as things to do; ideas in any other state stay in that state's.
 */
object Sections {
    const val IDEAS = "idea"
    const val DEADLINES = "deadlines"
    const val WAITING = "waiting"

    private val order = linkedMapOf("open" to "À faire", IDEAS to "Idées", "delegated" to "Délégué",
        "postponed" to "Reporté", "done" to "Fait", "abandoned" to "Abandonné")

    /** As the relay's `/home` deadlines: the nearest open dated items, late ones first. */
    private const val NEAR_DEADLINES = 5

    /**
     * [offline]: the list comes from the phone, so a delegated item is only its last known state (spec §9).
     * [groups]: group id -> name; a grouped item's row says its group (an unknown group id says nothing).
     * [waiting]: captures kept on the phone, listed first. Then the near deadlines (whose to-do rows drop the date,
     * already shown there), then one section per state; « Fait » starts collapsed (decided 2026-12-14).
     */
    fun of(items: List<Item>, today: LocalDate, offline: Boolean = false, groups: Map<String, String> = emptyMap(),
           waiting: List<PendingCapture> = emptyList()): List<Section> {
        val near = items.filter { it.state == "open" && it.dueAt != null }.sortedBy { it.dueAt }.take(NEAR_DEADLINES)
        val nearIds = near.map { it.id }.toSet()
        val byState = order.mapNotNull { (key, title) ->
            val inSection = items.filter { sectionOf(it) == key }
            if (inSection.isEmpty()) null
            else Section(key, title, sorted(key, inSection).map {
                Row(it.id, it.title, withGroup(it, today, offline, groups, dated = it.id !in nearIds))
            }, collapsed = key == "done")
        }
        val sent = if (offline) "le réseau revient" else "l’agent répond"
        return listOfNotNull(
            waiting.takeIf { it.isNotEmpty() }?.let { captures ->
                Section(WAITING, "En attente d’envoi",
                    captures.map { Row(it.id, it.text, "Gardé sur ce téléphone, il part dès que $sent.") })
            },
            near.takeIf { it.isNotEmpty() }?.let { dated ->
                Section(DEADLINES, "Échéances proches",
                    dated.map { Row(it.id, it.title, null, day = NowText.day(it.dueAt!!, today)) }, pill = false)
            },
        ) + byState
    }

    private fun withGroup(item: Item, today: LocalDate, offline: Boolean, groups: Map<String, String>,
                          dated: Boolean): String? {
        val group = item.groupId?.let(groups::get)?.let { "Groupe : $it" }
        return listOfNotNull(detail(item, today, offline, dated), group).joinToString(" · ").ifEmpty { null }
    }

    private fun sectionOf(item: Item): String =
        if (item.state == "open" && item.kind == "idea") IDEAS else item.state

    private fun sorted(state: String, items: List<Item>): List<Item> =
        if (state == "open") items.sortedWith(compareBy<Item> { it.dueAt == null }.thenBy { it.dueAt }) else items

    private fun detail(item: Item, today: LocalDate, offline: Boolean, dated: Boolean): String? {
        val reason = item.stateReason?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.lowercase() }
        return when (item.state) {
            "open" -> when {
                item.dueUncertain -> item.dueHint?.let { "Date incertaine · « $it »" } ?: "Date incertaine"
                item.dueAt != null && dated -> NowText.day(item.dueAt, today)
                else -> null
            }
            "postponed" -> {
                val day = item.postponedUntil?.let { NowText.day(it, today).replaceFirstChar { c -> c.lowercase() } }
                listOfNotNull(day?.let { "Reporté à $it" } ?: "Reporté", reason).joinToString(" · ")
            }
            "abandoned" -> reason?.let { "Raison : $it" }
            "delegated" -> if (!offline) item.delegatedTo
                else "Dernier état connu : " + (item.delegatedTo?.let { "confié à $it" } ?: "délégué")
            else -> null
        }
    }
}
