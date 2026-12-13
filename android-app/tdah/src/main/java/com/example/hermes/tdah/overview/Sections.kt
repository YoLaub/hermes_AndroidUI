package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.now.NowText
import java.time.LocalDate

data class Row(val id: String, val title: String, val detail: String?)

data class Section(val state: String, val title: String, val rows: List<Row>)

/**
 * The Overview list (spec §7, list view): items by state, nothing hidden, abandoned ones reachable. Open ideas get
 * their own section ([IDEAS]) so they are not read as things to do; ideas in any other state stay in that state's.
 */
object Sections {
    const val IDEAS = "idea"

    private val order = linkedMapOf("open" to "À faire", IDEAS to "Idées", "delegated" to "Délégué",
        "postponed" to "Reporté", "done" to "Fait", "abandoned" to "Abandonné")

    /**
     * [offline]: the list comes from the phone, so a delegated item is only its last known state (spec §9).
     * [groups]: group id -> name; a grouped item's row says its group (an unknown group id says nothing).
     */
    fun of(items: List<Item>, today: LocalDate, offline: Boolean = false, groups: Map<String, String> = emptyMap()):
        List<Section> = order.mapNotNull { (key, title) ->
        val inSection = items.filter { sectionOf(it) == key }
        if (inSection.isEmpty()) null
        else Section(key, title, sorted(key, inSection).map { Row(it.id, it.title, withGroup(it, today, offline, groups)) })
    }

    private fun withGroup(item: Item, today: LocalDate, offline: Boolean, groups: Map<String, String>): String? {
        val group = item.groupId?.let(groups::get)?.let { "Groupe : $it" }
        return listOfNotNull(detail(item, today, offline), group).joinToString(" · ").ifEmpty { null }
    }

    private fun sectionOf(item: Item): String =
        if (item.state == "open" && item.kind == "idea") IDEAS else item.state

    private fun sorted(state: String, items: List<Item>): List<Item> =
        if (state == "open") items.sortedWith(compareBy<Item> { it.dueAt == null }.thenBy { it.dueAt }) else items

    private fun detail(item: Item, today: LocalDate, offline: Boolean): String? {
        val reason = item.stateReason?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.lowercase() }
        return when (item.state) {
            "open" -> when {
                item.dueUncertain -> item.dueHint?.let { "Date incertaine · « $it »" } ?: "Date incertaine"
                item.dueAt != null -> NowText.day(item.dueAt, today)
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
