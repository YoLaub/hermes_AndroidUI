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
        if (c["item_group"]?.get("insert") != null) parts += "Groupe créé"
        val items = c["item"].orEmpty()
        val titles = change.titles.joinToString(", ")
        if (items["insert"] != null) parts += if (titles.isEmpty()) "Élément créé" else "Créé : $titles"
        else if (items["update"] != null) parts += if (titles.isEmpty()) "Élément modifié" else "Modifié : $titles"
        if (c["next_action"] != null) parts += "Prochaine action choisie"
        return parts.joinToString(" · ").ifEmpty { "Modification enregistrée" }
    }
}
