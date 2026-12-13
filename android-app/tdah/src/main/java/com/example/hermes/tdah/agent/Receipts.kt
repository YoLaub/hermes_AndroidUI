package com.example.hermes.tdah.agent

import com.example.hermes.tdah.data.Change

/** Receipts in French, from the relay's own record of a change (never from the agent's text). */
object Receipts {
    fun describe(change: Change): String {
        val parts = mutableListOf<String>()
        val c = change.counts
        // A capture triaged in its own group (tdah_add_capture_with_items) reads as sorted, not merely stored.
        if (c["capture"]?.get("update") != null) parts += "Dépôt trié"
        else if (c["capture"]?.get("insert") != null) parts += "Dépôt enregistré"
        val groupCreated = c["item_group"]?.get("insert") != null
        val items = c["item"].orEmpty()
        val titles = change.titles.joinToString(", ")
        val group = change.groups.joinToString(", ") { "« $it »" }
        when {
            items["insert"] != null -> {
                if (groupCreated) parts += "Groupe créé"
                parts += if (titles.isEmpty()) "Élément créé" else "Créé : $titles"
            }
            // Items moved into a group (tdah_group_items): say which one.
            group.isNotEmpty() -> {
                val head = if (groupCreated) "Nouveau groupe $group" else "Regroupé dans $group"
                parts += if (titles.isEmpty()) head else "$head : $titles"
            }
            else -> {
                if (groupCreated) parts += "Groupe créé"
                if (items["update"] != null) parts += if (titles.isEmpty()) "Élément modifié" else "Modifié : $titles"
            }
        }
        if (c["next_action"] != null) parts += "Prochaine action choisie"
        return parts.joinToString(" · ").ifEmpty { "Modification enregistrée" }
    }
}
