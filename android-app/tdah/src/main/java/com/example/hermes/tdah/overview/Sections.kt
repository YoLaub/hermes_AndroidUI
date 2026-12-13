package com.example.hermes.tdah.overview

import com.example.hermes.tdah.data.Item
import com.example.hermes.tdah.now.NowText
import java.time.LocalDate

data class Row(val id: String, val title: String, val detail: String?)

data class Section(val state: String, val title: String, val rows: List<Row>)

/** The Overview list (spec §7, list view): items by state, nothing hidden, abandoned ones reachable. */
object Sections {
    private val order = linkedMapOf("open" to "À faire", "delegated" to "Délégué", "postponed" to "Reporté",
        "done" to "Fait", "abandoned" to "Abandonné")

    fun of(items: List<Item>, today: LocalDate): List<Section> = order.mapNotNull { (state, title) ->
        val inState = items.filter { it.state == state }
        if (inState.isEmpty()) null
        else Section(state, title, sorted(state, inState).map { Row(it.id, it.title, detail(it, today)) })
    }

    private fun sorted(state: String, items: List<Item>): List<Item> =
        if (state == "open") items.sortedWith(compareBy<Item> { it.dueAt == null }.thenBy { it.dueAt }) else items

    private fun detail(item: Item, today: LocalDate): String? {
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
            "delegated" -> item.delegatedTo
            else -> null
        }
    }
}
