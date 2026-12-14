package com.example.hermes.tdah.agent

import com.example.hermes.tdah.data.Change

/**
 * Receipts in French, from the relay's own record of a change (never from the agent's text). Two lines, as in the
 * Agent mock-up: [Text.title] says what happened, [Text.detail] names the items touched.
 */
object Receipts {
    data class Text(val title: String, val detail: String?)

    fun describe(change: Change): Text {
        val parts = mutableListOf<String>()
        val c = change.counts
        // A capture triaged in its own group (tdah_add_capture_with_items) reads as sorted, not merely stored.
        if (c["capture"]?.get("update") != null) parts += "Dépôt trié"
        else if (c["capture"]?.get("insert") != null) parts += "Dépôt enregistré"
        val groupCreated = c["item_group"]?.get("insert") != null
        val items = c["item"].orEmpty()
        val group = change.groups.joinToString(", ") { "« $it »" }
        when {
            items["insert"] != null -> {
                if (groupCreated) parts += "Groupe créé"
                parts += count(items.getValue("insert"), "Élément créé", "éléments créés")
            }
            // Items moved into a group (tdah_group_items): say which one.
            group.isNotEmpty() -> parts += if (groupCreated) "Nouveau groupe $group" else "Regroupé dans $group"
            else -> {
                if (groupCreated) parts += "Groupe créé"
                items["update"]?.let { parts += count(it, "Élément modifié", "éléments modifiés") }
            }
        }
        if (c["next_action"] != null) parts += "Prochaine action choisie"
        return Text(parts.joinToString(" · ").ifEmpty { "Modification enregistrée" },
            change.titles.joinToString(", ").ifEmpty { null })
    }

    private fun count(rows: Int, one: String, many: String) = if (rows > 1) "$rows $many" else one
}
