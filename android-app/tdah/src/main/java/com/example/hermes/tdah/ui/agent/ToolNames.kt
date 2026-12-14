package com.example.hermes.tdah.ui.agent

/** Readable names for the agent's tools in the chat; unknown tools keep their technical name. */
object ToolNames {
    private val labels = mapOf(
        "tdah_add_capture" to "Dépôt enregistré",
        "tdah_update_capture" to "Dépôt trié",
        "tdah_add_capture_with_items" to "Dépôt trié",
        "tdah_create_item" to "Élément créé",
        "tdah_update_item" to "Élément modifié",
        "tdah_group_items" to "Regroupement",
        "tdah_set_next_action" to "Prochaine action",
        "tdah_list_captures" to "Lecture des dépôts",
        "tdah_list_items" to "Lecture des éléments",
        "tdah_get_next_action" to "Lecture de la prochaine action",
        "tdah_list_groups" to "Lecture des groupes",
        "tdah_undo" to "Annulation",
    )

    /** Hermes prefixes MCP tools with the server name ("mcp_tdah_tdah_add_capture"): match the end. */
    fun label(tool: String): String =
        labels.entries.filter { tool == it.key || tool.endsWith("_" + it.key) }.maxByOrNull { it.key.length }?.value ?: tool
}
